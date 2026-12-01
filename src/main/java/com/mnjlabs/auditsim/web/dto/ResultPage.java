package com.mnjlabs.auditsim.web.dto;

import com.mnjlabs.auditsim.engine.FileResult;

import java.util.List;

public record ResultPage(long total, int offset, int limit, List<FileResult> items) {
}
