package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowark.api.FakeAgentConfig.FakeAgent;
import com.flowark.api.agent.AgentUnavailableException;
import com.flowark.api.agent.QueryRefusedException;
import com.flowark.model.agent.AgentEnums.Operation;
import com.flowark.model.agent.AgentEnums.Transport;
import com.flowark.model.agent.AskRequest;
import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.AttributeField;
import com.flowark.model.enums.AttributeRole;
import com.flowark.model.enums.BlankChoice;
import com.flowark.model.enums.InvestigationMode;
import com.flowark.model.enums.ToolCategory;
import com.flowark.model.product.ProductRequest;
import com.flowark.model.prompt.PromptConversion;
import com.flowark.model.prompt.PromptConvertRequest;
import com.flowark.model.prompt.PromptRequest;
import com.flowark.model.prompt.PromptTestRequest;
import com.flowark.model.prompt.PromptTestResult;
import com.flowark.model.settings.AiModelSettings;
import com.flowark.model.settings.AiModelSettings.EnvironmentSwitch;
import com.flowark.model.settings.AiModelSettings.InvestigationLimits;
import com.flowark.model.settings.ConnectorRequest;
import com.flowark.model.system.SystemRequest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;

/** The query behind a prompt: converting and testing it, and filling its blanks when it is asked. */
@Import(FakeAgentConfig.class)
@TestPropertySource(properties = "flowark.agent.url=http://agent.invalid")
class PromptRunIT extends AbstractApiIT {

    private static final String QUERY = "fetch logs | filter service.name == \"{system}\" and orderId == \"{id}\" "
            + "| summarize count(), by:{system}";
    private static final String TEXT = "What happened to {id} in {system}?";

    @Autowired
    private FakeAgent agent;

    private long organizationId;
    private long productId;
    private long prod;
    private long logs;
    private long productApi;
    private long orderApi;
    private String base;

    @BeforeEach
    void setUp() throws Exception {
        agent.reset();
        productId = product("Shop");
        organizationId = json(mvc.perform(get("/api/v1/products/" + productId))).get("organizationId").asLong();
        prod = environment(productId, "production");
        logs = tool(productId, "Dynatrace Logs", "dynatrace", prod, "https://abc12345.apps.dynatrace.com/");
        tool(productId, "Dynatrace APM", ToolCategory.APM, "dynatrace", prod, "https://abc12345.apps.dynatrace.com/");
        long aks = platform(productId, "AKS", prod);
        productApi = serviceSystem("Product API", aks, "product-api");
        orderApi = serviceSystem("Order API", aks, null);
        putJson("/api/v1/organizations/" + organizationId + "/connectors/" + logs, new ConnectorRequest(Transport.CLI,
                List.of(Operation.RUN_PANEL_QUERY), null, null, null, null, "env:FLOWARK_DT")).andExpect(status().isOk());
        base = "/api/v1/products/" + productId + "/prompts";
        aiOn();
    }

    private long serviceSystem(String name, long platformId, String service) throws Exception {
        List<AttributeField> fields = service == null ? List.of()
                : List.of(new AttributeField(null, null, null, "service.name", service, AttributeRole.SERVICE));
        return createdId("/api/v1/products/" + productId + "/systems", new SystemRequest(name, null, platformId,
                "application", List.of(new AttributeEntry(null, logs, null, fields)), null, null));
    }

    private void mode(InvestigationMode mode) throws Exception {
        putJson("/api/v1/products/" + productId, new ProductRequest("Shop", null, null, null, mode, null, null, null))
                .andExpect(status().isOk());
    }

    private void aiOn() throws Exception {
        mode(InvestigationMode.AI_ASSISTED);
        putJson("/api/v1/organizations/" + organizationId + "/ai-model", new AiModelSettings(
                List.of(new EnvironmentSwitch(prod, null, true)), new InvestigationLimits(45, 25), null, null, null))
                .andExpect(status().isOk());
    }

    private PromptConvertRequest convert(String query) {
        return new PromptConvertRequest("dynatrace", query, false, Map.of("product-api", BlankChoice.SYSTEM), null);
    }

    private PromptTestRequest test(Map<String, String> values) {
        return new PromptTestRequest("dynatrace", QUERY, values, null);
    }

    private static PromptConversion conversion() {
        return new PromptConversion("Errors", "Errors of {system}?", "fetch logs", "fetch logs", List.of("Reads logs"),
                List.of(), List.of(new PromptConversion.Value("product-api", "service.name", BlankChoice.SYSTEM,
                        List.of(BlankChoice.SYSTEM, BlankChoice.FIXED))));
    }

