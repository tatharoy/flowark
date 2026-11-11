package com.flowark.api;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.Dashboard;
import com.flowark.model.system.SystemRequest;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

class SystemIT extends AbstractApiIT {

    private long productId;
    private long prod;
    private long staging;
    private long toolId;
    private long aks;
    private long prodOnly;
    private String base;

    @BeforeEach
    void setUp() throws Exception {
        productId = product("Flowark");
        prod = environment(productId, "production");
        staging = environment(productId, "staging");
        toolId = tool(productId, "Splunk", "splunk", prod, "https://splunk.example.com");
        aks = platform(productId, "AKS", prod, staging);
        prodOnly = platform(productId, "Prod only", prod);
        base = "/api/v1/products/" + productId + "/systems";
    }

    private SystemRequest request(String name, String type) {
        return new SystemRequest(name, "desc", aks, type, List.of(new AttributeEntry(null, toolId, null,
                List.of(field("kubernetes.namespace", "payments")))),
                List.of(new Dashboard("Latency", "https://grafana.example.com/d/lat", null, null, null, prod, null,
                        null, null)),
                Map.of("owner", "payments", "language", "Java", "identifierField", "orderId"));
    }

    @Test
    void shouldCreateSystemWithAllFields() throws Exception {
        postJson(base, request("Payment Service", "application"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name", is("Payment Service")))
                .andExpect(jsonPath("$.type", is("application")))
                .andExpect(jsonPath("$.platformName", is("AKS")))
                .andExpect(jsonPath("$.attributes[0].toolId", is((int) toolId)))
                .andExpect(jsonPath("$.attributes[0].fields[0].name", is("kubernetes.namespace")))
                .andExpect(jsonPath("$.dashboards[0].environmentId", is((int) prod)))
                .andExpect(jsonPath("$.metadata.owner", is("payments")))
                .andExpect(jsonPath("$.environmentIds", hasSize(2)));
    }

    @Test
    void shouldResolveToolAndEnvironmentNamesToIds() throws Exception {
        SystemRequest named = new SystemRequest("By Name", null, aks, "application",
                List.of(new AttributeEntry(null, null, "splunk", List.of())),
                List.of(new Dashboard("D", "https://x.example.com", null, null, "Splunk", null, "staging", null,
                        null)), null);
        postJson(base, named).andExpect(status().isCreated())
                .andExpect(jsonPath("$.attributes[0].toolId", is((int) toolId)))
                .andExpect(jsonPath("$.attributes[0].tool").doesNotExist())
                .andExpect(jsonPath("$.dashboards[0].toolId", is((int) toolId)))
                .andExpect(jsonPath("$.dashboards[0].environmentId", is((int) staging)));
    }

    @Test
    void shouldRejectMissingRequiredFields() throws Exception {
        postJson(base, new SystemRequest("", null, null, "", null, null, null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details[*].field", hasItems("name", "type", "platformId")));
    }

    @Test
    void shouldRejectUppercaseOrInvalidTypes() throws Exception {
        postJson(base, request("Api", "Application")).andExpect(status().isBadRequest());
        postJson(base, request("Api", "has space")).andExpect(status().isBadRequest());
    }

    @Test
    void shouldRejectDuplicateSystemName() throws Exception {
        postJson(base, request("Api", "application")).andExpect(status().isCreated());
        postJson(base, request("api", "database")).andExpect(status().isConflict());
    }

    @Test
    void shouldRejectPlatformOrToolFromAnotherProduct() throws Exception {
        long other = product("Other");
        long otherEnv = environment(other, "production");
        long otherPlatform = platform(other, "Their platform", otherEnv);
        postJson(base, systemRequest("Api", otherPlatform, "application", null)).andExpect(status().isBadRequest());
        postJson(base, systemRequest("Api", aks, "application", 9999L)).andExpect(status().isBadRequest());
    }

    @Test
    void shouldRejectAnAttributeEntryWithNeitherFieldsNorTool() throws Exception {
        SystemRequest empty = new SystemRequest("Api", null, aks, "application",
                List.of(new AttributeEntry(null, null, null, List.of())), null, null);
        postJson(base, empty).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("at least one field or a tool")));
    }

    @Test
    void shouldRejectAnEntryTypeThatDiffersFromTheToolCategory() throws Exception {
        SystemRequest wrong = new SystemRequest("Api", null, aks, "application",
                List.of(new AttributeEntry(com.flowark.model.enums.ToolCategory.APM, toolId, null, List.of())), null,
                null);
        postJson(base, wrong).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("is logging")));
    }

