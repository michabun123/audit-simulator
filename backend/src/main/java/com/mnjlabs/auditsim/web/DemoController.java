package com.mnjlabs.auditsim.web;

import com.mnjlabs.auditsim.demo.SyntheticDataGenerator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
public class DemoController {

    private final SyntheticDataGenerator generator;

    public DemoController(SyntheticDataGenerator generator) {
        this.generator = generator;
    }

    /** Adds N synthetic files (fictional) for scale runs. */
    @PostMapping("/api/demo/synthetic")
    public SyntheticDataGenerator.Summary generate(@RequestParam(defaultValue = "10000") @Min(1) @Max(1_000_000) int count) {
        return generator.generate(count);
    }
}