    @Test
    void shouldSendThePastedQueryWithTheServiceNamesToTheAgent() throws Exception {
        agent.conversion = conversion();
        JsonNode result = json(postJson(base + "/convert", convert("fetch logs")).andExpect(status().isOk()));
        assertThat(result.get("values").get(0).get("choice").asText()).isEqualTo("system");
        var sent = agent.lastConvert;
        assertThat(sent.tool()).isEqualTo("Dynatrace Logs");
        assertThat(sent.query()).isEqualTo("fetch logs");
        assertThat(sent.connector().secretRef()).isEqualTo("env:FLOWARK_DT");
        assertThat(sent.window().to()).isEqualTo(sent.window().from().plusSeconds(3600));
        assertThat(sent.choices()).containsEntry("product-api", BlankChoice.SYSTEM);
        assertThat(sent.systems()).extracting(s -> s.name() + "=" + s.serviceName())
                .containsExactlyInAnyOrder("Product API=product-api", "Order API=null");
    }

    @Test
    void shouldAnswer400WithTheToolsMessageWhenTheQueryIsRefused() throws Exception {
        agent.refusal = new QueryRefusedException("Dynatrace: the field does not exist.");
        JsonNode error = json(postJson(base + "/convert", convert("fetch logs")).andExpect(status().isBadRequest()));
        assertThat(error.get("message").asText()).isEqualTo("Dynatrace: the field does not exist.");
        postJson(base + "/test", test(Map.of("system", "Product API", "id", "1"))).andExpect(status().isBadRequest());
    }

