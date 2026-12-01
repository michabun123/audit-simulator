package com.mnjlabs.auditsim.extraction;

import com.mnjlabs.auditsim.config.AuditProperties;
import com.mnjlabs.auditsim.domain.Fact;
import com.mnjlabs.auditsim.domain.FactType;
import com.mnjlabs.auditsim.domain.Method;
import com.mnjlabs.auditsim.domain.SourceDocument;
import com.mnjlabs.auditsim.engine.RunContext;
import com.mnjlabs.auditsim.extraction.EvidenceValidator.Validated;
import com.mnjlabs.auditsim.extraction.PassageRetriever.Passage;
import com.mnjlabs.auditsim.vector.Chunker.Chunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.stereotype.Component;

import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Tier 3 of "Data First, Rules First, AI only when it's absolutely necessary".
 * <p>
 * Before any model call, a deterministic <b>necessity gate</b> asks: <i>can a model answer change this outcome?</i>
 * <ol>
 *   <li><b>The statement is already known</b> (a text rule found "… interested party in X Ltd." but no date):
 *       the model could only add a date. If no passage that mentions the company contains ANY date expression,
 *       no grounded date can come out of a model → <b>not called</b> (file B). Otherwise the model sees only those
 *       passages — no vector search needed.</li>
 *   <li><b>Nothing explicit was found</b>: semantic discovery is needed (paraphrases such as "has owned a third of"):
 *       hybrid retrieval with MongoDB {@code $vectorSearch} over this file's chunks. No relevant passage →
 *       <b>not called</b>.</li>
 *   <li>Only then, and only within the run's budget, the model is called — with the smallest request that can hold
 *       the answer: a static system prompt (prefix-cacheable), the user message = numbered passages only,
 *       ≤ {@code max-passages} sentence-window chunks, ≤ {@code max-context-chars}, a 4-field JSON schema,
 *       capped output tokens.</li>
 * </ol>
 * The model extracts; it never decides the check — the rule engine does, from the validated fact.
 */
@Component
public class ModelExtractor {

    private static final Logger log = LoggerFactory.getLogger(ModelExtractor.class);

    /** Part of the extraction cache key: changing the prompt/schema/gate must not reuse answers of the old one. */
    static final String PROMPT_VERSION = "7";

    /** Semantic query for the vector index — fixed per fact type, so its embedding is computed once per process. */
    static final String QUERY = "the file owner is an interested party, shareholder, controlling holder or director "
            + "of another company, since or until a date";

    /** Lexical terms: exact words worth a free in-memory match. Paraphrases ("has owned a third of") are left to vectors. */
    static final List<String> QUERY_TERMS = List.of("interested party", "shareholder", "holds", "shares", "director",
            "controlling", "בעל עניין", "מניות");

    /**
     * Static system prompt. The question lives here, so the per-call user message is ONLY the passages and every
     * call shares an identical prefix (KV/prefix cache reuse while the model is kept alive).
     * Measured on qwen2.5:3b against the previous version: −19% input tokens, −14% output tokens, same accuracy.
     * Not compressed further on purpose: terser variants made the 3B model echo the instructions into the quote
     * or drop dates — compress the payload, not the instructions.
     */
    static final String SYSTEM = """
            You extract evidence from tax-file documents. Use ONLY the numbered passages.
            Find where the file owner is an interested party: holds or owns shares in a company \
            (e.g. "holds 30% of X Ltd."), is a controlling shareholder, or is a director of it.
            Fill the JSON in order:
            - quote: the single sentence that states such a relationship, copied EXACTLY; "" if none.
            - company: the company named in that quote.
            - validFrom / validTo: the date written inside the quote as yyyy-MM-dd, or yyyy if only a year \
            is written; otherwise "". Never use letter headers or document dates.""";

    /** Spring AI structured output: derives the JSON schema from ModelAnswer and parses the reply back into it. */
    private final BeanOutputConverter<ModelAnswer> converter = new BeanOutputConverter<>(ModelAnswer.class);
    /** Computed once: the same schema object is sent with every call (Ollama "format" = constrained decoding). */
    private final Map<String, Object> schema = evidenceFirstSchema(converter);

