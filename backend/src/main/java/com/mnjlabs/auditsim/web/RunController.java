package com.mnjlabs.auditsim.web;

import com.mnjlabs.auditsim.config.AuditProperties;
import com.mnjlabs.auditsim.domain.Outcome;
import com.mnjlabs.auditsim.engine.FileResult;
import com.mnjlabs.auditsim.exception.NotFoundException;
import com.mnjlabs.auditsim.repository.RunRepository;
import com.mnjlabs.auditsim.service.CheckService;
import com.mnjlabs.auditsim.service.RunService;
import com.mnjlabs.auditsim.web.dto.ResultPage;
import com.mnjlabs.auditsim.web.dto.RunRequest;
import com.mnjlabs.auditsim.web.dto.RunView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Validated
@RestController
public class RunController {

    private final RunService runService;
    private final RunRepository runs;
    private final CheckService checks;
    private final AuditProperties.Demo demo;

    public RunController(RunService runService, RunRepository runs, CheckService checks, AuditProperties props) {
        this.runService = runService;
        this.runs = runs;
        this.checks = checks;
        this.demo = props.demo();
    }

    /** Synchronous run (fine for the prototype; production: async job + progress, see README). */
    @PostMapping("/api/checks/{checkId}/runs")
    public RunView run(@PathVariable long checkId, @Valid @RequestBody(required = false) RunRequest req) {
        RunRequest r = req != null ? req : new RunRequest(null, 0);
        Integer budget = r.maxModelCalls();
        int sample = r.verifySample() != null ? r.verifySample() : 0;
        if (demo.publicMode()) {
            // Internet-facing demo: a visitor can never spend more than the capped AI budget per run.
            budget = Math.min(budget != null ? budget : demo.publicMaxModelCalls(), demo.publicMaxModelCalls());
            sample = Math.min(sample, 10);
        }
        var row = runService.run(checkId, budget, sample);
        return RunView.of(row, checks.get(row.checkId()));
    }

    @GetMapping("/api/runs")
    public List<RunView> recent(@RequestParam(defaultValue = "20") @Min(1) @Max(200) int limit) {
        return runs.recent(limit).stream().map(r -> RunView.of(r, checks.get(r.checkId()))).toList();
    }

    @GetMapping("/api/runs/{runId}")
    public RunView get(@PathVariable long runId) {
        var r = runService.get(runId);
        return RunView.of(r, checks.get(r.checkId()));
    }

    @GetMapping("/api/runs/{runId}/results")
    public ResultPage results(@PathVariable long runId,
                              @RequestParam(required = false) Outcome outcome,
                              @RequestParam(required = false) Boolean needsReview,
                              @RequestParam(defaultValue = "0") @Min(0) int offset,
                              @RequestParam(defaultValue = "50") @Min(1) @Max(500) int limit) {
        runService.get(runId);
        return new ResultPage(runs.countResults(runId, outcome, needsReview), offset, limit,
                runs.results(runId, outcome, needsReview, offset, limit));
    }

    @GetMapping("/api/runs/{runId}/results/{fileId}")
    public FileResult result(@PathVariable long runId, @PathVariable String fileId) {
        return runs.result(runId, fileId)
                .orElseThrow(() -> new NotFoundException("No result for file " + fileId + " in run " + runId));
    }
}