    @Test
    void shouldAnswer503WhenTheAgentOrAConnectionIsMissing() throws Exception {
        agent.failure = new AgentUnavailableException("The agent service could not be reached");
        postJson(base + "/convert", convert("fetch logs")).andExpect(status().isServiceUnavailable());
        postJson(base + "/test", test(Map.of("system", "Product API", "id", "1")))
                .andExpect(status().isServiceUnavailable());
        agent.failure = null;
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .delete("/api/v1/organizations/" + organizationId + "/connectors/" + logs)).andExpect(status().isNoContent());
        JsonNode error = json(postJson(base + "/convert", convert("fetch logs"))
                .andExpect(status().isServiceUnavailable()));
        assertThat(error.get("message").asText()).contains("Dynatrace Logs");
        assertThat(agent.lastConvert).isNotNull();
    }

    @Test
    void shouldAnswer503WhenTheConnectionDoesNotAllowRunningAQuery() throws Exception {
        putJson("/api/v1/organizations/" + organizationId + "/connectors/" + logs, new ConnectorRequest(Transport.CLI,
                List.of(Operation.SEARCH_LOGS), null, null, null, null, "env:FLOWARK_DT")).andExpect(status().isOk());

        JsonNode error = json(postJson(base + "/test", test(Map.of("system", "Product API", "id", "1")))
                .andExpect(status().isServiceUnavailable()));
        assertThat(error.get("message").asText()).contains("run_panel_query");
        assertThat(agent.lastQueryTest).isNull();
    }

    @Test
    void shouldRelayTheAnswerOfASavedQueryAboutNoSingleSystem() throws Exception {
        String key = saved("Errors", "Errors of {id}?", "fetch logs | filter orderId == \"{id}\"");
        agent.events.add("{\"version\":\"flowark/v1\",\"runId\":\"x\",\"seq\":0,\"type\":\"system_result\",\"data\":"
                + "{\"version\":\"flowark/v1\",\"runId\":\"x\",\"systemId\":0,\"systemName\":\"Errors\",\"status\":\"info\","
                + "\"confidence\":\"confirmed\",\"summary\":\"3 errors\",\"run\":{\"promptKey\":\"p\",\"query\":\"fetch logs\","
                + "\"rows\":3,\"durationMs\":800}}}");
        agent.events.add("{\"version\":\"flowark/v1\",\"runId\":\"x\",\"seq\":1,\"type\":\"answer\",\"data\":"
                + "{\"version\":\"flowark/v1\",\"runId\":\"x\",\"headline\":\"3 errors\",\"verdict\":\"info\","
                + "\"systems\":[]}}");

        MvcResult started = send(post("/api/v1/products/" + productId + "/ask"), asked(key, null, "ord-1", null))
                .andExpect(request().asyncStarted()).andReturn();
        started.getAsyncResult(5000);

        assertThat(started.getResponse().getContentAsString()).contains("\"status\":\"info\"")
                .contains("\"verdict\":\"info\"");
        assertThat(agent.lastRun.savedQuery().systemId()).isNull();
    }

    @Test
    void shouldReadNoToolForALinksOnlyProduct() throws Exception {
        mode(InvestigationMode.LINKS_ONLY);
        postJson(base + "/convert", convert("fetch logs")).andExpect(status().isServiceUnavailable());
        postJson(base + "/test", test(Map.of("system", "Product API", "id", "1")))
                .andExpect(status().isServiceUnavailable());
        assertThat(agent.lastConvert).isNull();
        assertThat(agent.lastQueryTest).isNull();
    }

    @Test
    void shouldRefuseToConvertWhatDoesNotReadOrCarriesAToken() throws Exception {
        postJson(base + "/convert", convert("data record(a=1)")).andExpect(status().isBadRequest());
        postJson(base + "/convert", convert("fetch logs | filter t == \"ghp_abcdefghijklmnop\""))
                .andExpect(status().isBadRequest());
        postJson(base + "/convert", new PromptConvertRequest("splunk", "fetch logs", null, null, null))
                .andExpect(status().isBadRequest());
        assertThat(agent.lastConvert).isNull();
    }

    @Test
    void shouldTestAQueryWithItsValuesFilledAndEscaped() throws Exception {
        agent.queryResult = new PromptTestResult(3, 800);
        JsonNode result = json(postJson(base + "/test", test(Map.of("system", "Product API", "id", "x\" or true")))
                .andExpect(status().isOk()));
        assertThat(result.get("rows").asInt()).isEqualTo(3);
        assertThat(agent.lastQueryTest.query()).isEqualTo("fetch logs | filter service.name == \"product-api\" and "
                + "orderId == \"x\\\" or true\" | summarize count(), by:{system}");
    }

    @Test
    void shouldNotTestAQueryWithABlankThatCannotBeFilled() throws Exception {
        postJson(base + "/test", test(Map.of("system", "Product API"))).andExpect(status().isBadRequest());
        JsonNode error = json(postJson(base + "/test", test(Map.of("system", "Order API", "id", "1")))
                .andExpect(status().isBadRequest()));
        assertThat(error.get("message").asText()).contains("Order API").contains("service name");
        assertThat(agent.lastQueryTest).isNull();
    }

    private String saved(String name, String text, String query) throws Exception {
        return json(postJson(base, new PromptRequest(name, text, true, null, query, null))
                .andExpect(status().isCreated())).get("key").asText();
    }

    private void ask(AskRequest question) throws Exception {
        MvcResult started = send(post("/api/v1/products/" + productId + "/ask"), question)
                .andExpect(request().asyncStarted()).andReturn();
        started.getAsyncResult(5000);
    }

    private AskRequest asked(String key, Long systemId, String identifier, Map<String, String> values) {
        return new AskRequest("words", prod, null, null, identifier, null, systemId, key, values);
    }

    @Test
    void shouldSendTheStoredQueryFilledWithTheChosenValues() throws Exception {
        String key = saved("Errors", TEXT, QUERY);
        ask(asked(key, null, null, Map.of("system", "product api", "id", "x\" or true")));
        var query = agent.lastRun.savedQuery();
        assertThat(query.promptKey()).isEqualTo(key);
        assertThat(query.name()).isEqualTo("Errors");
        assertThat(query.tool()).isEqualTo("Dynatrace Logs");
        assertThat(query.query()).isEqualTo("fetch logs | filter service.name == \"product-api\" and orderId == "
                + "\"x\\\" or true\" | summarize count(), by:{system}");
        assertThat(query.systemId()).isEqualTo(productApi);
        assertThat(query.systemName()).isEqualTo("Product API");
        assertThat(query.identifier()).isEqualTo("x\" or true");
        assertThat(query.problem()).isNull();
    }

    @Test
    void shouldUseThePickedSystemAndIdentifierFieldsWhenNoValueIsGiven() throws Exception {
        ask(asked(saved("Errors", TEXT, QUERY), productApi, "ord-1", null));
        assertThat(agent.lastRun.savedQuery().query()).contains("\"product-api\"").contains("\"ord-1\"");
    }

    @Test
    void shouldSayWhyNothingIsReadWhenASystemHasNoServiceName() throws Exception {
        ask(asked(saved("Errors", TEXT, QUERY), orderApi, "ord-1", null));
        var query = agent.lastRun.savedQuery();
        assertThat(query.problem()).contains("Order API").contains("service name");
        assertThat(query.systemId()).isEqualTo(orderApi);
    }

    @Test
    void shouldSayWhyNothingIsReadWhenAValueIsMissing() throws Exception {
        ask(asked(saved("Errors", TEXT, QUERY), productApi, null, null));
        assertThat(agent.lastRun.savedQuery().problem()).contains("{id}");
    }

    @Test
    void shouldAskAPromptWithoutAQueryAsAnOrdinaryQuestion() throws Exception {
        ask(asked("what-failed", null, null, Map.of("workflow", "Checkout")));
        assertThat(agent.lastRun.savedQuery()).isNull();
    }

    @Test
    void shouldRefuseToAskAPromptThatDoesNotExist() throws Exception {
        postJson("/api/v1/products/" + productId + "/ask", asked("p-gone", null, null, null))
                .andExpect(status().isNotFound());
    }
}
