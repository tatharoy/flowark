package com.flowark.model.common;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "One page of results plus paging metadata. Request pages with the optional page, "
        + "size and sort query parameters.")
public record PageResponse<T>(
        @Schema(description = "The items on this page.")
        List<T> content,
        @Schema(description = "Total number of items across all pages.",
                example = "42")
        long totalElements,
        @Schema(description = "Total number of pages for the current page size.",
                example = "3")
        int totalPages,
        @Schema(description = "Zero-based index of this page.",
                example = "0")
        int number,
        @Schema(description = "Page size used for this response (default 20, maximum 200).",
                example = "20")
        int size) {
}
