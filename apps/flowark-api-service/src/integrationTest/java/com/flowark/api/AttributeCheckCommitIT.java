package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowark.model.attributes.AttributeCheckRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The check answers 200 with a message for a system that is not deployed in the environment. The other check tests run inside
 * the test's own transaction, where a transaction that was marked rollback-only by the inner 400 never has to commit; this one
 * runs the way production does, with no surrounding transaction, so that a rollback-only mark would show as a 500.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class AttributeCheckCommitIT extends AbstractApiIT {

    private long productId;
    private long organizationId;
    private long prod;
    private long test;
    private long logs;

    /** What this test commits is removed again: other tests expect a database with at most one organization of their own. */
    @AfterEach
    void cleanUp() throws Exception {
        if (productId == 0) {
            return;
        }
        for (JsonNode s : json(mvc.perform(get("/api/v1/products/" + productId + "/systems?size=200"))).get("content")) {
            mvc.perform(delete("/api/v1/products/" + productId + "/systems/" + s.get("id").asLong()));
        }
        mvc.perform(delete("/api/v1/products/" + productId));
        mvc.perform(delete("/api/v1/organizations/" + organizationId + "/tools/" + logs));
        mvc.perform(delete("/api/v1/organizations/" + organizationId + "/environments/" + test));
        mvc.perform(delete("/api/v1/organizations/" + organizationId + "/environments/" + prod));
        mvc.perform(delete("/api/v1/organizations/" + organizationId)).andExpect(status().isNoContent());
    }

    @Test
    void shouldAnswerWithAMessageNotAnErrorForASystemThatIsNotDeployedInTheEnvironment() throws Exception {
        productId = product("Commit check");
        organizationId = json(mvc.perform(get("/api/v1/products/" + productId))).get("organizationId").asLong();
        prod = environment(productId, "production");
        test = environment(productId, "test");
        logs = tool(productId, "Dynatrace", "dynatrace", prod, "https://abc12345.apps.dynatrace.com/");
        long aks = platform(productId, "AKS", prod);
        long api = system(productId, "Payment API", "application", logs, aks);
        JsonNode result = json(postJson("/api/v1/products/" + productId + "/systems/" + api + "/attributes/check",
                new AttributeCheckRequest(test, null, null)).andExpect(status().isOk()));
        assertThat(result.get("checks")).isEmpty();
        assertThat(result.get("message").asText()).contains("not available in environment");
        assertThat(result.get("systemName").asText()).isEqualTo("Payment API");
    }
}
