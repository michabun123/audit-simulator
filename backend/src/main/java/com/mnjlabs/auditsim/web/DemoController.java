package com.mnjlabs.auditsim.web;

import com.mnjlabs.auditsim.config.AuditProperties;
import com.mnjlabs.auditsim.demo.SyntheticDataGenerator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@Validated
@RestController
public class DemoController {

    /** What the UI needs to know about the deployment mode. */
    public record DemoConfig(boolean publicMode, int maxModelCalls) {
    }

    private final SyntheticDataGenerator generator;
    private final AuditProperties.Demo demo;

    public DemoController(SyntheticDataGenerator generator, AuditProperties props) {
        this.generator = generator;
        this.demo = props.demo();
    }

    @GetMapping("/api/demo/config")
    public DemoConfig config() {
        return new DemoConfig(demo.publicMode(), demo.publicMaxModelCalls());
    }

    /** Adds N synthetic files (fictional) for scale runs. Disabled when the demo is public (abuse and cost protection). */
    @PostMapping("/api/demo/synthetic")
    public SyntheticDataGenerator.Summary generate(@RequestParam(defaultValue = "10000") @Min(1) @Max(1_000_000) int count) {
        if (demo.publicMode()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "The data generator is disabled in the public demo");
        }
        return generator.generate(count);
    }
}
