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

    private List<String> names(Connection c, String sql) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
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

    @Test
    void shouldMigrateAnEmptyDatabase() throws Exception {
        String url = "jdbc:h2:mem:migration-empty;DB_CLOSE_DELAY=-1;USER=sa";
        flyway(url, "classpath:db/migration/h2", "latest").migrate();
        try (Connection c = DriverManager.getConnection(url)) {
            assertThat(one(c, "select count(*) from platforms")).isZero();
        }
    }
}
