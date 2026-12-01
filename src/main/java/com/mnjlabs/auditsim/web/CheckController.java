package com.mnjlabs.auditsim.web;

import com.mnjlabs.auditsim.service.CheckService;
import com.mnjlabs.auditsim.web.dto.CheckView;
import com.mnjlabs.auditsim.web.dto.SaveCheckRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/checks")
public class CheckController {

    private final CheckService checks;

    public CheckController(CheckService checks) {
        this.checks = checks;
    }

    @GetMapping
    public List<CheckView> list() {
        return checks.list();
    }

    @GetMapping("/{id}")
    public CheckView get(@PathVariable long id) {
        return checks.get(id);
    }

    /** Creates v1, or the next version when the key exists. Response includes the diff from the previous version. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CheckView save(@Valid @RequestBody SaveCheckRequest req) {
        return checks.save(req.checkKey(), req.definition(), req.createdBy());
    }
}
