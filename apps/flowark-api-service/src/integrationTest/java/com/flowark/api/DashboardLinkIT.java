package com.flowark.api;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowark.model.dashboardlink.DashboardLinkRequest;
import com.flowark.model.enums.SystemType;
import com.flowark.model.enums.ToolVendor;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

class DashboardLinkIT extends AbstractApiIT {

    private long productId;
    private long prod;
    private long staging;
    private long api;
    private long toolId;
    private String base;

    @BeforeEach
    void setUp() throws Exception {
        productId = product("Flowark");
        prod = environment(productId, "production");
        staging = environment(productId, "staging");
        toolId = tool(productId, "Grafana", ToolVendor.GRAFANA, prod, "https://grafana.example.com");
        api = system(productId, "Payment API", SystemType.MICROSERVICE, toolId, prod);
        base = "/api/v1/products/" + productId + "/dashboard-links";
    }

    @Test
    void shouldCreateLinkWithSystemEnvironmentAndDefaultToolFromSystem() throws Exception {
        postJson(base, new DashboardLinkRequest(api, prod, null, null, "Latency", "https://g.example.com/d/abc",
                "p99", 1))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.systemName", is("Payment API")))
                .andExpect(jsonPath("$.environmentName", is("production")))
                .andExpect(jsonPath("$.toolName", is("Grafana")))
                .andExpect(jsonPath("$.url", is("https://g.example.com/d/abc")));
    }

    @Test
    void shouldRejectInvalidUrlsAndMismatchedEnvironment() throws Exception {
        postJson(base, new DashboardLinkRequest(api, prod, null, null, "x", "javascript:alert(1)", null, null))
                .andExpect(status().isBadRequest());
        postJson(base, new DashboardLinkRequest(api, staging, null, null, "x", "https://g.example.com", null, null))
                .andExpect(status().isBadRequest());
        postJson(base, new DashboardLinkRequest(api, prod, 999L, null, "x", "https://g.example.com", null, null))
                .andExpect(status().isBadRequest());
        postJson(base, new DashboardLinkRequest(api, prod, null, 999L, "x", "https://g.example.com", null, null))
                .andExpect(status().isBadRequest());
        postJson(base, new DashboardLinkRequest(api, prod, null, null, " ", "https://g.example.com", null, null))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldRejectDuplicateLinkForSameSystemEnvironmentAndUrl() throws Exception {
        long id = dashboardLink(productId, api, prod, null, "A", "https://g.example.com/d/1");
        postJson(base, new DashboardLinkRequest(api, prod, null, null, "B", "https://g.example.com/d/1", null, null))
                .andExpect(status().isConflict());
        mvc.perform(get(base + "/" + id)).andExpect(status().isOk());
    }

    @Test
    void shouldTagLinkToWorkflowAndFilterByIt() throws Exception {
        long wf = workflowId(productId, workflow("Pay", api, List.of(api), List.of()));
        dashboardLink(productId, api, prod, wf, "Tagged", "https://g.example.com/d/1");
        dashboardLink(productId, api, prod, null, "Untagged", "https://g.example.com/d/2");
        mvc.perform(get(base)).andExpect(jsonPath("$", hasSize(2)));
        mvc.perform(get(base).param("workflowId", String.valueOf(wf))).andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].workflowName", is("Pay")));
        mvc.perform(get(base).param("environmentId", String.valueOf(staging))).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get(base).param("systemId", String.valueOf(api))).andExpect(jsonPath("$", hasSize(2)));
    }

    @Test
    void shouldEditAndRemoveLink() throws Exception {
        long id = dashboardLink(productId, api, prod, null, "Old", "https://g.example.com/d/1");
        putJson(base + "/" + id, new DashboardLinkRequest(api, prod, null, null, "New", "https://g.example.com/d/9",
                null, 5)).andExpect(status().isOk()).andExpect(jsonPath("$.name", is("New")))
                .andExpect(jsonPath("$.sortOrder", is(5)));
        mvc.perform(delete(base + "/" + id)).andExpect(status().isNoContent());
        mvc.perform(get(base + "/" + id)).andExpect(status().isNotFound());
    }

    @Test
    void shouldUntagLinksWhenTheirWorkflowIsDeleted() throws Exception {
        long wf = workflowId(productId, workflow("Pay", api, List.of(api), List.of()));
        long id = dashboardLink(productId, api, prod, wf, "Tagged", "https://g.example.com/d/1");
        mvc.perform(delete("/api/v1/products/" + productId + "/workflows/" + wf)).andExpect(status().isNoContent());
        mvc.perform(get(base + "/" + id)).andExpect(status().isOk()).andExpect(jsonPath("$.workflowId").doesNotExist());
    }

    @Test
    void shouldDeleteLinksWithTheirSystem() throws Exception {
        dashboardLink(productId, api, prod, null, "L", "https://g.example.com/d/1");
        mvc.perform(delete("/api/v1/products/" + productId + "/systems/" + api)).andExpect(status().isNoContent());
        mvc.perform(get(base)).andExpect(jsonPath("$", hasSize(0)));
    }

    private MockMultipartFile file(String name, String content) {
        return new MockMultipartFile("file", name, "text/plain", content.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void shouldValidateAndImportCsvReportingErrorsAndDuplicates() throws Exception {
        dashboardLink(productId, api, prod, null, "Existing", "https://g.example.com/d/1");
        String csv = "name,url,system,environment,tool,workflow,description\n"
                + "Fresh,https://g.example.com/d/2,Payment API,production,Grafana,,x\n"
                + "Existing,https://g.example.com/d/1,Payment API,production,,,\n"
                + "Bad Url,ftp://nope,Payment API,production,,,\n"
                + "No System,https://g.example.com/d/3,Ghost,production,,,\n"
                + "Wrong Env,https://g.example.com/d/4,Payment API,staging,,,\n"
                + "Fresh Again,https://g.example.com/d/2,Payment API,production,,,\n";
        mvc.perform(multipart(base + "/import/validate").file(file("l.csv", csv)))
                .andExpect(jsonPath("$.totalRows", is(6)))
                .andExpect(jsonPath("$.validRows", is(1)))
                .andExpect(jsonPath("$.duplicateRows", is(2)))
                .andExpect(jsonPath("$.errors", hasSize(3)));
        mvc.perform(get(base)).andExpect(jsonPath("$", hasSize(1)));
        mvc.perform(multipart(base + "/import").file(file("l.csv", csv)))
                .andExpect(jsonPath("$.imported", is(1))).andExpect(jsonPath("$.skipped", is(2)));
        mvc.perform(get(base)).andExpect(jsonPath("$", hasSize(2)));
    }

    @Test
    void shouldImportYamlAndUpdateExistingWhenAsked() throws Exception {
        dashboardLink(productId, api, prod, null, "Old name", "https://g.example.com/d/1");
        String yaml = "- name: New name\n  url: https://g.example.com/d/1\n  system: Payment API\n"
                + "  environment: production\n";
        mvc.perform(multipart(base + "/import").file(file("l.yaml", yaml)).param("duplicatePolicy", "update"))
                .andExpect(jsonPath("$.updated", is(1)));
        mvc.perform(get(base)).andExpect(jsonPath("$[0].name", is("New name")));
    }
}
