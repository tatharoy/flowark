package com.flowark.model.environment;


public record EnvironmentDto(
        Long id,
        String name,
        String label,
        int sortOrder) {
}
