package com.mnjlabs.auditsim.web.dto;

import com.mnjlabs.auditsim.domain.Fact;
import com.mnjlabs.auditsim.domain.SourceDocument;
import com.mnjlabs.auditsim.repository.FileRepository.FieldRow;

import java.util.List;

public record FileView(String id, String displayName, List<FieldRow> fields, List<SourceDocument> documents,
                       List<Fact> facts) {
}
