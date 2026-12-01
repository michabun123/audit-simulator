package com.mnjlabs.auditsim.web;

import com.mnjlabs.auditsim.domain.Fact;
import com.mnjlabs.auditsim.domain.SourceDocument;
import com.mnjlabs.auditsim.exception.NotFoundException;
import com.mnjlabs.auditsim.repository.FileRepository;
import com.mnjlabs.auditsim.service.FileService;
import com.mnjlabs.auditsim.web.dto.AuditorFactRequest;
import com.mnjlabs.auditsim.web.dto.FileView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Validated
@RestController
public class FileController {

    private final FileService fileService;
    private final FileRepository files;

    public FileController(FileService fileService, FileRepository files) {
        this.fileService = fileService;
        this.files = files;
    }

    @GetMapping("/api/files")
    public List<FileRepository.FileRow> list(@RequestParam(defaultValue = "50") @Min(1) @Max(500) int limit) {
        return files.list(limit);
    }

    /** Screens (structured fields), documents and every fact with its provenance. */
    @GetMapping("/api/files/{id}")
    public FileView get(@PathVariable String id) {
        return fileService.get(id);
    }

    @GetMapping("/api/documents/{id}")
    public SourceDocument document(@PathVariable long id) {
        return files.document(id).orElseThrow(() -> new NotFoundException("Document " + id + " not found"));
    }

    @PostMapping("/api/files/{id}/auditor-facts")
    @ResponseStatus(HttpStatus.CREATED)
    public Fact addAuditorFact(@PathVariable String id, @Valid @RequestBody AuditorFactRequest req) {
        return fileService.addAuditorFact(id, req);
    }
}
