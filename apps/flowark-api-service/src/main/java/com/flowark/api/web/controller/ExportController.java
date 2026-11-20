package com.flowark.api.web.controller;

import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.ExportSection;
import com.flowark.api.service.SqlExportService;
import com.flowark.api.web.exception.BadRequestException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Exports the whole database as one portable SQL file, to move a configuration tried in memory to a real database. */
@RestController
@RequestMapping("/api/v1/export")
@Tag(name = "Export")
public class ExportController {

    private static final MediaType SQL = MediaType.parseMediaType("application/sql");

    private final SqlExportService service;

    public ExportController(SqlExportService service) {
        this.service = service;
    }

    @GetMapping(value = "/sql", produces = "application/sql")
    @Operation(operationId = "exportSql", summary = "Export the database as one portable SQL file",
            description = "Returns the whole database as ANSI SQL: `CREATE TABLE` for every table and an `INSERT` "
                    + "per row, in an order that never violates a foreign key (organizations and products first, "
                    + "dashboard links last). No vendor-specific syntax, so the file loads into PostgreSQL, MySQL, "
                    + "SQL Server or any other relational database to carry over a configuration tried on the "
                    + "in-memory database. `include` selects `ddl` (schema only), `dml` (data only) or `all` "
                    + "(default, both).\n\nExample: `GET /api/v1/export/sql?include=all`")
    @Errors({400})
    public ResponseEntity<byte[]> exportSql(
            @Parameter(description = "Which part to export: `all` (default), `ddl` or `dml`.", example = "all")
            @RequestParam(defaultValue = "all") String include) {
        Set<ExportSection> sections = sections(include);
        byte[] body = service.export(sections).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok().contentType(SQL)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename("flowark-export.sql").build().toString())
                .body(body);
    }

    private static Set<ExportSection> sections(String include) {
        if ("all".equalsIgnoreCase(include)) {
            return EnumSet.allOf(ExportSection.class);
        }
        Set<ExportSection> sections = EnumSet.noneOf(ExportSection.class);
        for (String part : include.split(",")) {
            sections.add(section(part.trim()));
        }
        return sections;
    }

    private static ExportSection section(String part) {
        try {
            return ExportSection.valueOf(part.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(
                    "include must be 'all', 'ddl', 'dml' or a comma-separated combination, not '" + part + "'");
        }
    }
}
