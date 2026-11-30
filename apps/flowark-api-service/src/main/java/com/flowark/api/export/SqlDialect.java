package com.flowark.api.export;

import com.flowark.api.export.TableDef.ColumnDef;
import com.flowark.api.export.TableDef.ColumnDef.Kind;
import com.flowark.api.export.TableDef.ForeignKeyDef;
import com.flowark.api.export.TableDef.IndexDef;
import com.flowark.model.enums.ExportTarget;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * How one target database writes the script: identifiers, column types, generated ids, literals, the transaction and
 * how an id counter is moved past the ids that were inserted. A dialect holds no state.
 */
abstract class SqlDialect {

    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSS");

    static SqlDialect of(ExportTarget target) {
        return switch (target) {
            case POSTGRESQL -> new PostgresDialect();
            case MYSQL -> new MysqlDialect();
            case ORACLE -> new OracleDialect();
        };
    }

    abstract ExportTarget target();

    abstract String label();

    /** Statements at the top of the script, before anything is created or inserted. */
    abstract List<String> prologue();

    abstract String begin();

    abstract String commit();

    /** True when creating tables can be rolled back with the rows (PostgreSQL); MySQL and Oracle commit each one. */
    abstract boolean ddlInsideTransaction();

    /** True when moving the id counters is part of the transaction (PostgreSQL); in MySQL and Oracle it is DDL. */
    abstract boolean counterResetInsideTransaction();

    abstract String type(ColumnDef column);

    /** The text after the type of a generated id column. */
    abstract String identityClause();

    /** The text after the closing bracket of {@code CREATE TABLE}. */
    String tableSuffix() {
        return "";
    }

    /** A statement that makes the next generated id {@code next}; null when the dialect computes it itself. */
    abstract String resetCounter(TableDef table, ColumnDef id, long next);

    abstract String booleanLiteral(boolean value);

    abstract String timestampLiteral(String text);

    abstract String stringLiteral(ColumnDef column, String text);

    String quote(String identifier) {
        return '"' + identifier + '"';
    }

    // ---- DDL ----------------------------------------------------------------------------------------------------------

    String createTable(TableDef table, List<String> createdBefore, List<String> deferredKeys) {
        List<String> lines = new ArrayList<>();
        for (ColumnDef column : table.columns()) {
            lines.add("  " + columnDefinition(column));
        }
        if (!table.primaryKey().isEmpty()) {
            lines.add("  PRIMARY KEY (" + columns(table.primaryKey()) + ")");
        }
        for (List<String> unique : table.uniques()) {
            lines.add("  UNIQUE (" + columns(unique) + ")");
        }
        for (ForeignKeyDef key : table.foreignKeys()) {
            String clause = foreignKey(key);
            if (createdBefore.contains(key.referencedTable()) || key.referencedTable().equals(table.name())) {
                lines.add("  " + clause);
            } else {
                deferredKeys.add("ALTER TABLE " + quote(table.name()) + " ADD " + clause + ";");
            }
        }
        return "CREATE TABLE " + quote(table.name()) + " (\n" + String.join(",\n", lines) + "\n)" + tableSuffix() + ";";
    }

    String columnDefinition(ColumnDef column) {
        return quote(column.name()) + " " + type(column) + (column.identity() ? identityClause() : "")
                + (column.nullable() ? "" : " NOT NULL");
    }

    String foreignKey(ForeignKeyDef key) {
        String rule = switch (key.onDelete()) {
            case CASCADE -> " ON DELETE CASCADE";
            case SET_NULL -> " ON DELETE SET NULL";
            case NONE -> "";
        };
        return "FOREIGN KEY (" + columns(key.columns()) + ") REFERENCES " + quote(key.referencedTable()) + " ("
                + columns(key.referencedColumns()) + ")" + rule;
    }

    String createIndex(TableDef table, IndexDef index) {
        return "CREATE INDEX " + quote(index.name()) + " ON " + quote(table.name()) + " (" + indexColumns(table, index) + ");";
    }

    String indexColumns(TableDef table, IndexDef index) {
        return columns(index.columns());
    }

    final String columns(List<String> names) {
        List<String> quoted = new ArrayList<>();
        names.forEach(n -> quoted.add(quote(n)));
        return String.join(", ", quoted);
    }

    // ---- values -------------------------------------------------------------------------------------------------------

    final String literal(ColumnDef column, Object value) {
        if (value == null) {
            return "NULL";
        }
        return switch (column.kind()) {
            case BOOLEAN -> booleanLiteral(truth(value));
            case INTEGER, BIGINT, DECIMAL -> number(value);
            case TIMESTAMP -> timestampLiteral(timestampText(value));
            case VARCHAR, TEXT -> stringLiteral(column, value.toString());
        };
    }

    private static boolean truth(Object value) {
        if (value instanceof Boolean flag) {
            return flag;
        }
        if (value instanceof Number number) {
            return number.intValue() != 0;
        }
        String text = value.toString().trim().toLowerCase(java.util.Locale.ROOT);
        return "true".equals(text) || "t".equals(text) || "1".equals(text) || "yes".equals(text);
    }

    private static String number(Object value) {
        if (value instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        return value.toString();
    }

    /** {@code yyyy-MM-dd HH:mm:ss.SSSSSS}: the wall-clock time Flowark stored, which is UTC. */
    static String timestampText(Object value) {
        if (value instanceof Timestamp timestamp) {
            return TIMESTAMP.format(timestamp.toLocalDateTime());
        }
        if (value instanceof LocalDateTime time) {
            return TIMESTAMP.format(time);
        }
        if (value instanceof OffsetDateTime time) {
            return TIMESTAMP.format(time.withOffsetSameInstant(ZoneOffset.UTC));
        }
        if (value instanceof Instant instant) {
            return TIMESTAMP.format(instant.atOffset(ZoneOffset.UTC));
        }
        String text = value.toString().trim().replace('T', ' ');
        return text.endsWith("Z") ? text.substring(0, text.length() - 1) : text;
    }

    // ---- shared helpers for the dialects ----------------------------------------------------------------------------

    static String singleQuoted(String text) {
        return "'" + text.replace("'", "''") + "'";
    }

    static boolean isLargeText(ColumnDef column) {
        return column.kind() == Kind.TEXT;
    }
}
