package com.mnjlabs.auditsim.service;

import com.mnjlabs.auditsim.check.CheckCompiler;
import com.mnjlabs.auditsim.check.CheckDefinition;
import com.mnjlabs.auditsim.check.CheckDiff;
import com.mnjlabs.auditsim.check.CompiledCheck;
import com.mnjlabs.auditsim.exception.NotFoundException;
import com.mnjlabs.auditsim.repository.CheckRepository;
import com.mnjlabs.auditsim.repository.CheckRepository.StoredCheck;
import com.mnjlabs.auditsim.web.dto.CheckView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Checks are data: saving a new version compiles it first (invalid checks never reach a run),
 * versions are immutable (every result is reproducible), and each new version reports its diff.
 */
@Service
public class CheckService {

    private static final Logger log = LoggerFactory.getLogger(CheckService.class);

    private final CheckRepository checks;
    private final CheckCompiler compiler;

    public CheckService(CheckRepository checks, CheckCompiler compiler) {
        this.checks = checks;
        this.compiler = compiler;
    }

    @Transactional
    public CheckView save(String checkKey, CheckDefinition def, String createdBy) {
        compiler.compile(0, checkKey, 0, def); // validate before persisting
        StoredCheck prev = checks.findLatest(checkKey).orElse(null);
        int version = prev != null ? prev.version() + 1 : 1;
        long id = checks.insert(checkKey, version, def, createdBy);
        CheckDiff diff = prev != null ? CheckDiff.between(prev.definition(), def) : null;
        log.info("Saved check {} v{} (id={}) by {}{}", checkKey, version, id, createdBy,
                diff != null ? " changes=" + diff.changes() : "");
        return CheckView.of(checks.findById(id).orElseThrow(), diff);
    }

    public List<CheckView> list() {
        return checks.findAll().stream().map(c -> CheckView.of(c, null)).toList();
    }

    public CheckView get(long id) {
        return CheckView.of(stored(id), null);
    }

    public StoredCheck stored(long id) {
        return checks.findById(id).orElseThrow(() -> new NotFoundException("Check " + id + " not found"));
    }

    public CompiledCheck compiled(long id) {
        StoredCheck s = stored(id);
        return compiler.compile(s.id(), s.checkKey(), s.version(), s.definition());
    }
}
