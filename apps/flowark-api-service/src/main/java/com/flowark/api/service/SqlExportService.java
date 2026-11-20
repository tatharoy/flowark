package com.flowark.api.service;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Exports the whole database as one vendor-neutral ANSI SQL script (portable {@code CREATE TABLE} plus
 * {@code INSERT} statements with explicit ids), so a configuration tried on the in-memory database can be
 * loaded into a persisted relational database (PostgreSQL, MySQL, SQL Server...). Reads data with plain JDBC;
 * never writes to the database.
 */
@Service
public class SqlExportService {

    /** Parent tables before the tables that reference them, so the generated inserts never violate a foreign key. */
    static final List<String> TABLE_ORDER = List.of(
            "organizations", "products", "environments", "tools", "platforms",
            "tool_environments", "product_environments", "product_tools", "product_platforms",
            "product_settings", "systems", "system_environments", "workflows",
            "workflow_systems", "workflow_tags", "connections", "dashboard_links");

    private static final Map<String, String> ORDER_BY = Map.ofEntries(
            Map.entry("system_environments", "system_id, environment_id"),
            Map.entry("workflow_tags", "workflow_id, tag"));

    private static final Map<String, String> DDL = ddl();

    private final JdbcTemplate jdbc;

    public SqlExportService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Builds the script for the requested sections, in table dependency order, wrapped in one transaction. */
    public String export(Set<ExportSection> sections) {
        StringBuilder sql = new StringBuilder();
        sql.append("-- Flowark SQL export (ANSI SQL, portable to any relational database) -- ")
                .append(Instant.now()).append('\n');
        sql.append("BEGIN;\n\n");
        if (sections.contains(ExportSection.DDL)) {
            for (String table : TABLE_ORDER) {
                sql.append(DDL.get(table)).append("\n\n");
            }
        }
        if (sections.contains(ExportSection.DML)) {
            for (String table : TABLE_ORDER) {
                appendInserts(sql, table);
            }
        }
        sql.append("COMMIT;\n");
        return sql.toString();
    }

    private void appendInserts(StringBuilder sql, String table) {
        String orderBy = ORDER_BY.getOrDefault(table, "id");
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM " + table + " ORDER BY " + orderBy);
        if (rows.isEmpty()) {
            return;
        }
        sql.append("-- ").append(table).append(" (").append(rows.size()).append(" rows)\n");
        List<String> columns = List.copyOf(rows.get(0).keySet());
        for (Map<String, Object> row : rows) {
            sql.append("INSERT INTO ").append(table).append(" (").append(String.join(", ", columns))
                    .append(") VALUES (");
            for (int i = 0; i < columns.size(); i++) {
                if (i > 0) {
                    sql.append(", ");
                }
                sql.append(literal(row.get(columns.get(i))));
            }
            sql.append(");\n");
        }
        sql.append('\n');
    }

    /** Renders one value as an ANSI SQL literal: quoted and escaped text, TRUE/FALSE, an ISO timestamp, or NULL. */
    static String literal(Object value) {
        if (value == null) {
            return "NULL";
        }
        if (value instanceof Boolean bool) {
            return bool ? "TRUE" : "FALSE";
        }
        if (value instanceof Number) {
            return value.toString();
        }
        if (value instanceof Timestamp timestamp) {
            return "'" + timestamp.toLocalDateTime() + "'";
        }
        if (value instanceof LocalDateTime || value instanceof LocalDate || value instanceof Instant) {
            return "'" + value + "'";
        }
        return "'" + value.toString().replace("'", "''") + "'";
    }

    // ---- the golden, vendor-neutral schema (ANSI types only; no vendor-specific identity/auto-increment) --------

