package com.flowark.api.export;

import java.util.List;
import java.util.Optional;

/**
 * One table of the source database as read from its JDBC metadata: the columns, the key and the constraints that the
 * export recreates for the target. Names are lower case, whatever the source stores.
 */
record TableDef(String name, String sourceName, List<ColumnDef> columns, List<String> primaryKey,
                List<List<String>> uniques, List<ForeignKeyDef> foreignKeys, List<IndexDef> indexes) {

    /** A column. {@code identity} is true for the generated numeric id of the table. */
    record ColumnDef(String name, String sourceName, Kind kind, int size, int scale, boolean nullable, boolean identity) {

        /** The kinds of value Flowark's tables hold; every dialect maps each to its own type. */
        enum Kind { INTEGER, BIGINT, DECIMAL, BOOLEAN, TIMESTAMP, VARCHAR, TEXT }

        boolean isText() {
            return kind == Kind.TEXT;
        }
    }

    /** What the source does with the rows that reference a deleted row. */
    enum DeleteRule { NONE, CASCADE, SET_NULL }

    record ForeignKeyDef(List<String> columns, String referencedTable, List<String> referencedColumns, DeleteRule onDelete) {
    }

    record IndexDef(String name, List<String> columns) {
    }

    /** The column that gets its values from a counter, when the table has one. */
    Optional<ColumnDef> identityColumn() {
        return columns.stream().filter(ColumnDef::identity).findFirst();
    }

    ColumnDef column(String columnName) {
        return columns.stream().filter(c -> c.name().equals(columnName)).findFirst()
                .orElseThrow(() -> new IllegalStateException("No column " + columnName + " in " + name));
    }
}
