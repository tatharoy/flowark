package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowark.model.enums.SystemType;
import com.flowark.model.product.ProductRequest;
import com.flowark.model.workflow.WorkflowImportRequest;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;

class HardeningIT extends AbstractApiIT {

    @Test
    void shouldSendSecurityHeadersAndNeverCacheApiResponses() throws Exception {
        mvc.perform(get("/api/v1/products"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(get("/actuator/health")).andExpect(header().string("X-Content-Type-Options", "nosniff"));
    }

    @Test
    void shouldOnlyExposeHealthAndInfoActuatorEndpoints() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/actuator/metrics")).andExpect(status().isNotFound());
        mvc.perform(get("/actuator/env")).andExpect(status().isNotFound());
        mvc.perform(get("/actuator/health")).andExpect(jsonPath("$.components").doesNotExist());
    }

    @Test
    void shouldRejectSortingOnNonWhitelistedProperties() throws Exception {
        long productId = product("P");
        mvc.perform(get("/api/v1/products").param("sort", "setupState,asc")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/products/" + productId + "/systems").param("sort", "environments"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/products/" + productId + "/workflows").param("sort", "topology"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/products/" + productId + "/systems").param("sort", "name,desc"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/products/" + productId + "/systems").param("size", "5000"))
                .andExpect(jsonPath("$.size", is(200)));
    }

    @Test
    void shouldTreatSearchInputAsDataNotQuerySyntax() throws Exception {
        long productId = product("P");
        long env = environment(productId, "production");
        system(productId, "Payments", SystemType.MICROSERVICE, null, env);
        mvc.perform(get("/api/v1/products/" + productId + "/systems").param("q", "' OR '1'='1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements", is(0)));
        mvc.perform(get("/api/v1/products/" + productId + "/systems").param("q", "%"))
                .andExpect(jsonPath("$.totalElements", is(0)));
    }

    @Test
    void shouldHideInternalsInErrorResponses() throws Exception {
        mvc.perform(post("/api/v1/products").contentType(MediaType.APPLICATION_JSON).content("{broken"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", not(containsString("Jackson"))))
                .andExpect(jsonPath("$.message", not(containsString("com.flowark"))));
        mvc.perform(post("/api/v1/products").contentType(MediaType.TEXT_PLAIN).content("x"))
                .andExpect(status().isUnsupportedMediaType());
        mvc.perform(get("/api/v1/nothing-here")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status", is(404)));
        mvc.perform(get("/api/v1/products/abc")).andExpect(status().isBadRequest());
    }

    @Test
    void shouldReportOverlongImportedValuesAsRowErrors() throws Exception {
        long productId = product("P");
        long env = environment(productId, "production");
        String csv = "name,type,environments\n" + "x".repeat(300) + ",microservice,production\nOk,database,production\n";
        MockMultipartFile file = new MockMultipartFile("file", "s.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));
        mvc.perform(multipart("/api/v1/products/" + productId + "/systems/import/validate").file(file))
                .andExpect(jsonPath("$.validRows", is(1))).andExpect(jsonPath("$.errors", hasSize(1)))
                .andExpect(jsonPath("$.errors[0].message", containsString("name")));
        mvc.perform(multipart("/api/v1/products/" + productId + "/systems/import").file(file))
                .andExpect(status().isOk()).andExpect(jsonPath("$.imported", is(1)));
        assertThat(env).isPositive();
    }

    @Test
    void shouldFlagOverlongImportedWorkflowNames() throws Exception {
        long productId = product("P");
        long env = environment(productId, "production");
        system(productId, "Api", SystemType.MICROSERVICE, null, env);
        String json = "[{\"name\":\"" + "w".repeat(300) + "\",\"entryPoint\":{\"system\":\"Api\",\"method\":\"GET\","
                + "\"endpoint\":\"/x\"},\"systems\":[\"Api\"]}]";
        postJson("/api/v1/products/" + productId + "/workflows/import", new WorkflowImportRequest(json, null))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.created", hasSize(0)))
                .andExpect(jsonPath("$.rejected", hasSize(1)));
    }

    @Test
    void shouldClearTheProductDefaultEnvironmentWhenItIsDeleted() throws Exception {
        long productId = product("P");
        long env = environment(productId, "production");
        putJson("/api/v1/products/" + productId, new ProductRequest("P", null, env, null)).andExpect(status().isOk())
                .andExpect(jsonPath("$.defaultEnvironmentId", is((int) env)));
        mvc.perform(delete("/api/v1/products/" + productId + "/environments/" + env)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/products/" + productId)).andExpect(jsonPath("$.defaultEnvironmentId").doesNotExist());
    }

    @Test
    void shouldRejectProductDefaultsFromAnotherProduct() throws Exception {
        long first = product("First");
        long second = product("Second");
        long foreignEnv = environment(second, "production");
        putJson("/api/v1/products/" + first, new ProductRequest("First", null, foreignEnv, null))
                .andExpect(status().isBadRequest());
        putJson("/api/v1/products/" + first, new ProductRequest("First", null, null, 12345L))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldBlockDeletingAProductThatStillHasSystems() throws Exception {
        long productId = product("P");
        long env = environment(productId, "production");
        long sys = system(productId, "Api", SystemType.MICROSERVICE, null, env);
        mvc.perform(delete("/api/v1/products/" + productId)).andExpect(status().isConflict());
        mvc.perform(delete("/api/v1/products/" + productId + "/systems/" + sys)).andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/products/" + productId)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/products/" + productId)).andExpect(status().isNotFound());
    }
}