    private static Map<String, String> ddl() {
        Map<String, String> ddl = new LinkedHashMap<>();
        ddl.put("organizations", """
                CREATE TABLE organizations (
                    id BIGINT NOT NULL PRIMARY KEY,
                    name VARCHAR(255) NOT NULL UNIQUE,
                    description VARCHAR(2000),
                    metadata TEXT,
                    created_at TIMESTAMP NOT NULL,
                    updated_at TIMESTAMP NOT NULL
                );""");
        ddl.put("products", """
                CREATE TABLE products (
                    id BIGINT NOT NULL PRIMARY KEY,
                    organization_id BIGINT NOT NULL REFERENCES organizations (id),
                    name VARCHAR(255) NOT NULL UNIQUE,
                    description VARCHAR(2000),
                    default_environment_id BIGINT,
                    default_tool_id BIGINT,
                    investigation_mode_default VARCHAR(20) NOT NULL,
                    setup_completed BOOLEAN NOT NULL,
                    setup_state TEXT,
                    attributes TEXT,
                    dashboards TEXT,
                    metadata TEXT,
                    created_at TIMESTAMP NOT NULL,
                    updated_at TIMESTAMP NOT NULL
                );""");
        ddl.put("environments", """
                CREATE TABLE environments (
                    id BIGINT NOT NULL PRIMARY KEY,
                    organization_id BIGINT NOT NULL REFERENCES organizations (id),
                    name VARCHAR(100) NOT NULL,
                    label VARCHAR(255),
                    multi_region BOOLEAN NOT NULL,
                    attributes TEXT,
                    metadata TEXT,
                    created_at TIMESTAMP NOT NULL,
                    updated_at TIMESTAMP NOT NULL,
                    UNIQUE (organization_id, name)
                );""");
        ddl.put("tools", """
                CREATE TABLE tools (
                    id BIGINT NOT NULL PRIMARY KEY,
                    organization_id BIGINT NOT NULL REFERENCES organizations (id),
                    name VARCHAR(100) NOT NULL,
                    category VARCHAR(50) NOT NULL,
                    vendor VARCHAR(50) NOT NULL,
                    icon VARCHAR(100),
                    search_url_template VARCHAR(2000),
                    variables TEXT,
                    attributes TEXT,
                    metadata TEXT,
                    base_url VARCHAR(1000),
                    links VARCHAR(1000),
                    created_at TIMESTAMP NOT NULL,
                    updated_at TIMESTAMP NOT NULL,
                    UNIQUE (organization_id, name)
                );""");
        ddl.put("platforms", """
                CREATE TABLE platforms (
                    id BIGINT NOT NULL PRIMARY KEY,
                    organization_id BIGINT NOT NULL REFERENCES organizations (id),
                    owner_product_id BIGINT REFERENCES products (id),
                    name VARCHAR(255) NOT NULL,
                    description VARCHAR(2000),
                    deployment_model VARCHAR(20) NOT NULL,
                    provider VARCHAR(20),
                    type VARCHAR(30),
                    locations TEXT,
                    environments TEXT,
                    attributes TEXT,
                    dashboards TEXT,
                    metadata TEXT,
                    created_at TIMESTAMP NOT NULL,
                    updated_at TIMESTAMP NOT NULL,
                    UNIQUE (organization_id, name)
                );""");
        ddl.put("tool_environments", """
                CREATE TABLE tool_environments (
                    id BIGINT NOT NULL PRIMARY KEY,
                    tool_id BIGINT NOT NULL REFERENCES tools (id),
                    environment_id BIGINT NOT NULL REFERENCES environments (id),
                    base_url VARCHAR(1000) NOT NULL,
                    UNIQUE (tool_id, environment_id)
                );""");
        ddl.put("product_environments", """
                CREATE TABLE product_environments (
                    id BIGINT NOT NULL PRIMARY KEY,
                    product_id BIGINT NOT NULL REFERENCES products (id),
                    environment_id BIGINT NOT NULL REFERENCES environments (id),
                    attributes TEXT,
                    created_at TIMESTAMP NOT NULL,
                    updated_at TIMESTAMP NOT NULL,
                    UNIQUE (product_id, environment_id)
                );""");
        ddl.put("product_tools", """
                CREATE TABLE product_tools (
                    id BIGINT NOT NULL PRIMARY KEY,
                    product_id BIGINT NOT NULL REFERENCES products (id),
                    tool_id BIGINT NOT NULL REFERENCES tools (id),
                    attributes TEXT,
                    created_at TIMESTAMP NOT NULL,
                    updated_at TIMESTAMP NOT NULL,
                    UNIQUE (product_id, tool_id)
                );""");
        ddl.put("product_platforms", """
                CREATE TABLE product_platforms (
                    id BIGINT NOT NULL PRIMARY KEY,
                    product_id BIGINT NOT NULL REFERENCES products (id),
                    platform_id BIGINT NOT NULL REFERENCES platforms (id),
                    attributes TEXT,
                    created_at TIMESTAMP NOT NULL,
                    updated_at TIMESTAMP NOT NULL,
                    UNIQUE (product_id, platform_id)
                );""");
        ddl.put("product_settings", """
                CREATE TABLE product_settings (
                    id BIGINT NOT NULL PRIMARY KEY,
                    product_id BIGINT NOT NULL UNIQUE REFERENCES products (id),
                    teams TEXT,
                    team_emails TEXT,
                    theme VARCHAR(20) NOT NULL,
                    pii_masking_enabled BOOLEAN NOT NULL,
                    pii_patterns TEXT,
                    connector_config TEXT,
                    ai_provider VARCHAR(50) NOT NULL,
                    ai_model VARCHAR(100),
                    ai_api_key_encrypted VARCHAR(2000),
                    data_retention_days INTEGER NOT NULL,
                    canvas_edge_style VARCHAR(20) NOT NULL,
                    canvas_arrow_size VARCHAR(10) NOT NULL,
                    canvas_layout VARCHAR(20) NOT NULL,
                    created_at TIMESTAMP NOT NULL,
                    updated_at TIMESTAMP NOT NULL
                );""");
        ddl.put("systems", """
                CREATE TABLE systems (
                    id BIGINT NOT NULL PRIMARY KEY,
                    product_id BIGINT NOT NULL REFERENCES products (id),
                    name VARCHAR(255) NOT NULL,
                    description VARCHAR(2000),
                    type VARCHAR(50) NOT NULL,
                    framework VARCHAR(100),
                    platform VARCHAR(100),
                    team VARCHAR(255),
                    tool_id BIGINT REFERENCES tools (id),
                    log_index VARCHAR(255),
                    identifier_field VARCHAR(255),
                    repository_url VARCHAR(1000),
                    icon VARCHAR(100),
                    metadata TEXT,
                    boundary VARCHAR(20) NOT NULL,
                    external_info TEXT,
                    platform_id BIGINT REFERENCES platforms (id),
                    attributes TEXT,
                    dashboards TEXT,
                    environments TEXT,
                    excluded_tool_ids TEXT,
                    created_at TIMESTAMP NOT NULL,
                    updated_at TIMESTAMP NOT NULL,
                    UNIQUE (product_id, name)
                );""");
        ddl.put("system_environments", """
                CREATE TABLE system_environments (
                    system_id BIGINT NOT NULL REFERENCES systems (id),
                    environment_id BIGINT NOT NULL REFERENCES environments (id),
                    PRIMARY KEY (system_id, environment_id)
                );""");
        ddl.put("workflows", """
                CREATE TABLE workflows (
                    id BIGINT NOT NULL PRIMARY KEY,
                    product_id BIGINT NOT NULL REFERENCES products (id),
                    name VARCHAR(255) NOT NULL,
                    description VARCHAR(2000),
                    entry_system_id BIGINT NOT NULL REFERENCES systems (id),
                    entry_type VARCHAR(30) NOT NULL,
                    entry_method VARCHAR(10),
                    entry_endpoint VARCHAR(1000) NOT NULL,
                    topology TEXT,
                    attributes TEXT,
                    dashboards TEXT,
                    metadata TEXT,
                    is_favorite BOOLEAN NOT NULL,
                    is_active BOOLEAN NOT NULL,
                    created_at TIMESTAMP NOT NULL,
                    updated_at TIMESTAMP NOT NULL,
                    UNIQUE (product_id, name)
                );""");
        ddl.put("workflow_systems", """
                CREATE TABLE workflow_systems (
                    id BIGINT NOT NULL PRIMARY KEY,
                    workflow_id BIGINT NOT NULL REFERENCES workflows (id),
                    system_id BIGINT NOT NULL REFERENCES systems (id),
                    sort_order INTEGER NOT NULL,
                    UNIQUE (workflow_id, system_id)
                );""");
        ddl.put("workflow_tags", """
                CREATE TABLE workflow_tags (
                    workflow_id BIGINT NOT NULL REFERENCES workflows (id),
                    tag VARCHAR(50) NOT NULL,
                    PRIMARY KEY (workflow_id, tag)
                );""");
        ddl.put("connections", """
                CREATE TABLE connections (
                    id BIGINT NOT NULL PRIMARY KEY,
                    workflow_id BIGINT NOT NULL REFERENCES workflows (id),
                    from_system_id BIGINT NOT NULL REFERENCES systems (id),
                    to_system_id BIGINT NOT NULL REFERENCES systems (id),
                    protocol VARCHAR(50) NOT NULL,
                    mode VARCHAR(20) NOT NULL,
                    label VARCHAR(255),
                    request TEXT,
                    response TEXT,
                    correlation_mapping TEXT,
                    log_hints TEXT,
                    environments TEXT,
                    created_at TIMESTAMP NOT NULL,
                    UNIQUE (workflow_id, from_system_id, to_system_id, protocol, label)
                );""");
        ddl.put("dashboard_links", """
                CREATE TABLE dashboard_links (
                    id BIGINT NOT NULL PRIMARY KEY,
                    product_id BIGINT NOT NULL REFERENCES products (id),
                    system_id BIGINT NOT NULL REFERENCES systems (id),
                    environment_id BIGINT NOT NULL REFERENCES environments (id),
                    workflow_id BIGINT REFERENCES workflows (id),
                    tool_id BIGINT REFERENCES tools (id),
                    name VARCHAR(255) NOT NULL,
                    url VARCHAR(2000) NOT NULL,
                    description VARCHAR(2000),
                    sort_order INTEGER NOT NULL,
                    created_at TIMESTAMP NOT NULL,
                    updated_at TIMESTAMP NOT NULL
                );""");
        return Map.copyOf(ddl);
    }
}
