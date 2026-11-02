package com.flowark.model.common;


public record ImportRowError(
        int row,
        String message) {
}
