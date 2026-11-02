package com.flowark.model.workflow;

import java.util.List;

public record LogOutcome(
        List<Integer> statusCodes,
        List<Integer> retryableCodes,
        Boolean retryable,
        List<LogIndicator> indicators) {
}
