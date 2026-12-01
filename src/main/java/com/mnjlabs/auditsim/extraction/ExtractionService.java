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
 * Runs an extractor for one (file, fact type) — at most once per (extractor version, document-set hash).
 * The attempt cache also remembers "searched, found nothing", so negative results are never paid for twice.
 * The model call happens OUTSIDE the DB transaction; only the write is transactional.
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

    public ExtractionService(FileRepository files, FactRepository facts, AttemptRepository attempts,
                             TextRuleExtractor textRules, ModelExtractor modelExtractor, TransactionTemplate tx,
                             AuditProperties props) {
        this.files = files;
        this.facts = facts;
        this.attempts = attempts;
        this.textRules = textRules;
        this.modelExtractor = modelExtractor;
        this.tx = tx;
        this.modelEnabled = props.model().enabled();
    }

    @Override
    public List<Fact> escalate(String fileId, FactType type, Method extractor, RunContext ctx) {
        List<SourceDocument> docs = files.documents(fileId);
        String basis = docs.isEmpty() ? Hashing.EMPTY_SET : Hashing.documentSet(docs);
        String version = extractor == Method.TEXT_RULE ? TextRuleExtractor.VERSION : modelExtractor.version();
        RunStats stats = ctx.stats();

        if (!ctx.bypassCache() && attempts.find(fileId, type, extractor, version, basis).isPresent()) {
            if (extractor == Method.TEXT_RULE) {
                stats.textRuleCacheHits++;
            } else {
                stats.modelCacheHits++;
            }
            return current(fileId, basis);
        }

        Extraction ex;
        if (extractor == Method.TEXT_RULE) {
            List<Fact> found = textRules.extract(fileId, docs, basis);
            ex = found.isEmpty() ? Extraction.notFound("no matching statements in " + docs.size() + " documents")
                    : Extraction.found(found, found.size() + " statement(s)");
            stats.textRuleRuns++;
        } else {
            if (!modelEnabled) {
                stats.modelSkippedDisabled++;
                return current(fileId, basis);
            }
            if (!ctx.modelBudgetLeft()) {
                stats.modelSkippedBudget++;   // stays UNKNOWN; picked up by the next run (no attempt recorded)
                return current(fileId, basis);
            }
            try {
                ex = modelExtractor.extract(fileId, docs, basis);
            } catch (LocalModelClient.ModelUnavailableException e) {
                log.warn("Model unavailable for {}: {}", fileId, e.getMessage());
                stats.modelSkippedDisabled++;
                return current(fileId, basis);
            }
            if (ex.promptTokens() > 0 || ex.completionTokens() > 0) {
                stats.modelCalls++;
            }
            stats.promptTokens += ex.promptTokens();
            stats.completionTokens += ex.completionTokens();
            if ("REJECTED".equals(ex.outcome())) {
                stats.modelRejected++;
            }
        }

        if (ctx.bypassCache()) {
            // Shadow verification: recompute without touching the store.
            List<Fact> merged = new ArrayList<>(current(fileId, basis));
            merged.addAll(ex.facts());
            return merged;
        }
        Extraction result = ex;
        tx.executeWithoutResult(s -> {
            result.facts().forEach(facts::insert);
            attempts.save(fileId, type, extractor, version, basis, result.outcome(), result.detail(),
                    result.promptTokens(), result.completionTokens());
        });
        return current(fileId, basis);
    }

    /** Facts of the file that are still valid for its current documents (stale text/model facts are ignored). */
    List<Fact> current(String fileId, String docBasis) {
        return facts.findForFile(fileId).stream().filter(f -> FactFreshness.isFresh(f, docBasis)).toList();
    }
}
