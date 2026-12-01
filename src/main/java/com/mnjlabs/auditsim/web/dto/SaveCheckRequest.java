package com.mnjlabs.auditsim.web.dto;

import com.mnjlabs.auditsim.check.CheckDefinition;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Saving under an existing key creates the next immutable version. */
public record SaveCheckRequest(
        @NotBlank @Size(max = 100) @Pattern(regexp = "[A-Z0-9_]+", message = "UPPER_SNAKE_CASE") String checkKey,
        @NotBlank @Size(max = 100) String createdBy,
        @NotNull @Valid CheckDefinition definition) {
}
