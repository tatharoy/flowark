package com.flowark.api;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowark.model.enums.Boundary;
import com.flowark.model.enums.SystemType;
import com.flowark.model.enums.ToolVendor;
import com.flowark.model.system.ExternalInfo;
import com.flowark.model.system.SystemRequest;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

class SystemIT extends AbstractApiIT {

    private long productId;
    private long prod;
    private long staging;
    private long toolId;
    private String base;

    @BeforeEach
    void setUp() throws Exception {
        productId = product("Flowark");
        prod = environment(productId, "production");
        staging = environment(productId, "staging");
        toolId = tool(productId, "Splunk", ToolVendor.SPLUNK, prod, "https://splunk.example.com");
        base = "/api/v1/products/" + productId + "/systems";
    }

    private SystemRequest request(String name, SystemType type, Long... envs) {
        return new SystemRequest(name, "desc", type, "Spring Boot", "EKS", "payments", toolId, "payments-idx",
                "orderId", "https://git.example.com/x", "server", Map.of("region", "us-east-1"), null, null,
                Set.of(envs));
    }

    @Test
    void shouldCreateSystemWithAllFields() throws Exception {
        postJson(base, request("Payment Service", SystemType.MICROSERVICE, prod, staging))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name", is("Payment Service")))
                .andExpect(jsonPath("$.type", is("microservice")))
                .andExpect(jsonPath("$.toolName", is("Splunk")))
                .andExpect(jsonPath("$.environments", hasSize(2)))
                .andExpect(jsonPath("$.metadata.region", is("us-east-1")))
                .andExpect(jsonPath("$.boundary", is("internal")));
    }

