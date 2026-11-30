package com.flowark.model.export;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "Where Flowark keeps its data right now and what it holds: the input to a data export. "
        + "`trialDatabase` is true for H2 and SQLite, which are only for trying Flowark; an in-memory database "
        + "also loses everything when Flowark stops.")
public record ExportStatusDto(
        @Schema(description = "Database product name.", example = "H2")
        String databaseProduct,
        @Schema(description = "Database version.", example = "2.3.232")
        String databaseVersion,
        @Schema(description = "How long the data lives: `memory` (lost when Flowark stops), `file` (kept in a file next "
                + "to the app) or `server` (a database server).", example = "memory",
                allowableValues = {"memory", "file", "server"})
        String persistence,
        @Schema(description = "True when the database is meant for trying Flowark only (H2 or SQLite).", example = "true")
        boolean trialDatabase,
        @Schema(description = "The JDBC address of the database, without any user name or password.",
                example = "jdbc:h2:mem:flowark")
        String location,
        @Schema(description = "The active Spring profiles, or `default`.", example = "default")
        String profiles,
        @Schema(description = "The version of the database schema (Flowark's latest applied migration).", example = "13")
        String schemaVersion,
        @Schema(description = "The Flowark version.", example = "0.1.0-SNAPSHOT")
        String flowarkVersion,
        @Schema(description = "True when the demo products were loaded at start (flowark.seed.enabled).", example = "true")
        boolean demoData,
        @Schema(description = "Every table with its row count, in the order an export writes them.")
        List<ExportTableDto> tables,
        @Schema(description = "Rows in all tables.", example = "152")
        long totalRows,
        @Schema(description = "Number of tables.", example = "16")
        long totalTables) {
}
