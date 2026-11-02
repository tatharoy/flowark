package com.flowark.model.common;

import java.util.List;

public record ImportResult(
        int imported,
        int updated,
        int skipped,
        List<ImportRowError> errors) {
}
