package com.flowark.api.export;

import com.flowark.api.export.TableDef.ColumnDef;
import com.flowark.api.export.TableDef.ColumnDef.Kind;
import com.flowark.api.export.TableDef.DeleteRule;
import com.flowark.api.export.TableDef.ForeignKeyDef;
import com.flowark.api.export.TableDef.IndexDef;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Reads Flowark's tables from any source database through JDBC metadata, so the export never depends on a hand-kept
 * list of tables or columns and keeps working when a migration adds one.
 */
final class SchemaReader {

    /** The migration history is written by the export itself, in the form Flyway expects. */
    static final String FLYWAY_HISTORY = "flyway_schema_history";

    private static final int LARGE_TEXT = 4000;

    private SchemaReader() {
    }

    /** All user tables in the connection's schema, ordered so that a table comes after the tables it references. */
    static List<TableDef> read(Connection connection) throws SQLException {
        DatabaseMetaData meta = connection.getMetaData();
        String catalog = catalogOf(connection);
        String schema = schemaOf(connection);
        Map<String, TableDef> tables = new LinkedHashMap<>();
        for (String sourceName : tableNames(meta, catalog, schema)) {
            tables.put(lower(sourceName), table(meta, catalog, schema, sourceName));
        }
        return inDependencyOrder(tables);
    }

    /**
     * The database this connection is in. MySQL and MariaDB call it the catalog; without it a metadata call lists the
     * tables of every database on the server (even the server's own), so every call below is given it.
     */
    static String catalogOf(Connection connection) {
        try {
            return connection.getCatalog();
        } catch (SQLException | AbstractMethodError e) {
            return null;
        }
    }

    static String schemaOf(Connection connection) {
        try {
            return connection.getSchema();
        } catch (SQLException | AbstractMethodError e) {
            return null;
        }
    }

    private static List<String> tableNames(DatabaseMetaData meta, String catalog, String schema) throws SQLException {
        List<String> names = new ArrayList<>();
        try (ResultSet rs = meta.getTables(catalog, schema, "%", new String[] {"TABLE"})) {
            while (rs.next()) {
                String name = rs.getString("TABLE_NAME");
                String lower = lower(name);
                if (!FLYWAY_HISTORY.equals(lower) && !lower.startsWith("sqlite_")) {
                    names.add(name);
                }
            }
        }
        names.sort(Comparator.comparing(SchemaReader::lower));
        return names;
    }

    private static TableDef table(DatabaseMetaData meta, String catalog, String schema, String sourceName) throws SQLException {
        List<String> primaryKey = primaryKey(meta, catalog, schema, sourceName);
        List<ColumnDef> columns = columns(meta, catalog, schema, sourceName, primaryKey);
        List<ForeignKeyDef> foreignKeys = foreignKeys(meta, catalog, schema, sourceName);
        List<List<String>> uniques = new ArrayList<>();
        List<IndexDef> indexes = new ArrayList<>();
        indexes(meta, catalog, schema, sourceName, primaryKey, uniques, indexes);
        return new TableDef(lower(sourceName), sourceName, columns, primaryKey, uniques, foreignKeys, indexes);
    }

    private static List<ColumnDef> columns(DatabaseMetaData meta, String catalog, String schema, String table,
            List<String> primaryKey)
            throws SQLException {
        List<ColumnDef> columns = new ArrayList<>();
        try (ResultSet rs = meta.getColumns(catalog, schema, table, "%")) {
            while (rs.next()) {
                String sourceName = rs.getString("COLUMN_NAME");
                String name = lower(sourceName);
                Kind kind = kindOf(rs.getInt("DATA_TYPE"), rs.getInt("COLUMN_SIZE"), rs.getString("TYPE_NAME"));
                boolean generated = "YES".equalsIgnoreCase(rs.getString("IS_AUTOINCREMENT"));
                boolean numeric = kind == Kind.BIGINT || kind == Kind.INTEGER;
                boolean idKey = numeric && primaryKey.size() == 1 && primaryKey.get(0).equals(name) && "id".equals(name);
                columns.add(new ColumnDef(name, sourceName, kind, rs.getInt("COLUMN_SIZE"), rs.getInt("DECIMAL_DIGITS"),
                        rs.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls, numeric && (generated || idKey)));
            }
        }
        if (columns.isEmpty()) {
            throw new SQLException("Table " + table + " has no columns in the metadata");
        }
        return columns;
    }

    static Kind kindOf(int jdbcType, int size, String typeName) {
        String type = typeName == null ? "" : typeName.toLowerCase(Locale.ROOT);
        if ("bool".equals(type) || "boolean".equals(type)) {
            return Kind.BOOLEAN;
        }
        return switch (jdbcType) {
            case Types.BIGINT -> Kind.BIGINT;
            case Types.INTEGER, Types.SMALLINT, Types.TINYINT -> Kind.INTEGER;
            case Types.BOOLEAN, Types.BIT -> Kind.BOOLEAN;
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE, Types.DATE -> Kind.TIMESTAMP;
            case Types.DECIMAL, Types.NUMERIC -> Kind.DECIMAL;
            case Types.CLOB, Types.NCLOB, Types.LONGVARCHAR, Types.LONGNVARCHAR -> Kind.TEXT;
            case Types.VARCHAR, Types.NVARCHAR, Types.CHAR, Types.NCHAR -> size <= 0 || size > LARGE_TEXT ? Kind.TEXT
                    : Kind.VARCHAR;
            default -> throw new IllegalStateException("Cannot export a column of JDBC type " + jdbcType + " (" + typeName + ")");
        };
    }

