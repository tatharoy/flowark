package com.flowark.api.migration;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.migration.Context;
import org.flywaydb.core.api.migration.JavaMigration;

/**
 * Carries the data of the old model (platform text, per-system tool, environments and the dashboard_links table) over
 * to platforms, system attributes, metadata and embedded dashboards. Written with plain JDBC so the same code
 * runs on H2 and SQLite. The two thin subclasses exist only because Flyway scans one package per database.
 */
public abstract class PlatformDataMigration implements JavaMigration {

    private static final String UNSPECIFIED = "Unspecified";
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() { };
    private static final Map<String, String> TYPES = Map.of(
            "database", "database", "message_broker", "messaging", "cache", "other");

    private final ObjectMapper mapper = new ObjectMapper();

    @Override
    public MigrationVersion getVersion() {
        return MigrationVersion.fromVersion("4");
    }

    @Override
    public String getDescription() {
        return "migrate to platforms";
    }

    @Override
    public Integer getChecksum() {
        return 4;
    }

    @Override
    public boolean canExecuteInTransaction() {
        return true;
    }

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        List<Long> products = longs(connection, "select id from products order by id", null);
        for (Long productId : products) {
            migrateProduct(connection, productId);
        }
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("delete from dashboard_links");
            statement.executeUpdate("delete from system_environments");
        }
    }

    private record Old(long id, String platform, String type, String team, Long toolId, String logIndex,
                       String identifierField, String repositoryUrl, String icon, String metadata, String boundary,
                       String externalInfo, String framework) {
    }

    private void migrateProduct(Connection connection, long productId) throws Exception {
        Map<Long, String> envNames = new LinkedHashMap<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "select id, name from environments where product_id = ? order by id")) {
            ps.setLong(1, productId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    envNames.put(rs.getLong(1), rs.getString(2));
                }
            }
        }
        List<Old> systems = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "select id, platform, type, team, tool_id, log_index, identifier_field, repository_url, icon, metadata, "
                        + "boundary, external_info, framework from systems where product_id = ? order by id")) {
            ps.setLong(1, productId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    systems.add(new Old(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                            nullableLong(rs, 5), rs.getString(6), rs.getString(7), rs.getString(8),
                            rs.getString(9), rs.getString(10), rs.getString(11), rs.getString(12), rs.getString(13)));
                }
            }
        }
        Map<String, Long> platformIds = new LinkedHashMap<>();
        Map<String, Set<String>> setsPerName = new LinkedHashMap<>();
        Map<Long, TreeSet<Long>> envsOf = new LinkedHashMap<>();
        for (Old s : systems) {
            TreeSet<Long> envs = new TreeSet<>(longs(connection,
                    "select environment_id from system_environments where system_id = ?", s.id()));
            envsOf.put(s.id(), envs);
            setsPerName.computeIfAbsent(baseName(s), k -> new java.util.LinkedHashSet<>()).add(envs.toString());
        }
        Set<String> usedNames = new HashSet<>();
        for (Old s : systems) {
            String base = baseName(s);
            TreeSet<Long> envs = envsOf.get(s.id());
            String key = base + "|" + envs;
            if (!platformIds.containsKey(key)) {
                String name = base;
                if (setsPerName.get(base).size() > 1) {
                    name = base + " (" + envs.stream().map(envNames::get).filter(java.util.Objects::nonNull)
                            .reduce((a, b) -> a + ", " + b).orElse("no environment") + ")";
                }
                String unique = name;
                int counter = 2;
                while (!usedNames.add(unique.toLowerCase(Locale.ROOT))) {
                    unique = name + " " + counter++;
                }
                platformIds.put(key, insertPlatform(connection, productId, unique, envs));
            }
            updateSystem(connection, s, platformIds.get(key), productId);
        }
    }

    private static String baseName(Old s) {
        return s.platform() == null || s.platform().isBlank() ? UNSPECIFIED : s.platform().trim();
    }

    private long insertPlatform(Connection connection, long productId, String name, Set<Long> envs) throws Exception {
        Timestamp now = Timestamp.valueOf(LocalDateTime.now(ZoneOffset.UTC));
        try (PreparedStatement ps = connection.prepareStatement(
                "insert into platforms (product_id, name, deployment_model, environments, created_at, updated_at) "
                        + "values (?, ?, 'other', ?, ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, productId);
            ps.setString(2, name);
            ps.setString(3, mapper.writeValueAsString(envs));
            ps.setTimestamp(4, now);
            ps.setTimestamp(5, now);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                return keys.getLong(1);
            }
        }
    }

    private void updateSystem(Connection connection, Old s, long platformId, long productId) throws Exception {
        Map<String, Object> metadata = new LinkedHashMap<>();
        if (s.metadata() != null && !s.metadata().isBlank()) {
            metadata.putAll(mapper.readValue(s.metadata(), MAP));
        }
        put(metadata, "owner", s.team());
        put(metadata, "framework", s.framework());
        put(metadata, "repository", s.repositoryUrl());
        put(metadata, "icon", s.icon());
        put(metadata, "identifierField", s.identifierField());
        put(metadata, "logIndex", s.logIndex());
        if ("external".equals(s.boundary())) {
            metadata.put("boundary", "external");
            if (s.externalInfo() != null && !s.externalInfo().isBlank()) {
                metadata.put("externalInfo", mapper.readValue(s.externalInfo(), MAP));
            }
        }
        metadata.put("kind", s.type());
        String type = TYPES.getOrDefault(s.type(), "application");
        List<Map<String, Object>> attributes = new ArrayList<>();
        if (s.toolId() != null) {
            attributes.add(Map.of("toolId", s.toolId()));
        }
        try (PreparedStatement ps = connection.prepareStatement(
                "update systems set platform_id = ?, type = ?, metadata = ?, attributes = ?, dashboards = ? "
                        + "where id = ?")) {
            ps.setLong(1, platformId);
            ps.setString(2, type);
            ps.setString(3, mapper.writeValueAsString(metadata));
            ps.setString(4, attributes.isEmpty() ? null : mapper.writeValueAsString(attributes));
            List<Map<String, Object>> dashboards = dashboards(connection, s.id());
            ps.setString(5, dashboards.isEmpty() ? null : mapper.writeValueAsString(dashboards));
            ps.setLong(6, s.id());
            ps.executeUpdate();
        }
    }

    private List<Map<String, Object>> dashboards(Connection connection, long systemId) throws SQLException {
        List<Map<String, Object>> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "select d.name, d.url, d.description, d.tool_id, d.environment_id, w.name from dashboard_links d "
                        + "left join workflows w on w.id = d.workflow_id where d.system_id = ? "
                        + "order by d.sort_order, d.name")) {
            ps.setLong(1, systemId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> dashboard = new LinkedHashMap<>();
                    dashboard.put("name", rs.getString(1));
                    dashboard.put("url", rs.getString(2));
                    put(dashboard, "description", rs.getString(3));
                    put(dashboard, "toolId", nullableLong(rs, 4));
                    put(dashboard, "environmentId", nullableLong(rs, 5));
                    put(dashboard, "workflow", rs.getString(6));
                    out.add(dashboard);
                }
            }
        }
        return out;
    }

    /** SQLite hands back Integer for small numbers, so read through getLong rather than casting getObject. */
    private static Long nullableLong(ResultSet rs, int column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static void put(Map<String, Object> map, String key, Object value) {
        if (value != null && !(value instanceof String text && text.isBlank())) {
            map.put(key, value);
        }
    }

    private static List<Long> longs(Connection connection, String sql, Long parameter) throws SQLException {
        List<Long> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            if (parameter != null) {
                ps.setLong(1, parameter);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getLong(1));
                }
            }
        }
        return out;
    }
}
