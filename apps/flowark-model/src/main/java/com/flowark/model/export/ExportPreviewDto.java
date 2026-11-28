package com.flowark.model.export;

import com.flowark.model.enums.ExportContent;
import com.flowark.model.enums.ExportTarget;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "What a data export script will contain, without the whole script: its first and last lines, "
        + "the rows per table to compare with the target after loading, and its size and checksum.")
public record ExportPreviewDto(
        @Schema(description = "The database the script is written for.", example = "postgresql")
        ExportTarget target,
        @Schema(description = "Data only, or schema and data.", example = "data")
        ExportContent content,
        @Schema(description = "The name the download is saved as.", example = "flowark-export-2026-11-28-postgresql.sql")
        String fileName,
        @Schema(description = "Rows in the script.", example = "152")
        long rows,
        @Schema(description = "Tables in the script.", example = "16")
        long tables,
        @Schema(description = "Size of the script in bytes.", example = "145412")
        long bytes,
        @Schema(description = "SHA-256 of the script without its last line, which holds this checksum. Valid while the "
                + "data does not change.", example = "9f2c41d8e07b3a5c1d6e8f0a2b4c6d8e0f1a3b5c7d9e1f2a4b6c8d0e2f4a6b8")
        String checksum,
        @Schema(description = "The first lines of the script.", example = "-- Flowark data export\nBEGIN;")
        String head,
        @Schema(description = "The last lines of the script.", example = "COMMIT;")
        String tail,
        @Schema(description = "True when lines between the head and the tail are left out of this preview.", example = "true")
        boolean truncated,
        @Schema(description = "Rows per table.")
        List<ExportTableDto> tableCounts) {
}
