package com.flowark.model.setup;


public record ValidationResultDto(
        boolean valid,
        String message) {
}
