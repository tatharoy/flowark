package com.flowark.api.migration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.migration.Context;
import org.flywaydb.core.api.migration.JavaMigration;

/**
 * Moves environments and tools from products to one organization ("Default organization") that every existing
 * product joins. Environments with the same name (case-insensitive) become one; tools with the same name become one
 * when vendor, category, addresses, template, variables and link kinds are equal, otherwise the later one is renamed
 * "Name (Product)". What a merged copy had as attributes becomes that product's own override. Every stored reference
 * (id lists and toolId/environmentId inside attribute and dashboard JSON) is rewritten to the kept ids. Plain JDBC so
 * the same code runs on H2 and SQLite.
 */
public abstract class OrganizationDataMigration implements JavaMigration {

    public static final String DEFAULT_ORGANIZATION = "Default organization";

    private final ObjectMapper mapper = new ObjectMapper();

    @Override
    public MigrationVersion getVersion() {
        return MigrationVersion.fromVersion("9");
    }

    @Override
    public String getDescription() {
        return "move environments and tools to organizations";
    }

    @Override
    public Integer getChecksum() {
        return 9;
    }

    @Override
    public boolean canExecuteInTransaction() {
        return true;
    }

    private record Env(long id, long productId, String name, boolean multiRegion, String attributes) {
    }