    private static List<String> primaryKey(DatabaseMetaData meta, String catalog, String schema,
            String table) throws SQLException {
        Map<Integer, String> bySequence = new java.util.TreeMap<>();
        try (ResultSet rs = meta.getPrimaryKeys(catalog, schema, table)) {
            while (rs.next()) {
                bySequence.put(rs.getInt("KEY_SEQ"), lower(rs.getString("COLUMN_NAME")));
            }
        }
        return List.copyOf(bySequence.values());
    }

    private static List<ForeignKeyDef> foreignKeys(DatabaseMetaData meta, String catalog, String schema,
            String table) throws SQLException {
        List<ForeignKeyDef> keys = new ArrayList<>();
        List<String> columns = new ArrayList<>();
        List<String> referenced = new ArrayList<>();
        String referencedTable = null;
        DeleteRule rule = DeleteRule.NONE;
        int last = Integer.MAX_VALUE;
        try (ResultSet rs = meta.getImportedKeys(catalog, schema, table)) {
            while (rs.next()) {
                int sequence = rs.getInt("KEY_SEQ");
                if (sequence <= last && !columns.isEmpty()) {
                    keys.add(new ForeignKeyDef(List.copyOf(columns), referencedTable, List.copyOf(referenced), rule));
                    columns.clear();
                    referenced.clear();
                }
                last = sequence;
                referencedTable = lower(rs.getString("PKTABLE_NAME"));
                columns.add(lower(rs.getString("FKCOLUMN_NAME")));
                referenced.add(lower(rs.getString("PKCOLUMN_NAME")));
                rule = ruleOf(rs.getShort("DELETE_RULE"));
            }
        }
        if (!columns.isEmpty()) {
            keys.add(new ForeignKeyDef(List.copyOf(columns), referencedTable, List.copyOf(referenced), rule));
        }
        return keys;
    }

    private static DeleteRule ruleOf(short rule) {
        return switch (rule) {
            case DatabaseMetaData.importedKeyCascade -> DeleteRule.CASCADE;
            case DatabaseMetaData.importedKeySetNull -> DeleteRule.SET_NULL;
            default -> DeleteRule.NONE;
        };
    }

    /**
     * Unique constraints (other than the key) and the project's own {@code idx_} indexes. The statistics are asked for
     * approximately: exact ones make Oracle analyze the table, which needs privileges the export has no use for.
     */
    private static void indexes(DatabaseMetaData meta, String catalog, String schema, String table, List<String> primaryKey,
                                List<List<String>> uniques, List<IndexDef> indexes) throws SQLException {
        Map<String, Map<Integer, String>> columnsByIndex = new LinkedHashMap<>();
        Set<String> nonUnique = new HashSet<>();
        try (ResultSet rs = meta.getIndexInfo(catalog, schema, table, false, true)) {
            while (rs.next()) {
                String column = rs.getString("COLUMN_NAME");
                String name = rs.getString("INDEX_NAME");
                if (column == null || name == null || rs.getShort("TYPE") == DatabaseMetaData.tableIndexStatistic) {
                    continue;
                }
                columnsByIndex.computeIfAbsent(name, k -> new java.util.TreeMap<>()).put(rs.getInt("ORDINAL_POSITION"),
                        lower(column));
                if (rs.getBoolean("NON_UNIQUE")) {
                    nonUnique.add(name);
                }
            }
        }
        Set<List<String>> seen = new HashSet<>();
        for (Map.Entry<String, Map<Integer, String>> index : columnsByIndex.entrySet()) {
            List<String> columns = List.copyOf(index.getValue().values());
            if (nonUnique.contains(index.getKey())) {
                if (lower(index.getKey()).startsWith("idx_") && lower(index.getKey()).length() <= 30) {
                    indexes.add(new IndexDef(lower(index.getKey()), columns));
                }
            } else if (!columns.equals(primaryKey) && seen.add(columns)) {
                uniques.add(columns);
            }
        }
    }

    // ---- ordering ---------------------------------------------------------------------------------------------------

    /** Parents before the tables that reference them (Kahn's algorithm); a cycle keeps its tables in name order. */
    private static List<TableDef> inDependencyOrder(Map<String, TableDef> tables) {
        Map<String, Set<String>> waitingFor = new HashMap<>();
        for (TableDef table : tables.values()) {
            Set<String> parents = new HashSet<>();
            for (ForeignKeyDef key : table.foreignKeys()) {
                if (!key.referencedTable().equals(table.name()) && tables.containsKey(key.referencedTable())) {
                    parents.add(key.referencedTable());
                }
            }
            waitingFor.put(table.name(), parents);
        }
        List<TableDef> ordered = new ArrayList<>();
        Deque<String> ready = new ArrayDeque<>();
        List<String> names = new ArrayList<>(tables.keySet());
        while (ordered.size() < tables.size()) {
            for (String name : names) {
                if (waitingFor.get(name) != null && waitingFor.get(name).isEmpty() && !ready.contains(name)) {
                    ready.add(name);
                }
            }
            if (ready.isEmpty()) {
                names.stream().filter(n -> waitingFor.get(n) != null).findFirst().ifPresent(ready::add);
            }
            String next = ready.removeFirst();
            ordered.add(tables.get(next));
            waitingFor.remove(next);
            waitingFor.values().forEach(parents -> parents.remove(next));
            names.remove(next);
        }
        return ordered;
    }

    static String lower(String name) {
        return name.toLowerCase(Locale.ROOT);
    }
}
