package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Upgrades a database that holds data in the earlier model (version 2) and checks what the new model makes of it. */
class MigrationIT {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path folder;

    private Flyway flyway(String url, String location, String target) {
        return Flyway.configure().dataSource(url, null, null).locations(location).target(target).load();
    }

    private void run(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.executeUpdate(sql);
        }
    }

    private long one(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private long one(Connection c, String sql, long param) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, param);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private String text(Connection c, String sql, long param) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, param);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
        }
    }

    private List<String> names(Connection c, String sql) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }

    private String text(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    private String text(Connection c, String sql, String name) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
        }
    }

    /** Ids are fixed because every identity column starts at 1 in a fresh database: product 1, dev 1, production 2. */
    private void seedLegacyData(Connection c) throws SQLException {
        run(c, "insert into products (name, investigation_mode_default, setup_completed, created_at, updated_at) "
                + "values ('Legacy', 'links_only', false, '2026-01-01 00:00:00', '2026-01-01 00:00:00')");
        run(c, "insert into environments (product_id, name, created_at, updated_at) "
                + "values (1, 'dev', '2026-01-01 00:00:00', '2026-01-01 00:00:00')");
        run(c, "insert into environments (product_id, name, created_at, updated_at) "
                + "values (1, 'production', '2026-01-01 00:00:00', '2026-01-01 00:00:00')");
        run(c, "insert into tools (product_id, name, category, vendor, created_at, updated_at) "
                + "values (1, 'Splunk', 'logging', 'splunk', '2026-01-01 00:00:00', '2026-01-01 00:00:00')");
        run(c, "update products set primary_tool_id = 1");
        run(c, "insert into systems (product_id, name, type, framework, platform, team, tool_id, log_index, "
                + "identifier_field, repository_url, boundary, created_at, updated_at) values (1, 'Api', "
                + "'microservice', 'Spring Boot', 'EKS', 'pay', 1, 'idx', 'orderId', 'https://git.example.com/api', "
                + "'internal', '2026-01-01 00:00:00', '2026-01-01 00:00:00')");
        run(c, "insert into systems (product_id, name, type, platform, boundary, created_at, updated_at) "
                + "values (1, 'Db', 'database', 'EKS', 'internal', '2026-01-01 00:00:00', '2026-01-01 00:00:00')");
        run(c, "insert into systems (product_id, name, type, boundary, external_info, created_at, updated_at) "
                + "values (1, 'Ext', 'external_api', 'external', '{\"vendorName\":\"Acme\"}', "
                + "'2026-01-01 00:00:00', '2026-01-01 00:00:00')");
        run(c, "insert into system_environments (system_id, environment_id) values (1, 1)");
        run(c, "insert into system_environments (system_id, environment_id) values (1, 2)");
        run(c, "insert into system_environments (system_id, environment_id) values (2, 2)");
        run(c, "insert into system_environments (system_id, environment_id) values (3, 2)");
        run(c, "insert into dashboard_links (product_id, system_id, environment_id, tool_id, name, url, sort_order, "
                + "created_at, updated_at) values (1, 1, 2, 1, 'Latency', 'https://grafana.example.com/d/lat', 1, "
                + "'2026-01-01 00:00:00', '2026-01-01 00:00:00')");
    }

    private void assertMigrated(Connection c) throws Exception {
        assertThat(names(c, "select name from platforms order by name"))
                .containsExactly("EKS (dev, production)", "EKS (production)", "Unspecified");
        assertThat(text(c, "select p.name from systems s join platforms p on p.id = s.platform_id where s.name = ?",
                "Api")).isEqualTo("EKS (dev, production)");
        assertThat(text(c, "select p.name from systems s join platforms p on p.id = s.platform_id where s.name = ?",
                "Db")).isEqualTo("EKS (production)");
        // V11: every platform stays private to the product it belonged to, inside that product's organization
        assertThat(one(c, "select count(*) from platforms where owner_product_id is not null "
                + "and organization_id is not null")).isEqualTo(3);
        assertThat(one(c, "select count(*) from product_platforms")).isZero();
        assertThat(text(c, "select type from systems where name = ?", "Api")).isEqualTo("application");
        assertThat(text(c, "select type from systems where name = ?", "Db")).isEqualTo("database");

        long tool = 1;
        JsonNode attributes = JSON.readTree(text(c, "select attributes from systems where name = ?", "Api"));
        assertThat(attributes.get(0).get("toolId").asLong()).isEqualTo(tool);
        JsonNode metadata = JSON.readTree(text(c, "select metadata from systems where name = ?", "Api"));
        assertThat(metadata.get("owner").asText()).isEqualTo("pay");
        assertThat(metadata.get("framework").asText()).isEqualTo("Spring Boot");
        assertThat(metadata.get("repository").asText()).isEqualTo("https://git.example.com/api");
        assertThat(metadata.get("identifierField").asText()).isEqualTo("orderId");
        assertThat(metadata.get("logIndex").asText()).isEqualTo("idx");
        assertThat(metadata.get("kind").asText()).isEqualTo("microservice");
        JsonNode external = JSON.readTree(text(c, "select metadata from systems where name = ?", "Ext"));
        assertThat(external.get("boundary").asText()).isEqualTo("external");
        assertThat(external.get("externalInfo").get("vendorName").asText()).isEqualTo("Acme");

        JsonNode dashboards = JSON.readTree(text(c, "select dashboards from systems where name = ?", "Api"));
        assertThat(dashboards.get(0).get("name").asText()).isEqualTo("Latency");
        assertThat(dashboards.get(0).get("toolId").asLong()).isEqualTo(tool);
        assertThat(dashboards.get(0).get("environmentId").asLong())
                .isEqualTo(2L);

        JsonNode environments = JSON.readTree(text(c, "select environments from platforms where name = ?",
                "EKS (production)"));
        assertThat(environments).hasSize(1);
        assertThat(one(c, "select count(*) from dashboard_links")).isZero();
        assertThat(one(c, "select count(*) from system_environments")).isZero();
        assertThat(one(c, "select default_tool_id from products")).isEqualTo(tool);
        assertThat(one(c, "select count(*) from environments where multi_region")).isZero();
    }

    @Test
    void shouldCarryLegacyDataOverToPlatformsAndMetadataOnH2() throws Exception {
        String url = "jdbc:h2:mem:migration-h2;DB_CLOSE_DELAY=-1;USER=sa";
        flyway(url, "classpath:db/migration/h2", "2").migrate();
        try (Connection c = DriverManager.getConnection(url)) {
            seedLegacyData(c);
            flyway(url, "classpath:db/migration/h2", "latest").migrate();
            assertMigrated(c);
        }
    }

    /** V12: version 1 platform types become their kind; the old value stays in metadata.technology. */
    private void assertPlatformTypesMigrated(String url, String location) throws Exception {
        flyway(url, location, "2").migrate();
        try (Connection c = DriverManager.getConnection(url)) {
            seedLegacyData(c);
            flyway(url, location, "11").migrate();
            run(c, "update platforms set type = 'eks', metadata = '{\"owner\":\"sre\"}' where name = 'EKS (production)'");
            run(c, "update platforms set type = 'weblogic', metadata = '{\"technology\":\"weblogic 14\"}' "
                    + "where name = 'EKS (dev, production)'");
            run(c, "update platforms set type = 'other', metadata = null where name = 'Unspecified'");
            flyway(url, location, "latest").migrate();
            assertThat(text(c, "select type from platforms where name = ?", "EKS (production)"))
                    .isEqualTo("kubernetes");
            JsonNode kept = JSON.readTree(text(c, "select metadata from platforms where name = ?", "EKS (production)"));
            assertThat(kept.get("technology").asText()).isEqualTo("eks");
            assertThat(kept.get("owner").asText()).isEqualTo("sre");
            assertThat(text(c, "select type from platforms where name = ?", "EKS (dev, production)"))
                    .isEqualTo("application_server");
            JsonNode own = JSON.readTree(text(c, "select metadata from platforms where name = ?",
                    "EKS (dev, production)"));
            assertThat(own.get("technology").asText()).isEqualTo("weblogic 14");
            assertThat(text(c, "select type from platforms where name = ?", "Unspecified")).isEqualTo("other");
        }
    }

    /** V13: existing workflows become http entry points and keep their method; new ones may have none. */
    private void assertEntryTypeMigrated(String url, String location) throws Exception {
        flyway(url, location, "2").migrate();
        try (Connection c = DriverManager.getConnection(url)) {
            seedLegacyData(c);
            flyway(url, location, "12").migrate();
            run(c, "insert into workflows (product_id, name, entry_system_id, entry_method, entry_endpoint, created_at, "
                    + "updated_at) values (1, 'Pay', 1, 'POST', '/pay', '2026-01-01 00:00:00', '2026-01-01 00:00:00')");
            run(c, "insert into workflow_systems (workflow_id, system_id) values (1, 1)");
            run(c, "insert into workflow_tags (workflow_id, tag) values (1, 'payments')");
            run(c, "insert into connections (workflow_id, from_system_id, to_system_id, protocol, mode, label, "
                    + "created_at) values (1, 1, 2, 'DATABASE_WRITE', 'sync', 'payments', '2026-01-01 00:00:00')");
            flyway(url, location, "latest").migrate();
            assertThat(text(c, "select entry_type from workflows where name = ?", "Pay")).isEqualTo("HTTP");
            assertThat(text(c, "select entry_method from workflows where name = ?", "Pay")).isEqualTo("POST");
            assertThat(one(c, "select count(*) from connections where workflow_id = 1")).isEqualTo(1);
            assertThat(one(c, "select count(*) from workflow_systems where workflow_id = 1")).isEqualTo(1);
            assertThat(one(c, "select count(*) from workflow_tags where workflow_id = 1")).isEqualTo(1);
            run(c, "insert into workflows (product_id, name, entry_system_id, entry_type, entry_endpoint, created_at, "
                    + "updated_at) values (1, 'Nightly', 1, 'SCHEDULE', '0 2 * * *', '2026-01-01 00:00:00', "
                    + "'2026-01-01 00:00:00')");
            assertThat(one(c, "select count(*) from workflows where entry_method is null")).isEqualTo(1);
            run(c, "delete from workflows where name = 'Pay'");
            assertThat(one(c, "select count(*) from connections")).isZero();
        }
    }

    @Test
    void shouldMakeExistingWorkflowsHttpEntryPointsOnH2() throws Exception {
        assertEntryTypeMigrated("jdbc:h2:mem:migration-entry;DB_CLOSE_DELAY=-1;USER=sa", "classpath:db/migration/h2");
    }

    @Test
    void shouldMakeExistingWorkflowsHttpEntryPointsOnSqlite() throws Exception {
        String url = "jdbc:sqlite:" + Files.createFile(folder.resolve("entry.db")).toAbsolutePath() + "?foreign_keys=on";
        assertEntryTypeMigrated(url, "classpath:db/migration/sqlite");
    }

    @Test
    void shouldMapVersionOnePlatformTypesToTheirKindOnH2() throws Exception {
        assertPlatformTypesMigrated("jdbc:h2:mem:migration-types;DB_CLOSE_DELAY=-1;USER=sa", "classpath:db/migration/h2");
    }

    @Test
    void shouldMapVersionOnePlatformTypesToTheirKindOnSqlite() throws Exception {
        String url = "jdbc:sqlite:" + Files.createFile(folder.resolve("types.db")).toAbsolutePath() + "?foreign_keys=on";
        assertPlatformTypesMigrated(url, "classpath:db/migration/sqlite");
    }

    @Test
    void shouldCarryLegacyDataOverToPlatformsAndMetadataOnSqlite() throws Exception {
        String url = "jdbc:sqlite:" + Files.createFile(folder.resolve("legacy.db")).toAbsolutePath() + "?foreign_keys=on";
        flyway(url, "classpath:db/migration/sqlite", "2").migrate();
        try (Connection c = DriverManager.getConnection(url)) {
            seedLegacyData(c);
            flyway(url, "classpath:db/migration/sqlite", "latest").migrate();
            assertMigrated(c);
        }
    }

    /** Two products with their own environments and tools (version 7, just before organizations existed). */
    private void seedTwoProductsForOrgMerge(Connection c) throws SQLException {
        run(c, "insert into products (name, investigation_mode_default, setup_completed, created_at, updated_at) "
                + "values ('Alpha', 'links_only', false, '2026-01-01 00:00:00', '2026-01-01 00:00:00')");
        run(c, "insert into products (name, investigation_mode_default, setup_completed, created_at, updated_at) "
                + "values ('Beta', 'links_only', false, '2026-01-01 00:00:00', '2026-01-01 00:00:00')");
        // Alpha: dev (1), production (2); Beta: production (3, same name, merges with Alpha's), staging (4)
        run(c, "insert into environments (product_id, name, created_at, updated_at) "
                + "values (1, 'dev', '2026-01-01 00:00:00', '2026-01-01 00:00:00')");
        run(c, "insert into environments (product_id, name, created_at, updated_at) "
                + "values (1, 'production', '2026-01-01 00:00:00', '2026-01-01 00:00:00')");
        run(c, "insert into environments (product_id, name, created_at, updated_at) "
                + "values (2, 'PRODUCTION', '2026-01-01 00:00:00', '2026-01-01 00:00:00')");
        run(c, "insert into environments (product_id, name, created_at, updated_at) "
                + "values (2, 'staging', '2026-01-01 00:00:00', '2026-01-01 00:00:00')");
        // Alpha's Splunk (tool 1) and Beta's Splunk (tool 2) are identical: they merge into one organization tool.
        run(c, "insert into tools (product_id, name, category, vendor, base_url, created_at, updated_at) "
                + "values (1, 'Splunk', 'logging', 'splunk', 'https://splunk.example.com', "
                + "'2026-01-01 00:00:00', '2026-01-01 00:00:00')");
        run(c, "insert into tools (product_id, name, category, vendor, base_url, attributes, created_at, updated_at) "
                + "values (2, 'Splunk', 'logging', 'splunk', 'https://splunk.example.com', "
                + "'[{\"fields\":[{\"name\":\"index\",\"value\":\"beta\"}]}]', "
                + "'2026-01-01 00:00:00', '2026-01-01 00:00:00')");
        // Alpha's Grafana (tool 3) and Beta's Grafana (tool 4) differ (base URL), so Beta's copy is renamed.
        run(c, "insert into tools (product_id, name, category, vendor, base_url, created_at, updated_at) "
                + "values (1, 'Grafana', 'metrics', 'grafana', 'https://grafana.example.com', "
                + "'2026-01-01 00:00:00', '2026-01-01 00:00:00')");
        run(c, "insert into tools (product_id, name, category, vendor, base_url, created_at, updated_at) "
                + "values (2, 'Grafana', 'metrics', 'grafana', 'https://grafana-beta.example.com', "
                + "'2026-01-01 00:00:00', '2026-01-01 00:00:00')");
        // Beta's system points at its own Splunk (tool 2) and its own production environment (3).
        run(c, "insert into systems (product_id, name, type, boundary, environments, excluded_tool_ids, attributes, "
                + "created_at, updated_at) values (2, 'Api', 'application', 'internal', '[3]', '[4]', "
                + "'[{\"toolId\":2,\"fields\":[]}]', '2026-01-01 00:00:00', '2026-01-01 00:00:00')");
    }

    @Test
    void shouldMergeEnvironmentsAndToolsOfSeveralProductsIntoOneOrganization() throws Exception {
        String url = "jdbc:h2:mem:migration-org;DB_CLOSE_DELAY=-1;USER=sa";
        flyway(url, "classpath:db/migration/h2", "7").migrate();
        try (Connection c = DriverManager.getConnection(url)) {
            seedTwoProductsForOrgMerge(c);
            flyway(url, "classpath:db/migration/h2", "latest").migrate();

            assertThat(one(c, "select count(*) from organizations")).isEqualTo(1);
            assertThat(text(c, "select name from organizations where id = 1")).isEqualTo("Default organization");
            assertThat(one(c, "select count(distinct organization_id) from products")).isEqualTo(1);

            // dev, production and staging: 3 rows, not 4 (Beta's PRODUCTION merged into Alpha's production).
            assertThat(one(c, "select count(*) from environments")).isEqualTo(3);
            assertThat(names(c, "select name from environments order by name")).containsExactly("dev", "production",
                    "staging");
            long mergedProduction = one(c, "select id from environments where lower(name) = 'production'");
            assertThat(one(c, "select count(*) from product_environments where environment_id = ?", mergedProduction))
                    .isEqualTo(2);

            // Splunk merged into one row; Grafana did not (different base URL), so Beta's copy was renamed.
            assertThat(one(c, "select count(*) from tools")).isEqualTo(3);
            long splunkId = one(c, "select id from tools where name = 'Splunk'");
            assertThat(one(c, "select count(*) from product_tools where tool_id = ?", splunkId)).isEqualTo(2);
            // Beta's own attributes on its (merged-away) Splunk copy became its product_tools override.
            String betaOverride = text(c, "select attributes from product_tools where product_id = 2 and tool_id = ?",
                    splunkId);
            assertThat(betaOverride).contains("beta");
            assertThat(names(c, "select name from tools where vendor = 'grafana' order by name"))
                    .containsExactly("Grafana", "Grafana (Beta)");

            // Beta's system kept its environment and tool references after remapping.
            JsonNode systemEnvs = JSON.readTree(text(c, "select environments from systems where name = 'Api'"));
            assertThat(systemEnvs.get(0).asLong()).isEqualTo(mergedProduction);
            JsonNode systemAttrs = JSON.readTree(text(c, "select attributes from systems where name = 'Api'"));
            assertThat(systemAttrs.get(0).get("toolId").asLong()).isEqualTo(splunkId);
            long grafanaBetaId = one(c, "select id from tools where name = 'Grafana (Beta)'");
            JsonNode excluded = JSON.readTree(text(c, "select excluded_tool_ids from systems where name = 'Api'"));
            assertThat(excluded.get(0).asLong()).isEqualTo(grafanaBetaId);
        }
    }

    @Test
    void shouldMigrateAnEmptyDatabase() throws Exception {
        String url = "jdbc:h2:mem:migration-empty;DB_CLOSE_DELAY=-1;USER=sa";
        flyway(url, "classpath:db/migration/h2", "latest").migrate();
        try (Connection c = DriverManager.getConnection(url)) {
            assertThat(one(c, "select count(*) from platforms")).isZero();
        }
    }
}
