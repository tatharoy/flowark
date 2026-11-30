package com.flowark.api.export;

import com.flowark.api.export.TableDef.ColumnDef;
import com.flowark.api.export.TableDef.ColumnDef.Kind;
import com.flowark.api.export.TableDef.IndexDef;
import com.flowark.model.enums.ExportTarget;
import java.util.ArrayList;
import java.util.List;

/** MySQL 8 and its variants: MariaDB 10.6 or later, Amazon Aurora MySQL, Percona Server. */
final class MysqlDialect extends SqlDialect {

    /** InnoDB refuses an index key longer than this many bytes (utf8mb4 needs four per character). */
    private static final int MAX_KEY_BYTES = 3072;
    private static final int PREFIX_CHARS = 191;
    private static final int BYTES_PER_CHAR = 4;
    private static final int BYTES_PER_NUMBER = 8;

    @Override
    ExportTarget target() {
        return ExportTarget.MYSQL;
    }

    @Override
    String label() {
        return "MySQL";
    }

    @Override
    String quote(String identifier) {
        return '`' + identifier + '`';
    }

    @Override
    List<String> prologue() {
        return List.of("SET NAMES utf8mb4;");
    }

    @Override
    String begin() {
        return "START TRANSACTION;";
    }

    @Override
    String commit() {
        return "COMMIT;";
    }

    @Override
    boolean ddlInsideTransaction() {
        return false;
    }

    @Override
    boolean counterResetInsideTransaction() {
        return false;
    }

    @Override
    String type(ColumnDef column) {
        return switch (column.kind()) {
            case INTEGER -> "INT";
            case BIGINT -> "BIGINT";
            case DECIMAL -> "DECIMAL(" + column.size() + ", " + column.scale() + ")";
            case BOOLEAN -> "TINYINT(1)";
            case TIMESTAMP -> "DATETIME(6)";
            case VARCHAR -> "VARCHAR(" + column.size() + ")";
            case TEXT -> "LONGTEXT";
        };
    }

    @Override
    String identityClause() {
        return " AUTO_INCREMENT";
    }

    @Override
    String columnDefinition(ColumnDef column) {
        // MySQL wants NOT NULL before AUTO_INCREMENT
        if (column.identity()) {
            return quote(column.name()) + " " + type(column) + " NOT NULL AUTO_INCREMENT";
        }
        return super.columnDefinition(column);
    }

    @Override
    String tableSuffix() {
        // utf8mb4_unicode_ci exists on MySQL and on MariaDB (the MySQL 8 default collation does not exist on MariaDB)
        return " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci";
    }

    @Override
    String resetCounter(TableDef table, ColumnDef id, long next) {
        return "ALTER TABLE " + quote(table.name()) + " AUTO_INCREMENT = " + next + ";";
    }

    @Override
    String booleanLiteral(boolean value) {
        return value ? "1" : "0";
    }

    @Override
    String timestampLiteral(String text) {
        return "'" + text + "'";
    }

    @Override
    String stringLiteral(ColumnDef column, String text) {
        StringBuilder out = new StringBuilder(text.length() + 2).append('\'');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '\'' -> out.append("\\'");
                case '\u0000' -> out.append("\\0");
                default -> out.append(c);
            }
        }
        return out.append('\'').toString();
    }

    /** A long text column in an index is cut to a prefix when the whole key would be too long for InnoDB. */
    @Override
    String indexColumns(TableDef table, IndexDef index) {
        long bytes = 0;
        for (String name : index.columns()) {
            bytes += keyBytes(table.column(name));
        }
        List<String> parts = new ArrayList<>();
        for (String name : index.columns()) {
            ColumnDef column = table.column(name);
            boolean cut = bytes > MAX_KEY_BYTES && column.kind() == Kind.VARCHAR && column.size() > PREFIX_CHARS;
            parts.add(quote(name) + (cut ? "(" + PREFIX_CHARS + ")" : ""));
        }
        return String.join(", ", parts);
    }

    private static long keyBytes(ColumnDef column) {
        return column.kind() == Kind.VARCHAR ? (long) column.size() * BYTES_PER_CHAR : BYTES_PER_NUMBER;
    }
}
