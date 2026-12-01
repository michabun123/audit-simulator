package com.mnjlabs.auditsim.web.dto;

import com.mnjlabs.auditsim.domain.FactType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

/** An auditor's decision recorded as a verified fact (e.g. "interested party in Galil Trading Ltd. 2021-01-01…"). */
public record AuditorFactRequest(
        @NotNull FactType factType,
        @Size(max = 20) String period,
        BigDecimal valueNum,
        @Size(max = 300) String valueText,
        LocalDate validFrom,
        LocalDate validTo,
        boolean negated,
        @NotBlank @Size(max = 100) String auditor,
        @NotBlank @Size(max = 1000) String note) {
}
