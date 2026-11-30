package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowark.api.seed.DemoDataSeeder;
import com.zaxxer.hikari.HikariDataSource;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/** Starts the application with the demo seed enabled, on its own H2 database so other suites stay empty. */
@SpringBootTest(properties = {"flowark.seed.enabled=true",
        "spring.datasource.url=jdbc:h2:mem:seedtest;DB_CLOSE_DELAY=-1"})
@AutoConfigureMockMvc
class SeedIT {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DemoDataSeeder seeder;

    private long demo;
    private long production;

    private JsonNode fetch(String url) throws Exception {
        return mapper.readTree(mvc.perform(get(url)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString());
    }

    @BeforeEach
    void locateDemoProduct() throws Exception {
        for (JsonNode product : fetch("/api/v1/products")) {
            if (DemoDataSeeder.DEMO_PRODUCT.equals(product.get("name").asText())) {
                demo = product.get("id").asLong();
            }
        }
        for (JsonNode env : fetch("/api/v1/products/" + demo + "/environments")) {
            if ("production".equals(env.get("name").asText())) {
                production = env.get("id").asLong();
            }
        }
    }

    private long workflowId(String name) throws Exception {
        for (JsonNode w : fetch("/api/v1/products/" + demo + "/workflows").get("content")) {
            if (name.equals(w.get("name").asText())) {
                return w.get("id").asLong();
            }
        }
        throw new AssertionError("workflow not seeded: " + name);
    }

    private JsonNode investigate(String body) throws Exception {
        return mapper.readTree(mvc.perform(post("/api/v1/products/" + demo + "/investigations")
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString());
    }

    @Test
    void shouldUseAHikariPoolConfiguredForH2() throws Exception {
        HikariDataSource hikari = dataSource.unwrap(HikariDataSource.class);
        assertThat(hikari.getPoolName()).isEqualTo("flowark-hikari");
        assertThat(hikari.getMaximumPoolSize()).isEqualTo(10);
        assertThat(hikari.getMinimumIdle()).isEqualTo(2);
        assertThat(hikari.getJdbcUrl()).startsWith("jdbc:h2:mem:");
        try (var connection = hikari.getConnection()) {
            assertThat(connection.isValid(2)).isTrue();
        }
    }

    @Test
    void shouldPopulateEveryTable() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("products", jdbc.queryForObject("select count(*) from products", Integer.class));
        counts.put("environments", jdbc.queryForObject("select count(*) from environments", Integer.class));
        counts.put("tools", jdbc.queryForObject("select count(*) from tools", Integer.class));
        counts.put("tool_environments", jdbc.queryForObject("select count(*) from tool_environments", Integer.class));
        counts.put("systems", jdbc.queryForObject("select count(*) from systems", Integer.class));
        counts.put("platforms", jdbc.queryForObject("select count(*) from platforms", Integer.class));
        counts.put("workflows", jdbc.queryForObject("select count(*) from workflows", Integer.class));
        counts.put("workflow_systems", jdbc.queryForObject("select count(*) from workflow_systems", Integer.class));
        counts.put("workflow_tags", jdbc.queryForObject("select count(*) from workflow_tags", Integer.class));
        counts.put("connections", jdbc.queryForObject("select count(*) from connections", Integer.class));
        counts.put("product_settings", jdbc.queryForObject("select count(*) from product_settings", Integer.class));
        counts.forEach((table, rows) -> assertThat(rows).as(table).isNotNull().isPositive());
    }

    @Test
    void shouldLoadTwoProductsWithTheExpectedVolumes() throws Exception {
        assertThat(fetch("/api/v1/products")).hasSize(2);
        String base = "/api/v1/products/" + demo;
        assertThat(fetch(base + "/environments")).hasSize(3);
        assertThat(fetch(base + "/tools")).hasSize(8);
        assertThat(fetch(base + "/systems?size=100").get("totalElements").asInt()).isEqualTo(14);
        assertThat(fetch(base + "/workflows").get("totalElements").asInt()).isEqualTo(6);
        assertThat(fetch(base + "/platforms")).hasSize(6);
        JsonNode nightly = fetch(base + "/workflows/" + workflowId("Nightly Settlement Report"));
        assertThat(nightly.get("entryPoint").get("type").asText()).isEqualTo("schedule");
        assertThat(nightly.get("entryPoint").has("method")).isFalse();
    }

    @Test
    void shouldCoverEverySystemCategoryAndToolVendor() throws Exception {
        Set<String> types = new HashSet<>();
        for (JsonNode s : fetch("/api/v1/products/" + demo + "/systems?size=100").get("content")) {
            types.add(s.get("type").asText());
            assertThat(s.get("platformName").asText()).isNotBlank();
        }
        assertThat(types).containsExactlyInAnyOrder("application", "database", "messaging", "other");
        Set<String> vendors = new HashSet<>();
        for (JsonNode t : fetch("/api/v1/products/" + demo + "/tools")) {
            vendors.add(t.get("vendor").asText());
        }
        assertThat(vendors).containsExactlyInAnyOrder("splunk", "datadog", "elk", "dynatrace", "grafana", "cloudwatch",
                "custom");
    }

    @Test
    void shouldSeedPlatformsOfEveryDeploymentModelWithLocationsAndAttributes() throws Exception {
        Set<String> models = new HashSet<>();
        JsonNode eks = null;
        for (JsonNode p : fetch("/api/v1/products/" + demo + "/platforms")) {
            models.add(p.get("deploymentModel").asText());
            if ("AWS EKS cluster".equals(p.get("name").asText())) {
                eks = p;
            }
        }
        assertThat(models).containsExactlyInAnyOrder("cloud", "saas");
        assertThat(eks).isNotNull();
        assertThat(eks.get("locations")).hasSize(2);
        assertThat(eks.get("locations").get(0).get("default").asBoolean()).isTrue();
        assertThat(eks.get("attributes").get(0).get("fields")).hasSize(4);
    }

    @Test
    void shouldIncludeAnExternalSystemWithOperationalInfo() throws Exception {
        JsonNode systems = fetch("/api/v1/products/" + demo + "/systems?q=stripe");
        JsonNode stripe = systems.get("content").get(0);
        assertThat(stripe.get("metadata").get("boundary").asText()).isEqualTo("external");
        assertThat(stripe.get("metadata").get("externalInfo").get("vendorName").asText()).isEqualTo("Stripe");
        assertThat(stripe.get("attributes")).isEmpty();
    }

    @Test
    void shouldSeedEnrichedWorkflowsWithSyncAsyncCorrelationAndWarnings() throws Exception {
        JsonNode create = fetch("/api/v1/products/" + demo + "/workflows/" + workflowId("Create Payment"));
        assertThat(create.get("favorite").asBoolean()).isTrue();
        assertThat(create.get("tags")).hasSize(2);
        assertThat(create.get("systems")).hasSize(7);
        assertThat(create.get("connections")).hasSize(6);
        assertThat(create.get("topology").get("nodes")).hasSize(7);
        Set<String> modes = new HashSet<>();
        Set<String> protocols = new HashSet<>();
        for (JsonNode c : create.get("connections")) {
            modes.add(c.get("mode").asText());
            protocols.add(c.get("protocol").asText());
        }
        assertThat(modes).containsExactlyInAnyOrder("sync", "async");
        assertThat(protocols).contains("http", "kafka", "database_write");
        assertThat(create.get("warnings")).hasSize(1);
        JsonNode first = create.get("connections").get(0);
        assertThat(first.get("request").get("fields")).isNotEmpty();
        assertThat(first.get("response").get("successCodes").get(0).asInt()).isEqualTo(201);
        assertThat(first.get("logHints").get("request").get("headers")).isNotEmpty();
        JsonNode kafka = create.get("connections").get(4);
        assertThat(kafka.get("logHints").get("request").get("topic").asText()).isEqualTo("payments.completed");
    }

    @Test
    void shouldReturnLinksForTheSeededCreatePaymentWorkflowInProduction() throws Exception {
        long workflow = workflowId("Create Payment");
        JsonNode result = investigate("{\"identifier\":\"ord-1001\",\"workflowId\":" + workflow
                + ",\"environmentId\":" + production + "}");
        assertThat(result.get("mode").asText()).isEqualTo("A");
        assertThat(result.get("links")).hasSize(15);
        assertThat(result.get("missingLinks")).hasSize(1);
        assertThat(result.get("missingLinks").get(0).get("systemName").asText()).isEqualTo("Stripe API");
        assertThat(result.get("dashboards").size()).isPositive();
        for (JsonNode link : result.get("links")) {
            assertThat(link.get("url").asText()).startsWith("https://");
            assertThat(link.get("loginUrl").asText()).startsWith("https://");
            assertThat(link.get("url").asText()).doesNotContain("{{");
        }
    }

    @Test
    void shouldSupportAggregatedAndHealthInvestigationsOnSeededData() throws Exception {
        JsonNode aggregated = investigate("{\"identifier\":\"ord-1001\",\"environmentId\":" + production + "}");
        assertThat(aggregated.get("mode").asText()).isEqualTo("B");
        assertThat(aggregated.get("aggregatedLink").get("toolName").asText()).isEqualTo("Splunk");
        JsonNode health = investigate("{\"workflowId\":" + workflowId("Place Order") + ",\"environmentId\":"
                + production + "}");
        assertThat(health.get("mode").asText()).isEqualTo("C");
        assertThat(health.get("healthRows")).hasSize(6);
    }

    @Test
    void shouldCompleteTheSetupWizardAndPopulateSettings() throws Exception {
        String base = "/api/v1/products/" + demo;
        assertThat(fetch(base).get("setupCompleted").asBoolean()).isTrue();
        assertThat(fetch(base).get("defaultToolId").isNumber()).isTrue();
        assertThat(fetch(base).get("defaultEnvironmentId").asLong()).isEqualTo(production);
        assertThat(fetch(base + "/setup/state").get("completed").asBoolean()).isTrue();
        assertThat(fetch(base + "/settings/essential").get("teams")).hasSize(6);
        assertThat(fetch(base + "/settings/analysis").get("piiPatterns")).hasSize(3);
        assertThat(fetch(base + "/settings/advanced").get("dataRetentionDays").asInt()).isEqualTo(60);
    }

    @Test
    void shouldExportTheSeededProductAsAValidDocumentThatAppliesWithoutChanges() throws Exception {
        String base = "/api/v1/products/" + demo + "/configuration";
        JsonNode document = fetch(base);
        assertThat(document.get("systems")).hasSize(14);
        assertThat(document.get("platforms")).hasSize(6);
        assertThat(document.get("workflows")).hasSize(6);
        JsonNode plan = mapper.readTree(mvc.perform(org.springframework.test.web.servlet.request
                .MockMvcRequestBuilders.post(base + "/validate").contentType(MediaType.APPLICATION_JSON)
                .content(document.toString())).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString());
        assertThat(plan.get("errors").toString()).isEqualTo("[]");
        assertThat(plan.get("valid").asBoolean()).isTrue();
        for (JsonNode change : plan.get("changes")) {
            assertThat(change.get("action").asText()).as(change.toString()).isEqualTo("unchanged");
        }
    }

    @Test
    void shouldNotDuplicateDataWhenTheSeederRunsAgain() throws Exception {
        seeder.run(new DefaultApplicationArguments());
        assertThat(fetch("/api/v1/products")).hasSize(2);
        assertThat(jdbc.queryForObject("select count(*) from systems", Integer.class)).isEqualTo(16);
    }

    @Test
    void shouldAddTheSettlePaymentWorkflowToExistingDemoDataThatLacksIt() throws Exception {
        long id = workflowId("Settle Payment");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .delete("/api/v1/products/" + demo + "/workflows/" + id)).andExpect(status().isNoContent());
        seeder.run(new DefaultApplicationArguments());
        JsonNode again = fetch("/api/v1/products/" + demo + "/workflows/" + workflowId("Settle Payment"));
        assertThat(again.get("connections")).hasSize(12);
        seeder.run(new DefaultApplicationArguments());
        assertThat(fetch("/api/v1/products/" + demo + "/workflows").get("totalElements").asInt()).isEqualTo(6);
    }
}
