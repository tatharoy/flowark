package com.flowark.model.workflow;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Toggle a workflow's favorite flag.")
public record FavoriteRequest(
        @Schema(description = "True to mark as favorite, false to remove.",
                example = "true")
        boolean favorite) {
}
