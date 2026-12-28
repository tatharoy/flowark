package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowark.model.product.ProductRequest;
import com.flowark.model.settings.AdvancedSettings;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Data export (PR-18): where the data is, what the script holds, and what it never holds. */
class ExportIT extends AbstractApiIT {

    @Autowired
    private JdbcTemplate jdbc;

    private String script(String target, String content) throws Exception {
        return mvc.perform(get("/api/v1/export/script").param("target", target).param("content", content))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    // ---- status ---------------------------------------------------------------------------------------------------

    @Test
    void shouldSayWhereTheDataIsAndWhatItHolds() throws Exception {
        long orgId = organization("Status Org");
        createdId("/api/v1/products", new ProductRequest("Status Product", null, null, null, null, null, null, null, orgId));

        mvc.perform(get("/api/v1/export/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.databaseProduct", is("H2")))
                .andExpect(jsonPath("$.persistence", is("memory")))
                .andExpect(jsonPath("$.trialDatabase", is(true)))
                .andExpect(jsonPath("$.location").value(org.hamcrest.Matchers.startsWith("jdbc:h2:mem:")))
                .andExpect(jsonPath("$.location").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("USER"))))
                .andExpect(jsonPath("$.schemaVersion").value(org.hamcrest.Matchers.matchesPattern("\\d+")))
                .andExpect(jsonPath("$.profiles").exists())
                .andExpect(jsonPath("$.tables[*].name", hasItem("organizations")))
                .andExpect(jsonPath("$.tables[*].name", hasItem("systems")))
                .andExpect(jsonPath("$.totalRows").value(org.hamcrest.Matchers.greaterThan(1)));
    }

    @Test
    void shouldCountTheRowsOfEveryTableAndNeverListTheMigrationHistory() throws Exception {
        organization("Count Org");
        Long organizations = jdbc.queryForObject("select count(*) from organizations", Long.class);
        assertThat(organizations).isNotNull();

        String body = mvc.perform(get("/api/v1/export/status")).andReturn().getResponse().getContentAsString();
        var json = mapper.readTree(body);
        long reported = 0;
        long total = 0;
        for (var table : json.get("tables")) {
            total += table.get("rows").asLong();
            assertThat(table.get("name").asText()).isNotEqualTo("flyway_schema_history");
            if ("organizations".equals(table.get("name").asText())) {
                reported = table.get("rows").asLong();
            }
        }
        assertThat(reported).isEqualTo(organizations);
        assertThat(json.get("totalRows").asLong()).isEqualTo(total);
        assertThat(json.get("totalTables").asInt()).isEqualTo(json.get("tables").size());
    }

    // ---- the script -----------------------------------------------------------------------------------------------

    @Test
    void shouldDownloadAScriptNamedForTheTargetWithEveryRowAndItsId() throws Exception {
        long orgId = organization("Script Org");
        mvc.perform(get("/api/v1/export/script").param("target", "postgresql"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.startsWith("application/sql")))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers
                                .matchesPattern("attachment; filename=\"flowark-export-\\d{4}-\\d{2}-\\d{2}-postgresql\\.sql\"")))
                .andExpect(header().string("Cache-Control", "no-store"));

        String sql = script("postgresql", "data");
        assertThat(sql).startsWith("-- Flowark data export\n")
                .contains("Target: PostgreSQL").contains("Content: data only").contains("BEGIN;").contains("COMMIT;")
                .contains("INSERT INTO \"organizations\" (\"id\", \"name\"").contains("'Script Org'")
                .doesNotContain("CREATE TABLE").doesNotContain("flyway_schema_history");
        assertThat(sql).contains("(" + orgId + ", 'Script Org'");
    }

    @Test
    void shouldWriteParentsBeforeTheRowsThatReferenceThem() throws Exception {
        long productId = product("Order Product");
        long envId = environment(productId, "production");
        tool(productId, "Splunk", "splunk", envId, "https://splunk.example.com");
        long platformId = platform(productId, "Cluster", envId);
        system(productId, "Api", "application", null, platformId);

        for (String target : List.of("postgresql", "mysql", "oracle")) {
            String sql = script(target, "data");
            for (String[] pair : new String[][] {{"organizations", "products"}, {"products", "systems"}, {"environments",
                    "tool_environments"},
                    {"tools", "tool_environments"}, {"platforms", "systems"}, {"systems", "workflows"}}) {
                if (sql.contains("INSERT INTO " + q(target, pair[1]) + " ") && sql.contains("INSERT INTO " + q(target, pair[0])
                        + " ")) {
                    assertThat(sql.indexOf("INSERT INTO " + q(target, pair[0]) + " "))
                            .as(target + ": " + pair[0] + " before " + pair[1])
                            .isLessThan(sql.indexOf("INSERT INTO " + q(target, pair[1]) + " "));
                }
            }
        }
    }

    private static String q(String target, String name) {
        return "mysql".equals(target) ? "`" + name + "`" : "\"" + name + "\"";
    }

    @Test
    void shouldEndWithTheChecksumOfEverythingAboveIt() throws Exception {
        organization("Checksum Org");
        String sql = script("postgresql", "data");

        int at = sql.lastIndexOf("-- Checksum (SHA-256 of everything above): ");
        assertThat(at).isPositive();
        String stated = sql.substring(at).replace("-- Checksum (SHA-256 of everything above): ", "").trim();
        String actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(sql.substring(0, at).getBytes(StandardCharsets.UTF_8)));
        assertThat(stated).isEqualTo(actual);
    }

    @Test
    void shouldNeverExportASecret() throws Exception {
        long productId = product("Secret Product");
        putJson("/api/v1/products/" + productId + "/settings/advanced",
                new AdvancedSettings("anthropic", "claude-model", "sk-never-export-this-key", false, 30, null, null, null))
                .andExpect(status().isOk());
        String stored = jdbc.queryForObject("select ai_api_key_encrypted from product_settings where product_id = ?",
                String.class, productId);
        assertThat(stored).isNotBlank();

        for (String target : List.of("postgresql", "mysql", "oracle")) {
            for (String content : List.of("data", "full")) {
                String sql = script(target, content);
                assertThat(sql).as(target + " " + content).doesNotContain("sk-never-export-this-key").doesNotContain(stored);
            }
        }
        assertThat(script("postgresql", "data")).contains("INSERT INTO \"product_settings\"");
    }

    @Test
    void shouldWriteTimestampsAsTheUtcTimeFlowarkShowsNotTheValueShiftedByTheJvmsZone() throws Exception {
        Instant before = Instant.now().minusSeconds(2);
        organization("Zone Org");
        Instant after = Instant.now().plusSeconds(2);
        String line = script("postgresql", "data").lines().filter(l -> l.contains("'Zone Org'")).findFirst().orElseThrow();
        java.util.regex.Matcher time = java.util.regex.Pattern
                .compile("'(\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d{6})'").matcher(line);
        assertThat(time.find()).isTrue();
        Instant exported = java.time.LocalDateTime.parse(time.group(1).replace(' ', 'T')).toInstant(java.time.ZoneOffset.UTC);
        assertThat(exported).as("created_at is the UTC time of creation").isBetween(before, after);
    }

    // ---- the dialects ---------------------------------------------------------------------------------------------

    @Test
    void shouldWriteDataOnlyInEachDialectsSyntax() throws Exception {
        long productId = product("Dialect Product");
        environment(productId, "production");

        String pg = script("postgresql", "data");
        assertThat(pg).contains("SET standard_conforming_strings = on;").contains("BEGIN;").contains("RESTART WITH")
                .contains("\"multi_region\"").contains("FALSE");

        String mysql = script("mysql", "data");
        assertThat(mysql).contains("SET NAMES utf8mb4;").contains("START TRANSACTION;")
                .contains("INSERT INTO `organizations` (`id`, `name`").contains("AUTO_INCREMENT =");
        assertThat(mysql.indexOf("COMMIT;")).isLessThan(mysql.indexOf("AUTO_INCREMENT ="));

        String oracle = script("oracle", "data");
        assertThat(oracle).contains("WHENEVER SQLERROR EXIT FAILURE ROLLBACK").contains("SET SQLBLANKLINES ON")
                .contains("TIMESTAMP '").contains("START WITH LIMIT VALUE");
        assertThat(oracle.indexOf("COMMIT;")).isLessThan(oracle.indexOf("START WITH LIMIT VALUE"));
    }

    @Test
    void shouldAddTheTablesAndFlywaysBaselineForSchemaAndData() throws Exception {
        product("Full Product");
        String version = jdbc.queryForObject(
                "select \"version\" from \"flyway_schema_history\" where \"success\" = true "
                        + "order by \"installed_rank\" desc limit 1", String.class);

        String pg = script("postgresql", "full");
        assertThat(pg).contains("Content: schema and data").contains("CREATE TABLE \"organizations\"")
                .contains("\"id\" BIGINT GENERATED BY DEFAULT AS IDENTITY NOT NULL")
                .contains("FOREIGN KEY (\"organization_id\") REFERENCES \"organizations\" (\"id\")")
                .contains("CREATE TABLE \"flyway_schema_history\"")
                .contains("INSERT INTO \"flyway_schema_history\"").contains("'" + version
                        + "', '<< Flyway Baseline >>', 'BASELINE'")
                .contains("CREATE INDEX \"idx_systems_name\"");
        assertThat(pg.indexOf("BEGIN;")).as("PostgreSQL creates the tables inside the transaction").isLessThan(pg
                .indexOf("CREATE TABLE"));

        String mysql = script("mysql", "full");
        assertThat(mysql).contains("CREATE TABLE `organizations`").contains("`id` BIGINT NOT NULL AUTO_INCREMENT")
                .contains("ENGINE=InnoDB");
        assertThat(mysql.indexOf("CREATE TABLE")).as("MySQL commits each CREATE TABLE, so they come first")
                .isLessThan(mysql.indexOf("START TRANSACTION;"));

        String oracle = script("oracle", "full");
        assertThat(oracle).contains("CREATE TABLE \"organizations\"")
                .contains("NUMBER(19) GENERATED BY DEFAULT AS IDENTITY NOT NULL")
                .contains("VARCHAR2(255 CHAR)").contains("CLOB");
    }

    @Test
    void shouldExportTheSavedPrompts() throws Exception {
        long productId = product("Prompt Export");
        postJson("/api/v1/products/" + productId + "/prompts", new com.flowark.model.prompt.PromptRequest(
                "Export me", "Is {system} fine?", true, null,
                "fetch logs | filter service.name == \"{system}\"", null)).andExpect(status().isCreated());

        assertThat(script("postgresql", "full")).contains("CREATE TABLE \"prompts\"")
                .contains("INSERT INTO \"prompts\"").contains("'Export me'").contains("service.name");
        assertThat(script("oracle", "full")).contains("CREATE TABLE \"prompts\"");
    }

    @Test
    void shouldCreateEveryTableBeforeAnythingThatReferencesIt() throws Exception {
        product("Order Of Tables");
        String sql = script("postgresql", "full");
        for (String[] pair : new String[][] {{"organizations", "products"}, {"products", "systems"}, {"systems", "workflows"},
                {"workflows", "connections"}}) {
            assertThat(sql.indexOf("CREATE TABLE \"" + pair[0] + "\"")).isPositive().isLessThan(sql.indexOf("CREATE TABLE \""
                    + pair[1] + "\""));
        }
    }

    // ---- preview --------------------------------------------------------------------------------------------------

    @Test
    void shouldPreviewTheScriptWithItsSizeChecksumAndRowsPerTable() throws Exception {
        organization("Preview Org");
        String sql = script("mysql", "data");

        var preview = json(mvc.perform(get("/api/v1/export/preview").param("target", "mysql")));
        assertThat(preview.get("target").asText()).isEqualTo("mysql");
        assertThat(preview.get("content").asText()).isEqualTo("data");
        assertThat(preview.get("fileName").asText()).endsWith("-mysql.sql").startsWith("flowark-export-");
        assertThat(preview.get("bytes").asLong()).isEqualTo(sql.getBytes(StandardCharsets.UTF_8).length);
        assertThat(preview.get("head").asText()).startsWith("-- Flowark data export\n").contains("SET NAMES utf8mb4;");
        assertThat(preview.get("tail").asText()).contains("-- Checksum (SHA-256 of everything above): " + preview
                .get("checksum").asText());
        assertThat(preview.get("checksum").asText()).hasSize(64).matches("[0-9a-f]+");
        assertThat(preview.get("rows").asLong()).isEqualTo(sumOfTableCounts(preview.get("tableCounts")));
        assertThat(preview.get("tables").asInt()).isEqualTo(preview.get("tableCounts").size());
        assertThat(sql).contains(preview.get("head").asText().substring(0, 200));
    }

    private static long sumOfTableCounts(com.fasterxml.jackson.databind.JsonNode counts) {
        long total = 0;
        for (var count : counts) {
            total += count.get("rows").asLong();
        }
        return total;
    }

    @Test
    void shouldOnlyShowTheStartAndEndOfALongScript() throws Exception {
        long productId = product("Long Product");
        for (int i = 0; i < 80; i++) {
            environment(productId, "environment-number-" + i);
        }
        var preview = json(mvc.perform(get("/api/v1/export/preview").param("target", "postgresql").param("content", "full")));
        assertThat(preview.get("truncated").asBoolean()).isTrue();
        assertThat(preview.get("head").asText().length()).isLessThanOrEqualTo(6000);
        assertThat(preview.get("tail").asText().length()).isLessThanOrEqualTo(1500);
        assertThat(preview.get("bytes").asLong()).isGreaterThan(preview.get("head").asText().length() + preview.get("tail")
                .asText().length());
    }

    // ---- bad requests ---------------------------------------------------------------------------------------------

    @Test
    void shouldRefuseATargetThatIsNotPostgresqlMysqlOrOracle() throws Exception {
        for (String path : List.of("/api/v1/export/script", "/api/v1/export/preview")) {
            mvc.perform(get(path).param("target", "sqlite"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.details[0].field", is("target")))
                    .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("postgresql")));
        }
        mvc.perform(get("/api/v1/export/script")).andExpect(status().isBadRequest());
    }

    @Test
    void shouldRefuseAContentThatIsNotDataOrFull() throws Exception {
        mvc.perform(get("/api/v1/export/script").param("target", "oracle").param("content", "ddl"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details[0].field", is("content")));
    }

    @Test
    void shouldNotKeepTheOldAnsiEndpoint() throws Exception {
        mvc.perform(get("/api/v1/export/sql")).andExpect(status().isNotFound());
    }
}
