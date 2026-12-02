package com.mnjlabs.auditsim.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.util.List;

/** All tunables in one validated place; a bad value fails at startup instead of silently changing results. */
@Validated
@ConfigurationProperties(prefix = "audit")
public record AuditProperties(@Valid @NotNull Model model, @Valid @NotNull Vector vector, @Valid @NotNull Run run,
                              @Valid @NotNull Demo demo, @NotNull List<String> corsAllowedOrigins) {

    /**
     * @param maxContextChars hard budget for passage text placed in the prompt
     */
    public record Model(boolean enabled, @NotBlank String name, @Min(1) @Max(10) int maxPassages,
                        @Min(100) @Max(8000) int maxContextChars, @Min(50) @Max(2000) int maxOutputTokens) {
    }

    /**
     * Vector index of document chunks in MongoDB Atlas ($vectorSearch, filtered per file).
     *
     * @param minScore Atlas cosine score in [0,1] = (1+cos)/2; passages below it are "not relevant"
     */
    public record Vector(boolean enabled, @Min(8) @Max(8192) int dimensions, @NotNull String queryPrefix,
                         @NotNull String documentPrefix, @Min(80) @Max(4000) int chunkMaxChars,
                         @Min(1) @Max(10_000) int numCandidates,
                         @DecimalMin("0.0") @DecimalMax("1.0") double minScore, @NotNull Duration indexWait) {
    }

    public record Run(@Min(10) @Max(10_000) int pageSize, @Min(0) int defaultMaxModelCalls) {
    }

    /**
     * @param publicMode          true when the demo is reachable from the internet without a login: the synthetic-data
     *                            generator is disabled and every run's AI budget is capped (cost and abuse protection)
     * @param publicMaxModelCalls the AI-call cap per run in public mode
     */
    public record Demo(boolean seedOnStartup, boolean publicMode, @Min(0) @Max(1000) int publicMaxModelCalls) {
    }
}
