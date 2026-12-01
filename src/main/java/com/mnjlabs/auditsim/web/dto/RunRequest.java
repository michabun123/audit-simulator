package com.mnjlabs.auditsim.web.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * @param maxModelCalls budget of local-model calls for this run (null → default)
 * @param verifySample  files to recompute without the extraction cache and compare (0 = off)
 */
public record RunRequest(@Min(0) @Max(100_000) Integer maxModelCalls, @Min(0) @Max(1000) Integer verifySample) {
}
