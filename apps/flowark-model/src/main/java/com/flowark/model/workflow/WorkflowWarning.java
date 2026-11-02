package com.flowark.model.workflow;


public record WorkflowWarning(
        String code,
        String message,
        Long fromSystemId,
        Long toSystemId) {
}
