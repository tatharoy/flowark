package com.flowark.model.setup;


public record SetupStateDto(
        int currentStep,
        boolean completed,
        SetupData data) {
}
