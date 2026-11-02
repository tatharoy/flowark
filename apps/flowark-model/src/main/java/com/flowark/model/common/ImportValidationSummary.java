package com.flowark.model.common;

import java.util.List;

public record ImportValidationSummary(
        int totalRows,
        int validRows,
        int duplicateRows,
        List<ImportRowError> errors,
        List<String> duplicates) {
}
