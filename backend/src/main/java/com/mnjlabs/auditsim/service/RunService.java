package com.mnjlabs.auditsim.service;

import com.mnjlabs.auditsim.check.CompiledCheck;
import com.mnjlabs.auditsim.config.AuditProperties;
import com.mnjlabs.auditsim.domain.Fact;
import com.mnjlabs.auditsim.domain.Method;
import com.mnjlabs.auditsim.engine.FileEvaluator;
import com.mnjlabs.auditsim.engine.FileResult;
import com.mnjlabs.auditsim.engine.RunContext;
import com.mnjlabs.auditsim.engine.RunStats;
import com.mnjlabs.auditsim.exception.NotFoundException;
import com.mnjlabs.auditsim.extraction.ExtractionService;
import com.mnjlabs.auditsim.extraction.FactFreshness;
import com.mnjlabs.auditsim.extraction.Hashing;
import com.mnjlabs.auditsim.repository.FactRepository;
import com.mnjlabs.auditsim.repository.FileRepository;
import com.mnjlabs.auditsim.repository.RunRepository;
import com.mnjlabs.auditsim.repository.RunRepository.RunRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Runs a check over ALL files in pages: one query for the page's facts, one for its document hashes, in-memory
 * evaluation, one batch insert for results. Extraction happens only inside FileEvaluator's escalation.
 */
@Service
public class RunService {

    private static final Logger log = LoggerFactory.getLogger(RunService.class);

    private final CheckService checks;
    private final FileRepository files;
    private final FactRepository facts;
    private final RunRepository runs;
    private final FileEvaluator evaluator;
    private final ExtractionService extraction;
    private final AuditProperties props;
    private final FactFreshness freshness;

    public RunService(CheckService checks, FileRepository files, FactRepository facts, RunRepository runs,
                      FileEvaluator evaluator, ExtractionService extraction, AuditProperties props,
                      FactFreshness freshness) {
        this.freshness = freshness;
        this.checks = checks;
        this.files = files;
        this.facts = facts;
        this.runs = runs;
        this.evaluator = evaluator;
        this.extraction = extraction;
        this.props = props;
    }

    /**
     * @param maxModelCalls budget for this run; files beyond it stay UNKNOWN and are picked up by a later run
     * @param verifySample  number of random files to recompute WITHOUT the extraction cache (shadow check)
     */
    public RunRow run(long checkId, Integer maxModelCalls, int verifySample) {
        CompiledCheck check = checks.compiled(checkId);
        int budget = maxModelCalls != null ? maxModelCalls : props.run().defaultMaxModelCalls();
        long runId = runs.start(checkId);
        RunContext ctx = new RunContext(budget, false);
        RunStats stats = ctx.stats();
        long start = System.currentTimeMillis();
        List<FileResult> sample = new ArrayList<>();
        log.info("Run {} started: {} v{} [{}], model budget {}", runId, check.checkKey(), check.version(),
                check.conditions().stream().map(c -> c.describe()).toList(), budget);
        try {
            String after = "";
            List<String> ids;
            while (!(ids = files.idsAfter(after, props.run().pageSize())).isEmpty()) {
                Map<String, List<Fact>> pageFacts = facts.findForFiles(ids, check.factTypes());
                Map<String, String> hashes = files.documentSetHashes(ids);
                List<FileResult> results = new ArrayList<>(ids.size());
                for (String id : ids) {
                    String basis = hashes.getOrDefault(id, Hashing.EMPTY_SET);
                    List<Fact> fresh = pageFacts.getOrDefault(id, List.of()).stream()
                            .filter(f -> freshness.isFresh(f, basis)).toList();
                    FileResult r = evaluator.evaluate(id, check, fresh, extraction, ctx);
                    results.add(r);
                    stats.files++;
                    stats.outcome(r.outcome());
                    if (r.needsReview()) {
                        stats.needsReview++;
                    }
                    reservoir(sample, r, verifySample, stats.files);
                }
                runs.insertResults(runId, results);
                after = ids.getLast();
            }
            shadowVerify(check, sample, budget, stats);
            stats.durationMs = System.currentTimeMillis() - start;
            runs.finish(runId, "COMPLETED", stats);
            log.info("Run {} completed: files={} outcomes={} textRuns={} modelCalls={} cacheHits(text/model)={}/{} in {} ms",
                    runId, stats.files, stats.outcomes, stats.textRuleRuns, stats.modelCalls, stats.textRuleCacheHits,
                    stats.modelCacheHits, stats.durationMs);
        } catch (RuntimeException e) {
            stats.durationMs = System.currentTimeMillis() - start;
            runs.finish(runId, "FAILED", stats);
            throw e;
        }
        return get(runId);
    }

    /**
     * Recompute sampled files from structured/auditor facts only, re-running text/model extraction without the
     * cache and without writing; any difference to the cached outcome means the cache must not be trusted.
     */
    private void shadowVerify(CompiledCheck check, List<FileResult> sample, int budget, RunStats stats) {
        if (sample.isEmpty()) {
            return;
        }
        RunContext shadow = new RunContext(budget, true);
        Map<String, List<Fact>> base = facts.findForFiles(sample.stream().map(FileResult::fileId).toList(), check.factTypes());
        for (FileResult cached : sample) {
            List<Fact> authoritative = base.getOrDefault(cached.fileId(), List.of()).stream()
                    .filter(f -> f.method() == Method.STRUCTURED || f.method() == Method.AUDITOR).toList();
            FileResult fresh = evaluator.evaluate(cached.fileId(), check, authoritative, extraction, shadow);
            stats.shadowCompared++;
            if (fresh.outcome() != cached.outcome()) {
                stats.shadowMismatches++;
                stats.shadowMismatchFiles.add(cached.fileId());
            }
        }
        stats.shadowModelCalls = shadow.stats().modelCalls;
    }

    private static void reservoir(List<FileResult> sample, FileResult r, int size, long seen) {
        if (size <= 0) {
            return;
        }
        if (sample.size() < size) {
            sample.add(r);
        } else {
            long j = ThreadLocalRandom.current().nextLong(seen);
            if (j < size) {
                sample.set((int) j, r);
            }
        }
    }

    public RunRow get(long runId) {
        return runs.find(runId).orElseThrow(() -> new NotFoundException("Run " + runId + " not found"));
    }
}
