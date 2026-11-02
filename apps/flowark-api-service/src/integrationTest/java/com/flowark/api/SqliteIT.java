package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowark.model.enums.SystemType;
import com.flowark.model.enums.ToolVendor;
import com.flowark.model.investigation.InvestigationRequest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Proves the same schema, entities and flows work on the SQLite profile. */
@ActiveProfiles("sqlite")
class SqliteIT extends AbstractApiIT {

    private static final Path DB_FILE = createTempDb();

    private static Path createTempDb() {
        try {
            Path file = Files.createTempFile("flowark-sqlite-it", ".db");
            file.toFile().deleteOnExit();
            return file;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + DB_FILE.toAbsolutePath() + "?foreign_keys=on");
    }

    @Test
    void shouldRunTheCoreFlowOnSqlite() throws Exception {
        long productId = product("SQLite Product");
        long env = environment(productId, "production");
        long splunk = tool(productId, "Splunk", ToolVendor.SPLUNK, env, "https://splunk.example.com");
        long api = system(productId, "Api", SystemType.MICROSERVICE, splunk, env);
        long db = system(productId, "Db", SystemType.DATABASE, splunk, env);
        long wf = workflowId(productId, workflow("Flow", api, List.of(api, db), List.of(connection(api, db, true))));
        dashboardLink(productId, api, env, wf, "Board", "https://grafana.example.com/d/1");

        mvc.perform(get("/api/v1/products/" + productId + "/workflows/" + wf))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.connections", hasSize(1)))
                .andExpect(jsonPath("$.createdAt").exists());
        mvc.perform(get("/api/v1/products/" + productId + "/systems").param("q", "AP"))
                .andExpect(jsonPath("$.totalElements", is(1)));

        JsonNode result = json(postJson("/api/v1/products/" + productId + "/investigations",
                new InvestigationRequest("abc", wf, null, env, Instant.parse("2026-10-28T10:00:00Z"),
                        Instant.parse("2026-10-28T11:00:00Z"))).andExpect(status().isOk()));
        assertThat(result.get("links")).hasSize(2);
        assertThat(result.get("dashboardLinks")).hasSize(1);

        mvc.perform(delete("/api/v1/products/" + productId + "/systems/" + api)).andExpect(status().isConflict());
        mvc.perform(delete("/api/v1/products/" + productId + "/workflows/" + wf)).andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/products/" + productId + "/systems/" + api)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/products/" + productId + "/dashboard-links")).andExpect(jsonPath("$", hasSize(0)));
    }
}