    @Test
    void shouldRejectMissingRequiredFields() throws Exception {
        postJson(base, new SystemRequest("", null, null, null, null, null, null, null, null, null, null, null, null,
                null, Set.of()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details", hasSize(3)));
    }

    @Test
    void shouldRejectDuplicateSystemName() throws Exception {
        postJson(base, request("Api", SystemType.MICROSERVICE, prod)).andExpect(status().isCreated());
        postJson(base, request("api", SystemType.DATABASE, prod)).andExpect(status().isConflict());
    }

    @Test
    void shouldRejectEnvironmentOrToolFromAnotherProduct() throws Exception {
        long other = product("Other");
        long otherEnv = environment(other, "production");
        postJson(base, request("Api", SystemType.MICROSERVICE, otherEnv)).andExpect(status().isBadRequest());
        postJson("/api/v1/products/" + other + "/systems", request("Api", SystemType.MICROSERVICE, otherEnv))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldStoreExternalInfoOnlyForExternalSystems() throws Exception {
        ExternalInfo info = new ExternalInfo("Vendor Team", "oncall@vendor.com", "#vendor", null, "99.9", "Stripe", null);
        SystemRequest external = new SystemRequest("Stripe", null, SystemType.EXTERNAL_API, null, null, null, null,
                null, null, null, null, null, Boundary.EXTERNAL, info, Set.of(prod));
        postJson(base, external).andExpect(status().isCreated())
                .andExpect(jsonPath("$.externalInfo.vendorName", is("Stripe")));
        SystemRequest internal = new SystemRequest("Internal", null, SystemType.MICROSERVICE, null, null, null, null,
                null, null, null, null, null, Boundary.INTERNAL, info, Set.of(prod));
        postJson(base, internal).andExpect(status().isCreated()).andExpect(jsonPath("$.externalInfo").doesNotExist());
    }

    @Test
    void shouldSearchCaseInsensitivelyWithPartialNamesAndCombinedFilters() throws Exception {
        system(productId, "Payment Gateway", SystemType.API_GATEWAY, null, prod);
        system(productId, "Payments DB", SystemType.DATABASE, null, prod);
        system(productId, "Orders DB", SystemType.DATABASE, null, staging);
        mvc.perform(get(base).param("q", "PAYM")).andExpect(jsonPath("$.totalElements", is(2)));
        mvc.perform(get(base).param("type", "database")).andExpect(jsonPath("$.totalElements", is(2)));
        mvc.perform(get(base).param("type", "database").param("environmentId", String.valueOf(prod)))
                .andExpect(jsonPath("$.totalElements", is(1)))
                .andExpect(jsonPath("$.content[0].name", is("Payments DB")));
        mvc.perform(get(base)).andExpect(jsonPath("$.totalElements", is(3)));
        mvc.perform(get(base).param("q", "100%")).andExpect(jsonPath("$.totalElements", is(0)));
        mvc.perform(get(base).param("q", "_")).andExpect(jsonPath("$.totalElements", is(0)));
    }

    @Test
    void shouldPaginateAndRejectUnknownSortOrType() throws Exception {
        for (int i = 0; i < 3; i++) {
            system(productId, "S" + i, SystemType.CACHE, null, prod);
        }
        mvc.perform(get(base).param("size", "2").param("page", "1"))
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.totalPages", is(2)));
        mvc.perform(get(base).param("sort", "doesNotExist,asc")).andExpect(status().isBadRequest());
        mvc.perform(get(base).param("type", "bogus")).andExpect(status().isBadRequest());
    }

    @Test
    void shouldUpdateSystemAndReflectInWorkflows() throws Exception {
        long api = system(productId, "Api", SystemType.MICROSERVICE, null, prod);
        long db = system(productId, "Db", SystemType.DATABASE, null, prod);
        long wf = workflowId(productId, workflow("Flow", api, List.of(api, db), List.of(connection(api, db, true))));
        putJson(base + "/" + api, request("Api Renamed", SystemType.MICROSERVICE, prod)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/products/" + productId + "/workflows/" + wf))
                .andExpect(jsonPath("$.entrySystemName", is("Api Renamed")))
                .andExpect(jsonPath("$.connections[0].fromSystemName", is("Api Renamed")));
    }

    @Test
    void shouldBlockDeleteWhenInWorkflowNamingTheWorkflows() throws Exception {
        long api = system(productId, "Api", SystemType.MICROSERVICE, null, prod);
        workflowId(productId, workflow("Create Payment", api, List.of(api), List.of()));
        mvc.perform(delete(base + "/" + api))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message", containsString("Create Payment")))
                .andExpect(jsonPath("$.details[0].message", is("Create Payment")));
    }

    @Test
    void shouldDeleteUnlinkedSystem() throws Exception {
        long api = system(productId, "Api", SystemType.MICROSERVICE, null, prod);
        mvc.perform(delete(base + "/" + api)).andExpect(status().isNoContent());
        mvc.perform(get(base + "/" + api)).andExpect(status().isNotFound());
    }

    private MockMultipartFile file(String name, String content) {
        return new MockMultipartFile("file", name, "text/plain", content.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void shouldValidateImportReportingErrorsAndDuplicates() throws Exception {
        system(productId, "Existing", SystemType.MICROSERVICE, null, prod);
        String csv = "name,type,environments,tool,team\n"
                + "New Api,microservice,production;staging,Splunk,pay\n"
                + "Existing,database,production,,\n"
                + ",microservice,production,,\n"
                + "Bad Type,spaceship,production,,\n"
                + "Bad Env,database,moon,,\n"
                + "Bad Tool,database,production,Nope,\n"
                + "New Api,database,production,,\n";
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
        system(productId, "Existing", SystemType.MICROSERVICE, null, prod);
        String csv = "name,type,environments,team\nNew Api,microservice,production,pay\nExisting,database,staging,ops\n";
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
    void shouldImportJsonAndRejectUnsupportedFiles() throws Exception {
        String json = "[{\"name\":\"J\",\"type\":\"message broker\",\"environments\":[\"production\"]}]";
        mvc.perform(multipart(base + "/import").file(file("s.json", json)))
                .andExpect(jsonPath("$.imported", is(1)));
        mvc.perform(get(base).param("type", "message_broker")).andExpect(jsonPath("$.totalElements", is(1)));
        mvc.perform(multipart(base + "/import").file(file("s.exe", "x"))).andExpect(status().isBadRequest());
        mvc.perform(multipart(base + "/import").file(file("s.csv", "name\na")).param("duplicatePolicy", "merge"))
                .andExpect(status().isBadRequest());
    }
}