    private final PassageRetriever retriever;
    private final LocalModelClient model;
    private final EvidenceValidator validator;
    private final AuditProperties.Model cfg;
    /** Gate + context settings that change WHICH files reach the model or WHAT it sees → part of the cache key. */
    private final String gateTag;

    public ModelExtractor(PassageRetriever retriever, LocalModelClient model, EvidenceValidator validator,
                          AuditProperties props) {
        this.retriever = retriever;
        this.model = model;
        this.validator = validator;
        this.cfg = props.model();
        this.gateTag = Integer.toHexString(Objects.hash(props.vector().minScore(), cfg.maxPassages(), cfg.maxContextChars()));
    }

    /**
     * Cache-key component: prompt version + validator version + gate/context settings + model name.
     * Any change invalidates exactly the answers (and "not necessary" decisions) made under the old setup.
     */
    public String version() {
        return "model-p" + PROMPT_VERSION + "-v" + EvidenceValidator.VERSION + "-g" + gateTag + ":" + model.modelName();
    }

    public Extraction extract(String fileId, List<SourceDocument> docs, String basisHash, List<Fact> currentFacts,
                              RunContext ctx) {
        // Sentence-window chunks (never across paragraphs): the unit of retrieval AND of prompt context.
        List<Chunk> chunks = retriever.chunks(docs);
        // No text at all → nothing a model could read; record the decision so it is never re-evaluated.
        if (chunks.isEmpty()) {
            return Extraction.notNecessary("file has no document text");
        }

        // ================= Necessity gate: decide WITHOUT the model whether the model can help =================
        // Companies already named by deterministic text rules for this file (the relationship itself is known).
        Set<String> knownCompanies = currentFacts.stream()
                .filter(f -> f.factType() == FactType.INTERESTED_PARTY && !f.negated() && f.valueText() != null)
                .map(f -> f.valueText().toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());
        List<Passage> passages;
        if (!knownCompanies.isEmpty()) {
            // Gate 1: the model could only contribute a DATE → keep only chunks naming the company that contain a date.
            List<Chunk> mentioning = chunks.stream()
                    .filter(c -> knownCompanies.stream().anyMatch(co -> c.text().toLowerCase(Locale.ROOT).contains(co)))
                    .filter(c -> DateGrounding.hasDateExpression(c.text()))
                    .limit(cfg.maxPassages())
                    .toList();
            // No dated passage → any date the model returned would be ungrounded → skip the call entirely (file B).
            if (mentioning.isEmpty()) {
                return Extraction.notNecessary("statement already known from text rules; no passage mentioning "
                        + knownCompanies + " contains a date — a model cannot produce a grounded date");
            }
            // The relevant chunks are known precisely → no embedding, no vector search needed.
            passages = PassageRetriever.asPassages(mentioning);
        } else {
            // Budget first on this path: semantic retrieval costs embeddings — don't spend them on a file whose
            // model call would be deferred anyway (it is retrieved and embedded in the run that can afford it).
            if (!ctx.modelBudgetLeft()) {
                return Extraction.deferred();
            }
            // Gate 2: nothing explicit found → semantic discovery (lexical ∪ Mongo $vectorSearch, file-scoped).
            passages = retriever.hybrid(fileId, docs, chunks, QUERY, QUERY_TERMS, cfg.maxPassages(), ctx.stats());
            // Nothing relevant lexically or semantically → the model would only read noise → skip the call.
            if (passages.isEmpty()) {
                return Extraction.notNecessary("no lexically or semantically relevant passage in " + docs.size() + " documents");
            }
        }
        // The call IS necessary — but the run's budget caps cost; overflow is deferred to a later run, not guessed.
        if (!ctx.modelBudgetLeft()) {
            return Extraction.deferred();
        }

        // ================= Minimal request: numbered passages only, under a hard character budget =================
        StringBuilder user = new StringBuilder();
        List<Passage> sent = new ArrayList<>();
        int used = 0;
        for (Passage p : passages) {
            // Collapse whitespace: newlines/indentation are tokens that carry no evidence.
            String text = p.text().replaceAll("\\s+", " ");
            // Stop before exceeding the context budget (the first passage is always sent, truncated if needed).
            if (!sent.isEmpty() && used + text.length() > cfg.maxContextChars()) {
                break;
            }
            if (text.length() > cfg.maxContextChars()) {
                text = text.substring(0, cfg.maxContextChars());
            }
            // Renumber 1..n for exactly what is sent; the validator checks the quote against these texts only.
            Passage numbered = new Passage(sent.size() + 1, p.documentId(), p.documentTitle(), text, p.lexicalHit(), p.vectorScore());
            sent.add(numbered);
            // "[n] text" — no titles or labels: the model copied a "(Accountant letter)" label into its quote once.
            user.append('[').append(numbered.n()).append("] ").append(text).append('\n');
            used += text.length();
        }

        // ================= The one model call (Spring AI ChatClient, structured output, temperature 0) ============
        LocalModelClient.Reply reply = model.complete(SYSTEM, user.toString(), schema);
        ModelAnswer answer;
        try {
            // BeanOutputConverter parses the constrained JSON into the record.
            answer = converter.convert(reply.content());
        } catch (RuntimeException e) {
            // Malformed output is evidence of nothing; tokens are still accounted for.
            return called("REJECTED", List.of(), "unparseable model output", reply, used);
        }
        // Empty quote = the model found no supporting sentence (a legitimate, cacheable answer).
        if (answer == null || !answer.found()) {
            return called("NOT_FOUND", List.of(), "model: no supporting passage", reply, used);
        }

        // ================= Trust nothing: deterministic validation of the model's claim =================
        // Quote must be verbatim in a sent passage, company must appear there, dates must be WRITTEN in the quote.
        Validated v = validator.validate(answer, sent);
        log.info("Model evidence for {}: accepted={} notes={}", fileId, v.accepted(), v.notes());
        if (!v.accepted()) {
            return called("REJECTED", List.of(), String.join("; ", v.notes()), reply, used);
        }
        // A model fact is never "verified": it can support a MATCH, but the auditor sees "needs review".
        boolean dated = v.validFrom() != null || v.validTo() != null;
        Fact fact = new Fact(null, fileId, FactType.INTERESTED_PARTY, null, null, v.company(), v.validFrom(), v.validTo(),
                false, Method.MODEL, false, dated ? 0.6 : 0.4, "document:" + v.passage().documentId(),
                v.passage().documentId(), v.quote(), version(), basisHash);
        String detail = v.notes().isEmpty() ? "accepted" : "accepted; " + String.join("; ", v.notes());
        return called("FOUND", List.of(fact), detail, reply, used);
    }