    @Test
    void shouldRejectARegionOnAnEnvironmentThatIsNotMultiRegion() throws Exception {
        SystemRequest regional = new SystemRequest("Api", null, aks, "application",
                List.of(new AttributeEntry(null, toolId, null, List.of(new com.flowark.model.context.AttributeField(
                        null, prod, "eastus", "cluster", "c1")))), null, null);
        postJson(base, regional).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("not multi-region")));
    }

    @Test
    void shouldSearchCaseInsensitivelyWithPartialNamesAndCombinedFilters() throws Exception {
        system(productId, "Payment Gateway", "application", null, aks);
        system(productId, "Payments DB", "database", null, aks);
        system(productId, "Orders DB", "database", null, prodOnly);
        mvc.perform(get(base).param("q", "PAYM")).andExpect(jsonPath("$.totalElements", is(2)));
        mvc.perform(get(base).param("type", "database")).andExpect(jsonPath("$.totalElements", is(2)));
        mvc.perform(get(base).param("type", "database").param("platformId", String.valueOf(prodOnly)))
                .andExpect(jsonPath("$.totalElements", is(1)))
                .andExpect(jsonPath("$.content[0].name", is("Orders DB")));
        mvc.perform(get(base).param("environmentId", String.valueOf(staging)))
                .andExpect(jsonPath("$.totalElements", is(2)));
        mvc.perform(get(base)).andExpect(jsonPath("$.totalElements", is(3)));
        mvc.perform(get(base).param("q", "100%")).andExpect(jsonPath("$.totalElements", is(0)));
        mvc.perform(get(base).param("q", "_")).andExpect(jsonPath("$.totalElements", is(0)));
    }

    @Test
    void shouldFilterSystemsByTeamExactlyAndCaseInsensitively() throws Exception {
        postJson(base, request("Payment Service", "application")).andExpect(status().isCreated());
        postJson(base, new SystemRequest("Ledger", null, aks, "application", null, null,
                Map.of("owner", "Finance Core"))).andExpect(status().isCreated());
        system(productId, "No Team", "database", null, aks);
        mvc.perform(get(base).param("team", "payments"))
                .andExpect(jsonPath("$.totalElements", is(1)))
                .andExpect(jsonPath("$.content[0].name", is("Payment Service")));
        mvc.perform(get(base).param("team", "finance CORE"))
                .andExpect(jsonPath("$.totalElements", is(1)))
                .andExpect(jsonPath("$.content[0].name", is("Ledger")));
        mvc.perform(get(base).param("team", "pay")).andExpect(jsonPath("$.totalElements", is(0)));
        mvc.perform(get(base).param("team", "payments").param("type", "database"))
                .andExpect(jsonPath("$.totalElements", is(0)));
        mvc.perform(get(base).param("team", "%")).andExpect(jsonPath("$.totalElements", is(0)));
        mvc.perform(get(base)).andExpect(jsonPath("$.totalElements", is(3)));
    }

    @Test
    void shouldTreatAPlatformWithoutEnvironmentsAsAvailableEverywhere() throws Exception {
        long everywhere = platform(productId, "Everywhere");
        long sys = system(productId, "Anywhere", "application", null, everywhere);
        mvc.perform(get(base + "/" + sys)).andExpect(jsonPath("$.environmentIds", hasSize(2)));
        mvc.perform(get(base).param("environmentId", String.valueOf(staging)))
                .andExpect(jsonPath("$.totalElements", is(1)));
    }

    @Test
    void shouldPaginateAndRejectUnknownSort() throws Exception {
        for (int i = 0; i < 3; i++) {
            system(productId, "S" + i, "other", null, aks);
        }
        mvc.perform(get(base).param("size", "2").param("page", "1"))
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.totalPages", is(2)));
        mvc.perform(get(base).param("sort", "doesNotExist,asc")).andExpect(status().isBadRequest());
    }

    @Test
    void shouldUpdateSystemAndReflectInWorkflows() throws Exception {
        long api = system(productId, "Api", "application", null, aks);
        long db = system(productId, "Db", "database", null, aks);
        long wf = workflowId(productId, workflow("Flow", api, List.of(api, db), List.of(connection(api, db, true))));
        putJson(base + "/" + api, request("Api Renamed", "application")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/products/" + productId + "/workflows/" + wf))
                .andExpect(jsonPath("$.entrySystemName", is("Api Renamed")))
                .andExpect(jsonPath("$.connections[0].fromSystemName", is("Api Renamed")));
    }

    @Test
    void shouldBlockDeleteWhenInWorkflowNamingTheWorkflows() throws Exception {
        long api = system(productId, "Api", "application", null, aks);
        workflowId(productId, workflow("Create Payment", api, List.of(api), List.of()));
        mvc.perform(delete(base + "/" + api))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message", containsString("Create Payment")))
                .andExpect(jsonPath("$.details[0].message", is("Create Payment")));
    }

    @Test
    void shouldDeleteUnlinkedSystem() throws Exception {
        long api = system(productId, "Api", "application", null, aks);
        mvc.perform(delete(base + "/" + api)).andExpect(status().isNoContent());
        mvc.perform(get(base + "/" + api)).andExpect(status().isNotFound());
    }

    private MockMultipartFile file(String name, String content) {
        return new MockMultipartFile("file", name, "text/plain", content.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void shouldValidateImportReportingErrorsAndDuplicates() throws Exception {
        system(productId, "Existing", "application", null, aks);
        String csv = "name,type,platform,tool,owner\n"
                + "New Api,application,AKS,Splunk,pay\n"
                + "Existing,database,AKS,,\n"
                + ",application,AKS,,\n"
                + "Bad Type,9lives,AKS,,\n"
                + "Bad Platform,database,moon,,\n"
                + "Bad Tool,database,AKS,Nope,\n"
                + "New Api,database,AKS,,\n";
        mvc.perform(multipart(base + "/import/validate").file(file("systems.csv", csv)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalRows", is(7)))
                .andExpect(jsonPath("$.validRows", is(1)))
                .andExpect(jsonPath("$.duplicateRows", is(2)))
                .andExpect(jsonPath("$.errors", hasSize(4)))
                .andExpect(jsonPath("$.errors[0].row", is(3)));
        mvc.perform(get(base)).andExpect(jsonPath("$.totalElements", is(1)));
    }

    @Test
    void shouldImportSkippingOrUpdatingDuplicates() throws Exception {
        system(productId, "Existing", "application", null, aks);
        String csv = "name,type,platform,owner\nNew Api,application,AKS,pay\nExisting,database,Prod only,ops\n";
        mvc.perform(multipart(base + "/import").file(file("s.csv", csv)))
                .andExpect(jsonPath("$.imported", is(1)))
                .andExpect(jsonPath("$.skipped", is(1)))
                .andExpect(jsonPath("$.updated", is(0)));
        mvc.perform(get(base).param("type", "database")).andExpect(jsonPath("$.totalElements", is(0)));

        mvc.perform(multipart(base + "/import").file(file("s.csv", csv)).param("duplicatePolicy", "update"))
                .andExpect(jsonPath("$.imported", is(0)))
                .andExpect(jsonPath("$.updated", is(2)));
        mvc.perform(get(base).param("type", "database")).andExpect(jsonPath("$.totalElements", is(1)));
    }

    @Test
    void shouldImportJsonMappingOlderTypeNamesToCategories() throws Exception {
        String json = "[{\"name\":\"J\",\"type\":\"message broker\",\"platform\":\"AKS\",\"team\":\"ops\"}]";
        mvc.perform(multipart(base + "/import").file(file("s.json", json)))
                .andExpect(jsonPath("$.imported", is(1)));
        mvc.perform(get(base).param("type", "messaging")).andExpect(jsonPath("$.totalElements", is(1)))
                .andExpect(jsonPath("$.content[0].metadata.owner", is("ops")))
                .andExpect(jsonPath("$.content[0].metadata.kind", is("message broker")));
        mvc.perform(multipart(base + "/import").file(file("s.exe", "x"))).andExpect(status().isBadRequest());
        mvc.perform(multipart(base + "/import").file(file("s.csv", "name\na")).param("duplicatePolicy", "merge"))
                .andExpect(status().isBadRequest());
    }
}
