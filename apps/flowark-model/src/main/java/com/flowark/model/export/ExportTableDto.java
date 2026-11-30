package com.flowark.model.export;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A table of Flowark's database and the number of rows in it.")
public record ExportTableDto(
        @Schema(description = "Table name.", example = "systems")
        String name,
        @Schema(description = "Number of rows in the table.", example = "17")
        long rows) {
}
