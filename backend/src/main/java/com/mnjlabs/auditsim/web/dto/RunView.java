package com.mnjlabs.auditsim.web.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.mnjlabs.auditsim.repository.RunRepository.RunRow;

import java.time.Instant;

public record RunView(long id, long checkId, String checkKey, int checkVersion, String status, Instant startedAt,
                      Instant finishedAt, JsonNode stats) {

    public static RunView of(RunRow r, CheckView c) {
        return new RunView(r.id(), r.checkId(), c.checkKey(), c.version(), r.status(), r.startedAt(), r.finishedAt(), r.stats());
    }
}
