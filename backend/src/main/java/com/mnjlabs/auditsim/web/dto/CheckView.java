package com.mnjlabs.auditsim.web.dto;

import com.mnjlabs.auditsim.check.CheckDefinition;
import com.mnjlabs.auditsim.check.CheckDiff;
import com.mnjlabs.auditsim.repository.CheckRepository.StoredCheck;

import java.time.Instant;

/** @param diffFromPrevious present only in the response of saving a new version */
public record CheckView(long id, String checkKey, int version, String name, CheckDefinition definition,
                        String createdBy, Instant createdAt, CheckDiff diffFromPrevious) {

    public static CheckView of(StoredCheck s, CheckDiff diff) {
        return new CheckView(s.id(), s.checkKey(), s.version(), s.name(), s.definition(), s.createdBy(), s.createdAt(), diff);
    }
}
