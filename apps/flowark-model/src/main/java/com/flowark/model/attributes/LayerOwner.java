package com.flowark.model.attributes;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "The object that owns one layer for the chosen system, so the screen can name it.")
public record LayerOwner(
        @Schema(description = "tool, environment, platform, product, system or workflow.",
                example = "platform")
        String layer,
        @Schema(description = "Id of the owning object.",
                example = "1")
        Long ownerId,
        @Schema(description = "Name of the owning object.",
                example = "Azure Greenfield AKS cluster")
        String ownerName) {
}
