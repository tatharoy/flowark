package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowark.api.service.ConnectorResolver;
import com.flowark.model.agent.AgentCommon.Connector;
import com.flowark.model.agent.AgentEnums.Operation;
import com.flowark.model.agent.AgentEnums.Transport;
import com.flowark.model.settings.ConnectorRequest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** The connectors of a run: the saved ones first, the deployment properties only for a tool that has none. */
@TestPropertySource(properties = {"flowark.agent.connectors[0].tool=Dynatrace Logs", "flowark.agent.connectors[0].transport=cli",
        "flowark.agent.connectors[0].capabilities[0]=search_logs", "flowark.agent.connectors[0].secret-ref=env:FROM_PROPERTIES",
        "flowark.agent.connectors[1].tool=Dynatrace APM", "flowark.agent.connectors[1].transport=cli",
        "flowark.agent.connectors[1].capabilities[0]=get_trace", "flowark.agent.connectors[1].secret-ref=env:APM_PROPERTIES",
        "flowark.agent.connectors[2].tool=Not a tool of the product", "flowark.agent.connectors[2].transport=cli",
        "flowark.agent.connectors[2].capabilities[0]=search_logs", "flowark.agent.connectors[2].secret-ref=env:OTHER"})
class ConnectorResolverIT extends AbstractApiIT {

    @Autowired
    private ConnectorResolver resolver;

    private Connector of(List<Connector> list, String tool) {
        return list.stream().filter(c -> c.tool().equals(tool)).findFirst().orElseThrow();
    }

    @Test
    void shouldPreferTheSavedConnectorAndFallBackToThePropertiesForOtherTools() throws Exception {
        long productId = product("Flowark");
        long organizationId = json(mvc.perform(get("/api/v1/products/" + productId))).get("organizationId").asLong();
        long env = environment(productId, "production");
        long logs = tool(productId, "Dynatrace Logs", "dynatrace", env, "https://abc12345.apps.dynatrace.com/");
        tool(productId, "Dynatrace APM", "dynatrace", env, "https://abc12345.apps.dynatrace.com/");
        putJson("/api/v1/organizations/" + organizationId + "/connectors/" + logs, new ConnectorRequest(Transport.CLI,
                List.of(Operation.SEARCH_LOGS, Operation.RUN_PANEL_QUERY), 4, null, "0.40.0", null, "env:FROM_DATABASE"))
                .andExpect(status().isOk());

        List<Connector> connectors = resolver.forProduct(productId);

        Connector saved = of(connectors, "Dynatrace Logs");
        assertThat(saved.secretRef()).isEqualTo("env:FROM_DATABASE");
        assertThat(saved.vendor()).isEqualTo("dynatrace");
        assertThat(saved.capabilities()).containsExactly(Operation.SEARCH_LOGS, Operation.RUN_PANEL_QUERY);
        assertThat(saved.maxConcurrent()).isEqualTo(4);
        assertThat(connectors.stream().filter(c -> c.tool().equals("Dynatrace Logs"))).hasSize(1);
        Connector fallback = of(connectors, "Dynatrace APM");
        assertThat(fallback.secretRef()).isEqualTo("env:APM_PROPERTIES");
        assertThat(fallback.vendor()).as("the vendor still comes from the tool").isEqualTo("dynatrace");
        assertThat(connectors).extracting(Connector::tool).as("a property for a tool the product does not use")
                .doesNotContain("Not a tool of the product");
    }

    @Test
    void shouldIgnoreTheSavedConnectorOfAToolTheProductDoesNotUse() throws Exception {
        long productId = product("Flowark");
        long organizationId = json(mvc.perform(get("/api/v1/products/" + productId))).get("organizationId").asLong();
        long env = environment(productId, "production");
        tool(productId, "Dynatrace Logs", "dynatrace", env, "https://abc12345.apps.dynatrace.com/");
        long unused = tool(productId, "Elastic", "elastic", env, "https://kibana.example.com/");
        putJson("/api/v1/organizations/" + organizationId + "/connectors/" + unused, new ConnectorRequest(Transport.CLI,
                List.of(Operation.SEARCH_LOGS), null, null, null, null, "env:ELASTIC")).andExpect(status().isOk());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .delete("/api/v1/products/" + productId + "/tools/" + unused)).andExpect(status().isNoContent());

        assertThat(resolver.forProduct(productId)).extracting(Connector::tool).doesNotContain("Elastic");
    }
}
