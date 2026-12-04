package com.flowark.api.export;

import com.flowark.api.export.TableDef.ColumnDef;
import com.flowark.api.export.TableDef.ColumnDef.Kind;
import com.flowark.api.export.TableDef.IndexDef;
import com.flowark.model.enums.ExportContent;
import com.flowark.model.enums.ExportTarget;
import com.flowark.model.export.ExportPreviewDto;
import com.flowark.model.export.ExportStatusDto;
import com.flowark.model.export.ExportTableDto;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import javax.sql.DataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Service;

/**
 * Exports everything in Flowark's own database as one SQL script for PostgreSQL, MySQL or Oracle, to move a database
 * that was only for trying Flowark (in-memory H2, SQLite) into a production database once.
 *
 * <p>The tables, columns, keys and indexes are read from the source database's JDBC metadata, so the script never
 * depends on a list kept by hand. It reads the source and never writes to it, and it never connects to the target:
 * the script is the only output.
 */
@Slf4j
@Service
public class ExportService {

    /** Columns that must never leave the database. Secrets belong in the company vault; this one is a leftover. */
    private static final Set<String> NEVER_EXPORTED = Set.of("product_settings.ai_api_key_encrypted");

    private static final int FETCH_SIZE = 500;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'");
    private static final String BASELINE = "<< Flyway Baseline >>";

    private final DataSource dataSource;
    private final Environment environment;
    private final boolean demoData;

    public ExportService(DataSource dataSource, Environment environment,
                         @Value("${flowark.seed.enabled:true}") boolean demoData) {
        this.dataSource = dataSource;
        this.environment = environment;
        this.demoData = demoData;
    }

