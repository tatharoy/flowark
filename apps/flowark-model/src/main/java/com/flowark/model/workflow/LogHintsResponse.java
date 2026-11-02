package com.flowark.model.workflow;


public record LogHintsResponse(
        LogOutcome success,
        LogOutcome failure) {
}
