package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowark.model.agent.AgentEnums.Operation;
import com.flowark.model.agent.AgentEnums.Transport;
import com.flowark.model.settings.ConnectorRequest;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Without an agent service address, "Test read" says so instead of failing. */
class ConnectorNotConfiguredIT extends AbstractApiIT {

    @Test
    void shouldSayTheAgentServiceIsNotSetUpInsteadOfFailing() throws Exception {
        long productId = product("Flowark");
        long organizationId = json(mvc.perform(get("/api/v1/products/" + productId))).get("organizationId").asLong();
        long env = environment(productId, "production");
        long tool = tool(productId, "Dynatrace Logs", "dynatrace", env, "https://abc12345.apps.dynatrace.com/");
        String base = "/api/v1/organizations/" + organizationId + "/connectors/" + tool;
        putJson(base, new ConnectorRequest(Transport.CLI, List.of(Operation.SEARCH_LOGS), null, null, null, null, "env:A"))
                .andExpect(status().isOk());
        JsonNode result = json(mvc.perform(post(base + "/test")).andExpect(status().isOk()));
        assertThat(result.get("ok").asBoolean()).isFalse();
        assertThat(result.get("message").asText()).contains("not set up");
    }
}
