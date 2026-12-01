package com.mnjlabs.auditsim.domain;

import java.time.LocalDate;

public record SourceDocument(long id, String fileId, String title, String docType, String content,
                             String contentHash, LocalDate receivedAt) {
}