    /** Wraps an outcome of an actual call, carrying exact token usage and context size into the run statistics. */
    private static Extraction called(String outcome, List<Fact> facts, String detail, LocalModelClient.Reply r, int chars) {
        return new Extraction(outcome, facts, detail, r.promptTokens(), r.completionTokens(), true, chars);
    }

    /**
     * Spring AI generates the schema from the record; JSON-schema property order is not guaranteed by the generator,
     * so it is re-imposed from the record's component order (evidence first). {@code $schema} is dropped: it is
     * metadata the model never needs.
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> evidenceFirstSchema(BeanOutputConverter<ModelAnswer> converter) {
        Map<String, Object> generated = new LinkedHashMap<>(converter.getJsonSchemaMap());
        Map<String, Object> props = (Map<String, Object>) generated.get("properties");
        Map<String, Object> ordered = new LinkedHashMap<>();
        // Record component order = declaration order = the order the model must fill the fields.
        for (RecordComponent rc : ModelAnswer.class.getRecordComponents()) {
            ordered.put(rc.getName(), props.get(rc.getName()));
        }
        generated.put("properties", ordered);
        // Every field required: constrained decoding then always emits a complete, parseable object.
        generated.put("required", List.copyOf(ordered.keySet()));
        generated.remove("$schema");
        return generated;
    }
}
