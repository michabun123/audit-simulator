package com.mnjlabs.auditsim.extraction;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mnjlabs.auditsim.config.AuditProperties;
import com.mnjlabs.auditsim.domain.Fact;
import com.mnjlabs.auditsim.domain.FactType;
import com.mnjlabs.auditsim.domain.Method;
import com.mnjlabs.auditsim.domain.SourceDocument;
import com.mnjlabs.auditsim.extraction.EvidenceValidator.Validated;
import com.mnjlabs.auditsim.extraction.PassageRetriever.Passage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tier 2 escalation: retrieve the most relevant passages of ONE file, ask the local model for structured evidence,
 * validate it. The model extracts; it never decides the check — the rule engine does, from the validated fact.
 */
@Component
public class ModelExtractor {

    private static final Logger log = LoggerFactory.getLogger(ModelExtractor.class);

    static final List<String> QUERY_TERMS = List.of("interested party", "shareholder", "holds", "shares", "director",
            "controlling", "ltd", "company", "בעל עניין", "מניות");

    /** Bump when the prompt or schema changes: the attempt cache is keyed by version, so old results are not reused. */
    static final String PROMPT_VERSION = "3";

    static final String SYSTEM = """
            You extract evidence from tax-file documents. Use ONLY the numbered passages.
            An interested party means: holds shares in a company (e.g. "holds 30% of X Ltd."), \
            is a controlling shareholder, or is a director of it.
            Fill the JSON in order:
            - quote: the single sentence that states such a relationship, copied EXACTLY; "" if none.
            - company: the company named in that quote.
            - validFrom / validTo: yyyy-MM-dd ONLY if the date is written inside the quote; otherwise "". \
            Never use letter headers or document dates.
            - passage: the passage number of the quote.
            - found: true if quote is not empty.""";

    static final String QUESTION =
            "Question: is the file owner (or was the owner) an interested party in another company? Extract the evidence.";

    /**
     * Field ORDER matters for small models: quoting the evidence first and deciding {@code found} last
     * ("evidence before verdict") turned a wrong found=false into a correct extraction for file D.
     */
    static final Map<String, Object> SCHEMA = schema();

    private static Map<String, Object> schema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("quote", Map.of("type", "string"));
        props.put("company", Map.of("type", "string"));
        props.put("validFrom", Map.of("type", "string"));
        props.put("validTo", Map.of("type", "string"));
        props.put("passage", Map.of("type", "integer"));
        props.put("found", Map.of("type", "boolean"));
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("type", "object");
        root.put("properties", props);
        root.put("required", List.copyOf(props.keySet()));
        return root;
    }

    private final PassageRetriever retriever;
    private final LocalModelClient model;
    private final EvidenceValidator validator;
    private final ObjectMapper json;
    private final AuditProperties.Model cfg;

    public ModelExtractor(PassageRetriever retriever, LocalModelClient model, EvidenceValidator validator,
                          ObjectMapper json, AuditProperties props) {
        this.retriever = retriever;
        this.model = model;
        this.validator = validator;
        this.json = json;
        this.cfg = props.model();
    }

    public String version() {
        return "model-" + PROMPT_VERSION + ":" + model.modelName();
    }

    public Extraction extract(String fileId, List<SourceDocument> docs, String basisHash) {
        List<Passage> passages = retriever.top(docs, QUERY_TERMS, cfg.maxPassages(), cfg.maxPassageChars());
        if (passages.isEmpty()) {
            return Extraction.notFound("no candidate passages in " + docs.size() + " documents (model not called)");
        }
        StringBuilder user = new StringBuilder("Passages:\n");
        // No titles/labels in front of passage text: the model copied "(Accountant letter)" into its quote,
        // which (correctly) failed the verbatim check. Plain numbered text only — also fewer tokens.
        passages.forEach(p -> user.append('[').append(p.n()).append("] ")
                .append(p.text().replaceAll("\\s+", " ")).append('\n'));
        user.append('\n').append(QUESTION);

        LocalModelClient.Reply reply = model.complete(SYSTEM, user.toString(), SCHEMA);
        ModelAnswer answer;
        try {
            answer = json.readValue(reply.content(), ModelAnswer.class);
        } catch (JsonProcessingException e) {
            return new Extraction("REJECTED", List.of(), "unparseable model output", reply.promptTokens(), reply.completionTokens());
        }
        if (!answer.found()) {
            return Extraction.notFound("model: no supporting passage").withTokens(reply.promptTokens(), reply.completionTokens());
        }
        Validated v = validator.validate(answer, passages);
        log.info("Model evidence for {}: accepted={} notes={}", fileId, v.accepted(), v.notes());
        if (!v.accepted()) {
            return new Extraction("REJECTED", List.of(), String.join("; ", v.notes()), reply.promptTokens(), reply.completionTokens());
        }
        boolean dated = v.validFrom() != null || v.validTo() != null;
        Fact fact = new Fact(null, fileId, FactType.INTERESTED_PARTY, null, null, v.company(), v.validFrom(), v.validTo(),
                false, Method.MODEL, false, dated ? 0.6 : 0.4, "document:" + v.passage().documentId(),
                v.passage().documentId(), v.quote(), version(), basisHash);
        String detail = v.notes().isEmpty() ? "accepted" : "accepted; " + String.join("; ", v.notes());
        return new Extraction("FOUND", List.of(fact), detail, reply.promptTokens(), reply.completionTokens());
    }
}