    /** What the export would read: the database, where it lives, and the rows per table. */
    public ExportStatusDto status() {
        Connection connection = DataSourceUtils.getConnection(dataSource);
        try {
            DatabaseMetaData meta = connection.getMetaData();
            List<TableDef> tables = SchemaReader.read(connection);
            Source source = source(connection, meta);
            List<ExportTableDto> counts = counts(connection, meta, tables);
            long rows = counts.stream().mapToLong(ExportTableDto::rows).sum();
            String profiles = environment.getActiveProfiles().length == 0 ? "default"
                    : String.join(",", environment.getActiveProfiles());
            return new ExportStatusDto(source.product(), source.version(), source.persistence(), source.trial(),
                    source.location(), profiles, source.schemaVersion(), flowarkVersion(), demoData, counts, rows, counts.size());
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot read the database", e);
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }

    /** The first and last lines of the script, its size and checksum and the rows per table; nothing is kept. */
    public ExportPreviewDto preview(ExportTarget target, ExportContent content) {
        PreviewWriter writer = new PreviewWriter();
        Result result = write(target, content, writer);
        return new ExportPreviewDto(target, content, fileName(target), result.rows(), result.tables().size(), writer.bytes(),
                result.checksum(), writer.head(), writer.tail(), writer.truncated(), result.tables());
    }

    public String fileName(ExportTarget target) {
        return "flowark-export-" + LocalDate.now(ZoneOffset.UTC) + "-" + target.value() + ".sql";
    }

    /** What a script holds, for the caller that wrote it. */
    public record Result(long rows, List<ExportTableDto> tables, String checksum) {
    }

    /**
     * The statements that create the tables, keys and indexes of the database Flowark runs on, in the target's syntax and
     * without Flyway's history table. It is what the Flyway baseline migrations of MySQL and Oracle are generated from
     * (and checked against), so those databases cannot drift from the ones whose migrations are written by hand.
     */
    public String schemaDdl(ExportTarget target) {
        Connection connection = DataSourceUtils.getConnection(dataSource);
        try {
            java.io.StringWriter text = new java.io.StringWriter();
            ScriptSink sink = new ScriptSink(text);
            schema(sink, SqlDialect.of(target), SchemaReader.read(connection), null);
            return text.toString();
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot read the database", e);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }

    /** Writes the script to {@code out}, row by row, so a large database is never held in memory. */
    public Result write(ExportTarget target, ExportContent content, Writer out) {
        Connection connection = DataSourceUtils.getConnection(dataSource);
        try {
            return writeScript(connection, SqlDialect.of(target), content, out);
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot read the database", e);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }

    private Result writeScript(Connection connection, SqlDialect dialect, ExportContent content, Writer out)
            throws SQLException, IOException {
        DatabaseMetaData meta = connection.getMetaData();
        List<TableDef> tables = SchemaReader.read(connection);
        Source source = source(connection, meta);
        List<ExportTableDto> counts = counts(connection, meta, tables);
        long rows = counts.stream().mapToLong(ExportTableDto::rows).sum();
        boolean full = content == ExportContent.FULL;
        TableDef history = historyTable();

        long started = System.nanoTime();
        log.debug("writing the {} export ({}) of {} table(s), {} row(s), source {}: table order {}", dialect.label(),
                content, tables.size(), rows, source.product(), tables.stream().map(TableDef::name).toList());
        ScriptSink sink = new ScriptSink(out);
        header(sink, dialect, source, content, rows, tables.size());
        for (String statement : dialect.prologue()) {
            sink.line(statement);
        }
        sink.blank();
        if (full && !dialect.ddlInsideTransaction()) {
            schema(sink, dialect, tables, history);
        }
        sink.line(dialect.begin());
        sink.blank();
        if (full && dialect.ddlInsideTransaction()) {
            schema(sink, dialect, tables, history);
        }
        Map<TableDef, Long> nextIds = new LinkedHashMap<>();
        for (TableDef table : tables) {
            rows(sink, connection, meta, dialect, table, nextIds);
        }
        if (full) {
            baseline(sink, dialect, history, source.schemaVersion());
        }
        if (dialect.counterResetInsideTransaction()) {
            counters(sink, dialect, nextIds);
        }
        sink.line(dialect.commit());
        if (!dialect.counterResetInsideTransaction()) {
            sink.blank();
            counters(sink, dialect, nextIds);
        }
        sink.blank();
        sink.line("-- End of export | Rows: " + rows + " | Tables: " + tables.size());
        String checksum = sink.checksum();
        sink.unhashedLine("-- Checksum (SHA-256 of everything above): " + checksum);
        log.debug("wrote the {} export: {} row(s) in {} table(s), {} ms", dialect.label(), rows, tables.size(),
                (System.nanoTime() - started) / 1_000_000);
        return new Result(rows, counts, checksum);
    }

    private void header(ScriptSink sink, SqlDialect dialect, Source source, ExportContent content, long rows, int tables)
            throws IOException {
        sink.line("-- Flowark data export");
        sink.line("-- Flowark " + flowarkVersion() + " | schema version " + source.schemaVersion() + " | exported "
                + STAMP.format(Instant.now().atOffset(ZoneOffset.UTC)));
        sink.line("-- Source: " + source.description() + " | Target: " + dialect.label() + " | Content: "
                + (content == ExportContent.FULL ? "schema and data" : "data only"));
        sink.line("-- Rows: " + rows + " in " + tables + " tables");
        sink.line(content == ExportContent.FULL
                ? "-- Load it into an empty database. It creates the tables and records Flowark's migration history."
                : "-- Load it into a database that has Flowark's tables but no data (start Flowark once on it, then stop it).");
        sink.blank();
    }

    private void schema(ScriptSink sink, SqlDialect dialect, List<TableDef> tables, TableDef history)
            throws IOException {
        List<String> created = new ArrayList<>();
        List<String> deferred = new ArrayList<>();
        sink.line("-- schema");
        List<TableDef> all = new ArrayList<>(tables);
        if (history != null) {
            all.add(history);
        }
        for (TableDef table : all) {
            sink.line(dialect.createTable(table, created, deferred));
            created.add(table.name());
            for (IndexDef index : table.indexes()) {
                sink.line(dialect.createIndex(table, index));
            }
            sink.blank();
        }
        for (String statement : deferred) {
            sink.line(statement);
        }
        if (!deferred.isEmpty()) {
            sink.blank();
        }
    }

    private void rows(ScriptSink sink, Connection connection, DatabaseMetaData meta, SqlDialect dialect, TableDef table,
                      Map<TableDef, Long> nextIds) throws SQLException, IOException {
        String quote = identifierQuote(meta);
        List<String> selected = new ArrayList<>();
        for (ColumnDef column : table.columns()) {
            selected.add(quote + column.sourceName() + quote);
        }
        List<String> order = new ArrayList<>();
        for (String key : table.primaryKey().isEmpty() ? List.of(table.columns().get(0).name()) : table.primaryKey()) {
            order.add(quote + table.column(key).sourceName() + quote);
        }
        String sql = "SELECT " + String.join(", ", selected) + " FROM " + quote + table.sourceName() + quote
                + " ORDER BY " + String.join(", ", order);
        String columnList = dialect.columns(table.columns().stream().map(ColumnDef::name).toList());
        ColumnDef identity = table.identityColumn().orElse(null);
        long written = 0;
        long max = 0;
        try (Statement statement = connection.createStatement()) {
            statement.setFetchSize(FETCH_SIZE);
            try (ResultSet rs = statement.executeQuery(sql)) {
                while (rs.next()) {
                    if (written == 0) {
                        sink.line("-- " + table.name());
                    }
                    written++;
                    List<String> values = new ArrayList<>();
                    for (int i = 0; i < table.columns().size(); i++) {
                        ColumnDef column = table.columns().get(i);
                        Object value = excluded(table, column) ? null : read(rs, i + 1, column);
                        values.add(dialect.literal(column, value));
                        if (column == identity && value instanceof Number number) {
                            max = Math.max(max, number.longValue());
                        }
                    }
                    sink.line("INSERT INTO " + dialect.quote(table.name()) + " (" + columnList + ") VALUES ("
                            + String.join(", ", values) + ");");
                }
            }
        }
        if (written > 0) {
            sink.blank();
        }
        log.debug("exported {} row(s) of table {}", written, table.name());
        if (identity != null && max > 0) {
            nextIds.put(table, max + 1);
        }
    }

    private static boolean excluded(TableDef table, ColumnDef column) {
        return NEVER_EXPORTED.contains(table.name() + "." + column.name());
    }

    private static Object read(ResultSet rs, int index, ColumnDef column) throws SQLException {
        return switch (column.kind()) {
            case VARCHAR, TEXT -> rs.getString(index);
            case TIMESTAMP -> utcTime(rs, index);
            default -> rs.getObject(index);
        };
    }

    /**
     * The value Flowark's entities hold: a {@code LocalDateTime} that is the UTC time. Hibernate runs with
     * {@code jdbc.time_zone=UTC} and treats a LocalDateTime as a time in the JVM's zone, so on a JVM that is not in UTC
     * the raw column value is shifted by that zone's offset. This reads the column the way Hibernate does (through a
     * UTC calendar) and undoes the shift, so the script holds the time Flowark shows, not the shifted one. On a JVM in
     * UTC (every container) the two are the same. A driver that cannot do this gives the stored text.
     */
    private static Object utcTime(ResultSet rs, int index) throws SQLException {
        try {
            Timestamp timestamp = rs.getTimestamp(index, Calendar.getInstance(TimeZone.getTimeZone(ZoneOffset.UTC)));
            return timestamp == null ? null : LocalDateTime.ofInstant(timestamp.toInstant(), ZoneId.systemDefault());
        } catch (SQLException | UnsupportedOperationException e) {
            return rs.getString(index);
        }
    }

    private void counters(ScriptSink sink, SqlDialect dialect, Map<TableDef, Long> nextIds) throws IOException {
        if (nextIds.isEmpty()) {
            return;
        }
        sink.line("-- move the id counters past the ids above"
                + (dialect.counterResetInsideTransaction() ? "" : " (DDL here, so outside the transaction)"));
        for (Map.Entry<TableDef, Long> entry : nextIds.entrySet()) {
            TableDef table = entry.getKey();
            String statement = dialect.resetCounter(table, table.identityColumn().orElseThrow(), entry.getValue());
            if (statement != null) {
                sink.line(statement);
            }
        }
    }

    /** Flyway's own record that the schema is at the exported version, so it does not migrate the new database. */
    private void baseline(ScriptSink sink, SqlDialect dialect, TableDef history, String version) throws IOException {
        List<Object> values = Arrays.asList(1, version, BASELINE, "BASELINE", BASELINE, null, "flowark-export",
                LocalDateTime.now(ZoneOffset.UTC), 0, true);
        List<String> rendered = new ArrayList<>();
        for (int i = 0; i < values.size(); i++) {
            rendered.add(dialect.literal(history.columns().get(i), values.get(i)));
        }
        sink.line("-- Flyway: the schema is at version " + version);
        sink.line("INSERT INTO " + dialect.quote(history.name()) + " ("
                + dialect.columns(history.columns().stream().map(ColumnDef::name).toList()) + ") VALUES ("
                + String.join(", ", rendered) + ");");
        sink.blank();
    }

    /** The table Flyway keeps its history in, in the form it expects to find it. */
    static TableDef historyTable() {
        List<ColumnDef> columns = List.of(
                column("installed_rank", Kind.INTEGER, 0, false),
                column("version", Kind.VARCHAR, 50, true),
                column("description", Kind.VARCHAR, 200, false),
                column("type", Kind.VARCHAR, 20, false),
                column("script", Kind.VARCHAR, 1000, false),
                column("checksum", Kind.INTEGER, 0, true),
                column("installed_by", Kind.VARCHAR, 100, false),
                column("installed_on", Kind.TIMESTAMP, 0, false),
                column("execution_time", Kind.INTEGER, 0, false),
                column("success", Kind.BOOLEAN, 0, false));
        return new TableDef(SchemaReader.FLYWAY_HISTORY, SchemaReader.FLYWAY_HISTORY, columns, List.of("installed_rank"),
                List.of(), List.of(), List.of(new IndexDef("flyway_schema_history_s_idx", List.of("success"))));
    }

    private static ColumnDef column(String name, Kind kind, int size, boolean nullable) {
        return new ColumnDef(name, name, kind, size, 0, nullable, false);
    }

    // ---- the source database ---------------------------------------------------------------------------------------

    private record Source(String product, String version, String persistence, boolean trial, String location,
                          String schemaVersion) {

        String description() {
            String kind = switch (persistence) {
                case "memory" -> " (in memory)";
                case "file" -> " (file)";
                default -> "";
            };
            return product + kind;
        }
    }

    private Source source(Connection connection, DatabaseMetaData meta) throws SQLException {
        String product = meta.getDatabaseProductName();
        String url = meta.getURL() == null ? "" : meta.getURL();
        String lowerUrl = url.toLowerCase(Locale.ROOT);
        String persistence = lowerUrl.contains(":h2:mem:") ? "memory"
                : lowerUrl.contains(":h2:") || lowerUrl.contains(":sqlite:") ? "file" : "server";
        boolean trial = lowerUrl.contains(":h2:") || lowerUrl.contains(":sqlite:");
        return new Source(product, meta.getDatabaseProductVersion(), persistence, trial, withoutCredentials(url),
                schemaVersion(connection, meta));
    }

    /** The JDBC address with any user name and password taken out. */
    static String withoutCredentials(String url) {
        String cleaned = url.replaceAll("(?i)([;?&])(user|username|password|pwd)=[^;&]*", "$1").replaceAll("//[^/@]*@", "//");
        // taking out the first query parameter must not leave "&" where "?" belongs, or a trailing separator
        cleaned = cleaned.replaceAll("[;?&]+(?=[;&])", "").replaceAll("[;?&]+$", "");
        int ampersand = cleaned.indexOf('&');
        if (ampersand > 0 && cleaned.indexOf('?') < 0 && cleaned.startsWith("jdbc:") && !cleaned.contains(";")) {
            cleaned = cleaned.substring(0, ampersand) + "?" + cleaned.substring(ampersand + 1);
        }
        return cleaned;
    }

    private String schemaVersion(Connection connection, DatabaseMetaData meta) throws SQLException {
        String table = historyTableName(connection, meta);
        if (table == null) {
            return "unknown";
        }
        String quote = identifierQuote(meta);
        String sql = "SELECT " + quote + "version" + quote + ", " + quote + "success" + quote + " FROM " + quote + table + quote
                + " ORDER BY " + quote + "installed_rank" + quote + " DESC";
        try (Statement statement = connection.createStatement(); ResultSet rs = statement.executeQuery(sql)) {
            while (rs.next()) {
                if (rs.getString(1) != null && rs.getBoolean(2)) {
                    return rs.getString(1);
                }
            }
        }
        return "unknown";
    }

    private static String historyTableName(Connection connection, DatabaseMetaData meta) throws SQLException {
        try (ResultSet rs = meta.getTables(SchemaReader.catalogOf(connection), SchemaReader.schemaOf(connection), "%",
                new String[] {"TABLE"})) {
            while (rs.next()) {
                if (SchemaReader.FLYWAY_HISTORY.equalsIgnoreCase(rs.getString("TABLE_NAME"))) {
                    return rs.getString("TABLE_NAME");
                }
            }
        }
        return null;
    }

    private List<ExportTableDto> counts(Connection connection, DatabaseMetaData meta, List<TableDef> tables)
            throws SQLException {
        String quote = identifierQuote(meta);
        List<ExportTableDto> counts = new ArrayList<>();
        for (TableDef table : tables) {
            try (Statement statement = connection.createStatement();
                 ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM " + quote + table.sourceName() + quote)) {
                rs.next();
                counts.add(new ExportTableDto(table.name(), rs.getLong(1)));
            }
        }
        return counts;
    }

    private static String identifierQuote(DatabaseMetaData meta) throws SQLException {
        String quote = meta.getIdentifierQuoteString();
        return quote == null || quote.isBlank() ? "" : quote;
    }

    private static String flowarkVersion() {
        String version = ExportService.class.getPackage().getImplementationVersion();
        return version == null ? "dev" : version;
    }
}
