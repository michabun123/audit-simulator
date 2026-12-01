package com.mnjlabs.auditsim.service;

import com.mnjlabs.auditsim.domain.Fact;
import com.mnjlabs.auditsim.domain.Method;
import com.mnjlabs.auditsim.exception.NotFoundException;
import com.mnjlabs.auditsim.extraction.Hashing;
import com.mnjlabs.auditsim.repository.FactRepository;
import com.mnjlabs.auditsim.repository.FileRepository;
import com.mnjlabs.auditsim.web.dto.AuditorFactRequest;
import com.mnjlabs.auditsim.web.dto.FileView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class FileService {

    private static final Logger log = LoggerFactory.getLogger(FileService.class);

    private final FileRepository files;
    private final FactRepository facts;

    public FileService(FileRepository files, FactRepository facts) {
        this.files = files;
        this.facts = facts;
    }

    public FileView get(String id) {
        FileRepository.FileRow f = files.find(id).orElseThrow(() -> new NotFoundException("File " + id + " not found"));
        return new FileView(f.id(), f.displayName(), files.fields(id), files.documents(id), facts.findForFile(id));
    }

    /**
     * An auditor resolves an UNRESOLVED case. The decision becomes a verified, authoritative fact with the
     * auditor as provenance — every later run of every check reuses it (feedback loop).
     */
    public Fact addAuditorFact(String fileId, AuditorFactRequest req) {
        files.find(fileId).orElseThrow(() -> new NotFoundException("File " + fileId + " not found"));
        if (req.validFrom() != null && req.validTo() != null && req.validFrom().isAfter(req.validTo())) {
            throw new IllegalArgumentException("validFrom must not be after validTo");
        }
        String basis = Hashing.sha256(String.join("|", fileId, req.factType().name(), String.valueOf(req.valueText()),
                String.valueOf(req.validFrom()), String.valueOf(req.validTo()), String.valueOf(req.negated()), req.auditor()));
        Fact fact = new Fact(null, fileId, req.factType(), req.period(), req.valueNum(), req.valueText(), req.validFrom(),
                req.validTo(), req.negated(), Method.AUDITOR, true, 1.0, "auditor:" + req.auditor(), null, req.note(),
                "auditor-1", basis);
        long id = facts.insert(fact);
        log.info("Auditor {} added {} fact {} to file {}", req.auditor(), req.factType(), id, fileId);
        return facts.findById(id);
    }
}
