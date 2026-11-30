package com.flowark.api.web.controller;

import com.flowark.api.config.doc.Errors;
import com.flowark.api.export.ExportService;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.model.common.FieldErrorDetail;
import com.flowark.model.enums.ExportContent;
import com.flowark.model.enums.ExportTarget;
import com.flowark.model.export.ExportPreviewDto;
import com.flowark.model.export.ExportStatusDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Exports everything in Flowark's database as a SQL script for PostgreSQL, MySQL or Oracle, to move a database that was
 * only for trying Flowark (in-memory H2, SQLite) into a production database once. Read-only: it never writes to the
 * source and never connects to the target.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/export")
@Tag(name = "Export")
public class ExportController {

    private static final String SQL = "application/sql";

    private final ExportService service;

    public ExportController(ExportService service) {
        this.service = service;
    }

    @GetMapping("/status")
    @Operation(operationId = "getExportStatus", summary = "Where the data is now and what it holds",
            description = "Returns the database Flowark runs on (product, version, JDBC address without credentials, "
                    + "Spring profiles), whether it keeps data (`memory`, `file` or `server`), whether it is only for "
                    + "trying Flowark (`trialDatabase`: H2 or SQLite), the schema version and the rows per table. Use "
                    + "it before an export to see what will be exported, and after loading the script into the new "
                    + "database to check that the same rows arrived.\n\nExample: `GET /api/v1/export/status`")
    @Errors({})
    public ExportStatusDto status() {
        log.info("get the data export status");
        ExportStatusDto status = service.status();
        log.debug("data export status: {} {} ({}), {} tables, {} rows", status.databaseProduct(),
                status.databaseVersion(), status.persistence(), status.tables().size(), status.totalRows());
        return status;
    }

    @GetMapping("/preview")
    @Operation(operationId = "previewExport", summary = "Preview a data export script",
            description = "Builds the script for the chosen database and returns its first and last lines, its size "
                    + "and SHA-256 checksum and the rows per table, without returning the whole script. Compare the "
                    + "rows per table with `GET /api/v1/export/status` on the new database after loading.\n\n"
                    + "Example: `GET /api/v1/export/preview?target=postgresql&content=data`")
    @Errors({400})
    public ExportPreviewDto preview(
            @Parameter(description = "The database to write the script for: `postgresql`, `mysql` (also MariaDB, "
                    + "Aurora MySQL, Percona) or `oracle`.", example = "postgresql")
            @RequestParam String target,
            @Parameter(description = "`data` (default): only the rows, for a database that already has Flowark's tables. "
                    + "`full`: also the tables and Flowark's migration history, for an empty database.", example = "data")
            @RequestParam(defaultValue = "data") String content) {
        ExportTarget exportTarget = targetOf(target);
        ExportContent exportContent = contentOf(content);
        log.info("preview a data export for {} ({})", exportTarget, exportContent);
        ExportPreviewDto preview = service.preview(exportTarget, exportContent);
        log.debug("previewed a data export for {} ({}): {} tables, {} rows, {} bytes", exportTarget, exportContent,
                preview.tables(), preview.rows(), preview.bytes());
        return preview;
    }

    @GetMapping(value = "/script", produces = SQL)
    @Operation(operationId = "downloadExportScript", summary = "Download everything as a SQL script",
            description = "Streams every row of the database as a SQL script for the chosen database, saved as "
                    + "`flowark-export-<date>-<target>.sql`. Rows keep their ids, parents are written before the rows "
                    + "that reference them, and the rows load in one transaction. Secrets are never exported. Run the "
                    + "script with your own tools (`psql`, `mysql`, `sqlplus`); Flowark never connects to the target "
                    + "database.\n\nExample: `GET /api/v1/export/script?target=mysql&content=full`",
            responses = @ApiResponse(responseCode = "200", description = "The SQL script",
                    content = @Content(mediaType = SQL)))
    @Errors({400})
    public void script(
            @Parameter(description = "The database to write the script for: `postgresql`, `mysql` or `oracle`.",
                    example = "postgresql")
            @RequestParam String target,
            @Parameter(description = "`data` (default) or `full`; see the preview.", example = "data")
            @RequestParam(defaultValue = "data") String content,
            HttpServletResponse response) throws IOException {
        ExportTarget exportTarget = targetOf(target);
        ExportContent exportContent = contentOf(content);
        log.info("download a data export script for {} ({})", exportTarget, exportContent);
        response.setContentType(SQL);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.attachment().filename(service.fileName(exportTarget)).build().toString());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        Writer writer = response.getWriter();
        service.write(exportTarget, exportContent, writer);
        writer.flush();
        log.info("data export script for {} ({}) sent", exportTarget, exportContent);
    }

    private static ExportTarget targetOf(String target) {
        try {
            return ExportTarget.parse(target);
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(e.getMessage(), List.of(new FieldErrorDetail("target", e.getMessage())));
        }
    }

    private static ExportContent contentOf(String content) {
        try {
            return ExportContent.parse(content);
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(e.getMessage(), List.of(new FieldErrorDetail("content", e.getMessage())));
        }
    }
}
