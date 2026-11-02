package com.flowark.model.product;

import java.time.Instant;

public record ProductDto(
        Long id,
        String name,
        String description,
        Long defaultEnvironmentId,
        Long primaryToolId,
        String investigationModeDefault,
        boolean setupCompleted,
        Instant createdAt,
        Instant updatedAt) {
}