    private record ToolRow(long id, long productId, String name, String category, String vendor, String baseUrl,
                           String template, String variables, String links, String attributes) {
    }

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        Map<Long, String> productNames = new LinkedHashMap<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("select id, name from products order by id")) {
            while (rs.next()) {
                productNames.put(rs.getLong(1), rs.getString(2));
            }
        }
        legacyCleanup(connection);
        if (productNames.isEmpty()) {
            return;
        }
        long organization = createOrganization(connection);
        try (PreparedStatement ps = connection.prepareStatement("update products set organization_id = ?")) {
            ps.setLong(1, organization);
            ps.executeUpdate();
        }
        Map<Long, Long> envMap = new HashMap<>();
        Map<Long, String> envOverrides = mergeEnvironments(connection, organization, envMap);
        Map<Long, Long> toolMap = new HashMap<>();
        Map<Long, String> toolOverrides = mergeTools(connection, organization, productNames, envMap, toolMap);
        remapReferences(connection, envMap, toolMap);
        links(connection, envMap, envOverrides, toolMap, toolOverrides);
        deleteMerged(connection, envMap, toolMap);
    }

    /** Rows of the pre-V4 model that still point at environments and tools; nothing reads them any more. */
    private static void legacyCleanup(Connection connection) throws SQLException {
        try (Statement st = connection.createStatement()) {
            st.executeUpdate("update systems set tool_id = null");
            st.executeUpdate("delete from system_environments");
            st.executeUpdate("delete from dashboard_links");
        }
    }

    private static long createOrganization(Connection connection) throws SQLException {
        Timestamp now = Timestamp.valueOf(LocalDateTime.now(ZoneOffset.UTC));
        try (PreparedStatement ps = connection.prepareStatement(
                "insert into organizations (name, created_at, updated_at) values (?, ?, ?)")) {
            ps.setString(1, DEFAULT_ORGANIZATION);
            ps.setTimestamp(2, now);
            ps.setTimestamp(3, now);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = connection.prepareStatement("select id from organizations where name = ?")) {
            ps.setString(1, DEFAULT_ORGANIZATION);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    // ---- environments -------------------------------------------------------------------------------------------

    /** Fills old id to kept id (identity for kept rows); returns the attributes of merged copies by old id. */
    private Map<Long, String> mergeEnvironments(Connection connection, long organization, Map<Long, Long> envMap)
            throws SQLException {
        List<Env> rows = new ArrayList<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery(
                     "select id, product_id, name, multi_region, attributes from environments order by id")) {
            while (rs.next()) {
                rows.add(new Env(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getBoolean(4), rs.getString(5)));
            }
        }
        Map<String, Env> kept = new LinkedHashMap<>();
        Map<Long, String> overrides = new HashMap<>();
        Set<Long> multi = new HashSet<>();
        for (Env env : rows) {
            Env first = kept.putIfAbsent(env.name().toLowerCase(Locale.ROOT), env);
            if (first == null) {
                envMap.put(env.id(), env.id());
                continue;
            }
            envMap.put(env.id(), first.id());
            if (env.attributes() != null) {
                overrides.put(env.id(), env.attributes());
            }
            if (env.multiRegion()) {
                multi.add(first.id());
            }
        }
        try (PreparedStatement ps = connection.prepareStatement("update environments set organization_id = ?")) {
            ps.setLong(1, organization);
            ps.executeUpdate();
        }
        for (Long id : multi) {
            try (PreparedStatement ps = connection.prepareStatement(
                    "update environments set multi_region = ? where id = ?")) {
                ps.setBoolean(1, true);
                ps.setLong(2, id);
                ps.executeUpdate();
            }
        }
        return overrides;
    }

    // ---- tools --------------------------------------------------------------------------------------------------

    private Map<Long, String> mergeTools(Connection connection, long organization, Map<Long, String> productNames,
                                         Map<Long, Long> envMap, Map<Long, Long> toolMap) throws SQLException {
        List<ToolRow> rows = new ArrayList<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("select id, product_id, name, category, vendor, base_url, "
                     + "search_url_template, variables, links, attributes from tools order by id")) {
            while (rs.next()) {
                rows.add(new ToolRow(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10)));
            }
        }
        Map<Long, Map<Long, String>> urls = urls(connection, envMap);
        Map<String, List<ToolRow>> keptByName = new LinkedHashMap<>();
        Set<String> names = new HashSet<>();
        rows.forEach(t -> names.add(t.name().toLowerCase(Locale.ROOT)));
        Map<Long, String> overrides = new HashMap<>();
        for (ToolRow tool : rows) {
            List<ToolRow> same = keptByName.computeIfAbsent(tool.name().toLowerCase(Locale.ROOT), k -> new ArrayList<>());
            ToolRow equal = same.stream().filter(k -> sameTool(k, tool, urls)).findFirst().orElse(null);
            if (equal != null) {
                toolMap.put(tool.id(), equal.id());
                if (tool.attributes() != null) {
                    overrides.put(tool.id(), tool.attributes());
                }
                continue;
            }
            toolMap.put(tool.id(), tool.id());
            if (!same.isEmpty()) {
                rename(connection, tool, productNames.get(tool.productId()), names);
            }
            same.add(tool);
        }
        try (PreparedStatement ps = connection.prepareStatement("update tools set organization_id = ?")) {
            ps.setLong(1, organization);
            ps.executeUpdate();
        }
        return overrides;
    }

    /** Addresses per tool, keyed by the kept environment id. */
    private static Map<Long, Map<Long, String>> urls(Connection connection, Map<Long, Long> envMap) throws SQLException {
        Map<Long, Map<Long, String>> out = new HashMap<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("select tool_id, environment_id, base_url from tool_environments")) {
            while (rs.next()) {
                long env = rs.getLong(2);
                out.computeIfAbsent(rs.getLong(1), k -> new TreeMap<>()).put(envMap.getOrDefault(env, env),
                        rs.getString(3));
            }
        }
        return out;
    }

    private static boolean sameTool(ToolRow a, ToolRow b, Map<Long, Map<Long, String>> urls) {
        return Objects.equals(a.category(), b.category()) && Objects.equals(a.vendor(), b.vendor())
                && Objects.equals(a.baseUrl(), b.baseUrl()) && Objects.equals(a.template(), b.template())
                && Objects.equals(a.variables(), b.variables()) && Objects.equals(a.links(), b.links())
                && Objects.equals(urls.getOrDefault(a.id(), Map.of()), urls.getOrDefault(b.id(), Map.of()));
    }

    private static void rename(Connection connection, ToolRow tool, String productName, Set<String> names)
            throws SQLException {
        String base = tool.name() + " (" + productName + ")";
        String name = base;
        for (int n = 2; names.contains(name.toLowerCase(Locale.ROOT)); n++) {
            name = base + " " + n;
        }
        names.add(name.toLowerCase(Locale.ROOT));
        try (PreparedStatement ps = connection.prepareStatement("update tools set name = ? where id = ?")) {
            ps.setString(1, name);
            ps.setLong(2, tool.id());
            ps.executeUpdate();
        }
    }

    // ---- references ---------------------------------------------------------------------------------------------

    private void remapReferences(Connection connection, Map<Long, Long> envMap, Map<Long, Long> toolMap)
            throws Exception {
        try (PreparedStatement ps = connection.prepareStatement(
                "update tool_environments set environment_id = ? where environment_id = ?")) {
            for (Map.Entry<Long, Long> e : envMap.entrySet()) {
                if (!e.getKey().equals(e.getValue())) {
                    ps.setLong(1, e.getValue());
                    ps.setLong(2, e.getKey());
                    ps.executeUpdate();
                }
            }
        }
        products(connection, envMap, toolMap);
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("select id, attributes from environments")) {
            while (rs.next()) {
                update(connection, "update environments set attributes = ? where id = ?", rs.getLong(1),
                        json(rs.getString(2), envMap, toolMap));
            }
        }
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("select id, attributes from tools")) {
            while (rs.next()) {
                update(connection, "update tools set attributes = ? where id = ?", rs.getLong(1),
                        json(rs.getString(2), envMap, toolMap));
            }
        }
        platforms(connection, envMap, toolMap);
        systems(connection, envMap, toolMap);
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("select id, attributes, dashboards from workflows")) {
            while (rs.next()) {
                try (PreparedStatement ps = connection.prepareStatement(
                        "update workflows set attributes = ?, dashboards = ? where id = ?")) {
                    ps.setString(1, json(rs.getString(2), envMap, toolMap));
                    ps.setString(2, json(rs.getString(3), envMap, toolMap));
                    ps.setLong(3, rs.getLong(1));
                    ps.executeUpdate();
                }
            }
        }
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("select id, environments from connections")) {
            while (rs.next()) {
                update(connection, "update connections set environments = ? where id = ?", rs.getLong(1),
                        ids(rs.getString(2), envMap));
            }
        }
    }

    private void products(Connection connection, Map<Long, Long> envMap, Map<Long, Long> toolMap) throws Exception {
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery(
                     "select id, attributes, dashboards, default_environment_id, default_tool_id from products")) {
            while (rs.next()) {
                long envId = rs.getLong(4);
                Long env = rs.wasNull() ? null : envMap.getOrDefault(envId, envId);
                long toolId = rs.getLong(5);
                Long tool = rs.wasNull() ? null : toolMap.getOrDefault(toolId, toolId);
                try (PreparedStatement ps = connection.prepareStatement("update products set attributes = ?, "
                        + "dashboards = ?, default_environment_id = ?, default_tool_id = ? where id = ?")) {
                    ps.setString(1, json(rs.getString(2), envMap, toolMap));
                    ps.setString(2, json(rs.getString(3), envMap, toolMap));
                    setLong(ps, 3, env);
                    setLong(ps, 4, tool);
                    ps.setLong(5, rs.getLong(1));
                    ps.executeUpdate();
                }
            }
        }
    }

    private void platforms(Connection connection, Map<Long, Long> envMap, Map<Long, Long> toolMap) throws Exception {
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("select id, environments, attributes, dashboards from platforms")) {
            while (rs.next()) {
                try (PreparedStatement ps = connection.prepareStatement(
                        "update platforms set environments = ?, attributes = ?, dashboards = ? where id = ?")) {
                    ps.setString(1, ids(rs.getString(2), envMap));
                    ps.setString(2, json(rs.getString(3), envMap, toolMap));
                    ps.setString(3, json(rs.getString(4), envMap, toolMap));
                    ps.setLong(4, rs.getLong(1));
                    ps.executeUpdate();
                }
            }
        }
    }

    private void systems(Connection connection, Map<Long, Long> envMap, Map<Long, Long> toolMap) throws Exception {
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery(
                     "select id, environments, excluded_tool_ids, attributes, dashboards from systems")) {
            while (rs.next()) {
                try (PreparedStatement ps = connection.prepareStatement("update systems set environments = ?, "
                        + "excluded_tool_ids = ?, attributes = ?, dashboards = ? where id = ?")) {
                    ps.setString(1, ids(rs.getString(2), envMap));
                    ps.setString(2, ids(rs.getString(3), toolMap));
                    ps.setString(3, json(rs.getString(4), envMap, toolMap));
                    ps.setString(4, json(rs.getString(5), envMap, toolMap));
                    ps.setLong(5, rs.getLong(1));
                    ps.executeUpdate();
                }
            }
        }
    }

    /** One link per (product, kept item); a merged copy's attributes become the product's override. */
    private void links(Connection connection, Map<Long, Long> envMap, Map<Long, String> envOverrides,
                       Map<Long, Long> toolMap, Map<Long, String> toolOverrides) throws Exception {
        Timestamp now = Timestamp.valueOf(LocalDateTime.now(ZoneOffset.UTC));
        Map<Long, Long> envProduct = owners(connection, "select id, product_id from environments");
        Set<String> done = new HashSet<>();
        for (Map.Entry<Long, Long> e : new TreeMap<>(envMap).entrySet()) {
            long product = envProduct.get(e.getKey());
            if (done.add(product + ":" + e.getValue())) {
                try (PreparedStatement ps = connection.prepareStatement("insert into product_environments "
                        + "(product_id, environment_id, attributes, created_at, updated_at) values (?, ?, ?, ?, ?)")) {
                    ps.setLong(1, product);
                    ps.setLong(2, e.getValue());
                    ps.setString(3, json(envOverrides.get(e.getKey()), envMap, toolMap));
                    ps.setTimestamp(4, now);
                    ps.setTimestamp(5, now);
                    ps.executeUpdate();
                }
            }
        }
        Map<Long, Long> toolProduct = owners(connection, "select id, product_id from tools");
        done.clear();
        for (Map.Entry<Long, Long> e : new TreeMap<>(toolMap).entrySet()) {
            long product = toolProduct.get(e.getKey());
            if (done.add(product + ":" + e.getValue())) {
                try (PreparedStatement ps = connection.prepareStatement("insert into product_tools "
                        + "(product_id, tool_id, attributes, created_at, updated_at) values (?, ?, ?, ?, ?)")) {
                    ps.setLong(1, product);
                    ps.setLong(2, e.getValue());
                    ps.setString(3, json(toolOverrides.get(e.getKey()), envMap, toolMap));
                    ps.setTimestamp(4, now);
                    ps.setTimestamp(5, now);
                    ps.executeUpdate();
                }
            }
        }
    }

    private static Map<Long, Long> owners(Connection connection, String sql) throws SQLException {
        Map<Long, Long> out = new HashMap<>();
        try (PreparedStatement ps = connection.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.put(rs.getLong(1), rs.getLong(2));
            }
        }
        return out;
    }

    private static void deleteMerged(Connection connection, Map<Long, Long> envMap, Map<Long, Long> toolMap)
            throws SQLException {
        for (Map.Entry<Long, Long> e : toolMap.entrySet()) {
            if (!e.getKey().equals(e.getValue())) {
                try (PreparedStatement ps = connection.prepareStatement(
                        "delete from tool_environments where tool_id = ?")) {
                    ps.setLong(1, e.getKey());
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = connection.prepareStatement("delete from tools where id = ?")) {
                    ps.setLong(1, e.getKey());
                    ps.executeUpdate();
                }
            }
        }
        for (Map.Entry<Long, Long> e : envMap.entrySet()) {
            if (!e.getKey().equals(e.getValue())) {
                try (PreparedStatement ps = connection.prepareStatement("delete from environments where id = ?")) {
                    ps.setLong(1, e.getKey());
                    ps.executeUpdate();
                }
            }
        }
    }

    // ---- JSON helpers -------------------------------------------------------------------------------------------

    private static void update(Connection connection, String sql, long id, String value) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, value);
            ps.setLong(2, id);
            ps.executeUpdate();
        }
    }

    private static void setLong(PreparedStatement ps, int index, Long value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.BIGINT);
        } else {
            ps.setLong(index, value);
        }
    }

    /** Rewrites toolId and environmentId anywhere inside stored attribute or dashboard JSON. */
    String json(String stored, Map<Long, Long> envMap, Map<Long, Long> toolMap) throws Exception {
        if (stored == null || stored.isBlank()) {
            return stored;
        }
        JsonNode tree = mapper.readTree(stored);
        remap(tree, envMap, toolMap);
        return mapper.writeValueAsString(tree);
    }

    private static void remap(JsonNode node, Map<Long, Long> envMap, Map<Long, Long> toolMap) {
        if (node instanceof ObjectNode object) {
            replace(object, "toolId", toolMap);
            replace(object, "environmentId", envMap);
            Iterator<JsonNode> children = object.elements();
            while (children.hasNext()) {
                remap(children.next(), envMap, toolMap);
            }
        } else if (node instanceof ArrayNode array) {
            array.forEach(child -> remap(child, envMap, toolMap));
        }
    }

    private static void replace(ObjectNode object, String field, Map<Long, Long> map) {
        JsonNode value = object.get(field);
        if (value != null && value.isNumber()) {
            object.put(field, map.getOrDefault(value.asLong(), value.asLong()));
        }
    }

    /** Rewrites a stored JSON list of ids, dropping duplicates that a merge creates. */
    String ids(String stored, Map<Long, Long> map) throws Exception {
        if (stored == null || stored.isBlank()) {
            return stored;
        }
        JsonNode tree = mapper.readTree(stored);
        if (!tree.isArray()) {
            return stored;
        }
        ArrayNode out = mapper.createArrayNode();
        Set<Long> seen = new HashSet<>();
        tree.forEach(n -> {
            long id = map.getOrDefault(n.asLong(), n.asLong());
            if (seen.add(id)) {
                out.add(id);
            }
        });
        return mapper.writeValueAsString(out);
    }
}
