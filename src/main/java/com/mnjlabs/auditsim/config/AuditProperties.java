package com.mnjlabs.auditsim.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

@Validated
@ConfigurationProperties(prefix = "audit")
public record AuditProperties(@Valid @NotNull Model model, @Valid @NotNull Run run, @Valid @NotNull Demo demo) {

    public record Model(boolean enabled, @NotBlank String baseUrl, @NotBlank String name, @NotNull Duration timeout,
                        @Min(1) @Max(10) int maxPassages, @Min(100) @Max(4000) int maxPassageChars) {
    }

    public record Run(@Min(10) @Max(10_000) int pageSize, @Min(0) int defaultMaxModelCalls) {
    }

    public record Demo(boolean seedOnStartup) {
    }
}
