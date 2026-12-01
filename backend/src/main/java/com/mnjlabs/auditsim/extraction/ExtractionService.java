package com.mnjlabs.auditsim.extraction;

import com.mnjlabs.auditsim.config.AuditProperties;
import com.mnjlabs.auditsim.domain.Fact;
import com.mnjlabs.auditsim.domain.FactType;
import com.mnjlabs.auditsim.domain.Method;
import com.mnjlabs.auditsim.domain.SourceDocument;
import com.mnjlabs.auditsim.engine.EvidenceProvider;
import com.mnjlabs.auditsim.engine.RunContext;
import com.mnjlabs.auditsim.engine.RunStats;
import com.mnjlabs.auditsim.repository.AttemptRepository;
import com.mnjlabs.auditsim.repository.FactRepository;
import com.mnjlabs.auditsim.repository.FileRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;

/**
 * Runs ONE extractor (text rules or the model) for ONE (file, fact type) — at most once per
 * (extractor version, document-set hash). The attempt cache also remembers "searched, found nothing" and
 * "model not necessary", so negative results are never paid for twice.
 * The model call happens OUTSIDE the DB transaction (no connection held for seconds); only the write is transactional.
 */
@Service
public class ExtractionService implements EvidenceProvider {

    private static final Logger log = LoggerFactory.getLogger(ExtractionService.class);

    private final FileRepository files;
    private final FactRepository facts;
    private final AttemptRepository attempts;
    private final TextRuleExtractor textRules;
    private final ModelExtractor modelExtractor;
    private final TransactionTemplate tx;
    private final boolean modelEnabled;
    private final FactFreshness freshness;

    public ExtractionService(FileRepository files, FactRepository facts, AttemptRepository attempts,
                             TextRuleExtractor textRules, ModelExtractor modelExtractor, TransactionTemplate tx,
                             AuditProperties props, FactFreshness freshness) {
        this.files = files;
        this.facts = facts;
        this.attempts = attempts;
        this.textRules = textRules;
        this.modelExtractor = modelExtractor;
        this.tx = tx;
        this.modelEnabled = props.model().enabled();
        this.freshness = freshness;
    }

    @Override
    public List<Fact> escalate(String fileId, FactType type, Method extractor, RunContext ctx) {
        // Documents are loaded only for files that actually escalate — most files never get here.
        List<SourceDocument> docs = files.documents(fileId);
        // The "basis": a hash of exactly the documents an extraction reads. New/changed document → new basis.
        String basis = docs.isEmpty() ? Hashing.EMPTY_SET : Hashing.documentSet(docs);
        // Version of the extractor (rules, or prompt+validator+gate+model): part of the cache key.
        String version = extractor == Method.TEXT_RULE ? TextRuleExtractor.VERSION : modelExtractor.version();
        RunStats stats = ctx.stats();

        // Cache: same file, same fact type, same extractor version, same documents → the work is already done.
        if (!ctx.bypassCache() && attempts.find(fileId, type, extractor, version, basis).isPresent()) {
            if (extractor == Method.TEXT_RULE) {
                stats.textRuleCacheHits++;
            } else {
                stats.modelCacheHits++;
            }
            // Its facts (if any) are already in the Fact Store; return the file's current facts.
            return current(fileId, basis);
        }

        Extraction ex;
        if (extractor == Method.TEXT_RULE) {
            // Rules first: deterministic, explainable, effectively free.
            List<Fact> found = textRules.extract(fileId, docs, basis);
            ex = found.isEmpty() ? Extraction.notFound("no matching statements in " + docs.size() + " documents")
                    : Extraction.found(found, found.size() + " statement(s)");
            stats.textRuleRuns++;
        } else {
            // Kill-switch: with the model disabled the condition simply stays UNKNOWN (safe degradation).
            if (!modelEnabled) {
                stats.modelSkippedDisabled++;
                return current(fileId, basis);
            }
            try {
                // The necessity gate inside decides whether a call happens at all; current facts tell it what is known.
                ex = modelExtractor.extract(fileId, docs, basis, current(fileId, basis), ctx);
            } catch (LocalModelClient.ModelUnavailableException e) {
                // Model server down → no guess, no cached failure: the next run retries this file.
                log.warn("Model unavailable for {}: {}", fileId, e.getMessage());
                stats.modelSkippedDisabled++;
                return current(fileId, basis);
            }
            // Account for every outcome — the run statistics are the evidence for the cost story.
            switch (ex.outcome()) {
                case "NOT_NECESSARY" -> stats.modelNotNecessary++;
                case "DEFERRED" -> stats.modelSkippedBudget++;
                case "REJECTED" -> stats.modelRejected++;
                default -> {
                }
            }
            if (ex.modelCalled()) {
                stats.modelCalls++;
                stats.promptTokens += ex.promptTokens();
                stats.completionTokens += ex.completionTokens();
                stats.contextChars += ex.contextChars();
            }
            // Deferred (budget) is not an answer: do not cache it, so a later run with budget picks the file up.
            if (!ex.cacheable()) {
                return current(fileId, basis);
            }
        }

        // Shadow verification: recompute without reading or writing the cache; the store stays untouched.
        if (ctx.bypassCache()) {
            List<Fact> merged = new ArrayList<>(current(fileId, basis));
            merged.addAll(ex.facts());
            return merged;
        }
        // Facts and the attempt record are written atomically: never a fact without its attempt, or vice versa.
        Extraction result = ex;
        tx.executeWithoutResult(s -> {
            result.facts().forEach(facts::insert);
            attempts.save(fileId, type, extractor, version, basis, result.outcome(), result.detail(),
                    result.promptTokens(), result.completionTokens());
        });
        return current(fileId, basis);
    }

    /** The file's facts that are valid right now: current documents + current extractor versions (see FactFreshness). */
    List<Fact> current(String fileId, String docBasis) {
        return facts.findForFile(fileId).stream().filter(f -> freshness.isFresh(f, docBasis)).toList();
    }
}
