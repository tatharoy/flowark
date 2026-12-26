package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowark.api.FakeAgentConfig.FakeAgent;
import com.flowark.api.agent.AgentUnavailableException;
import com.flowark.model.agent.AgentCommon.Tokens;
import com.flowark.model.agent.AgentMessages.AgentUsage;
import com.flowark.model.agent.AgentMessages.Cost;
import com.flowark.model.agent.AgentMessages.Usage;
import com.flowark.model.agent.AttributesAssistMessages.AssistChange;
import com.flowark.model.agent.AttributesAssistMessages.AssistError;
import com.flowark.model.agent.AttributesAssistMessages.AssistProposal;
import com.flowark.model.agent.AttributesAssistMessages.AttributesAssistRequest;
import com.flowark.model.agent.AttributesAssistMessages.AttributesAssistTurn;
import com.flowark.model.attributes.AssistExchange;
import com.flowark.model.attributes.AssistQuestion;
import com.flowark.model.attributes.AttributeAssistRequest;
import com.flowark.model.enums.InvestigationMode;
import com.flowark.model.product.ProductRequest;
import com.flowark.model.settings.AiModelSettings;
import com.flowark.model.settings.AiModelSettings.EnvironmentSwitch;
import com.flowark.model.settings.AiModelSettings.InvestigationLimits;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

/** Attributes &amp; Tools, the attributes assistant: one pasted line, a question or a proposal, gated like Ask. */
@Import(FakeAgentConfig.class)
@TestPropertySource(properties = "flowark.agent.url=http://agent.invalid")
class AttributeAssistIT extends AbstractApiIT {

    private static final String SAMPLE = "service=payment-api env=production kube_cluster_name=prod_aks kube_namespace=payments";

    @Autowired
    private FakeAgent agent;

    private long organizationId;
    private long productId;
    private long prod;
    private long test;
    private long splunk;
    private long aks;
    private long api;
    private long orders;

    @BeforeEach
    void setUp() throws Exception {
        agent.reset();
        productId = product("Flowark");
        organizationId = json(mvc.perform(get("/api/v1/products/" + productId))).get("organizationId").asLong();
        prod = environment(productId, "production");
        test = environment(productId, "test");
        splunk = tool(productId, "Splunk", "splunk", prod, "https://splunk.example.com/");
        aks = platform(productId, "AKS payments", prod, test);
        api = system(productId, "payment-api", "application", splunk, aks);
        orders = system(productId, "order-api", "application", splunk, aks);
    }

    private void aiOn(BigDecimal cap) throws Exception {
        putJson("/api/v1/organizations/" + organizationId + "/ai-model", new AiModelSettings(
                List.of(new EnvironmentSwitch(prod, null, true)), new InvestigationLimits(45, 25), cap, null, null))
                .andExpect(status().isOk());
    }

    private JsonNode ask(AttributeAssistRequest request) throws Exception {
        return json(postJson("/api/v1/products/" + productId + "/attributes/assist", request).andExpect(status().isOk()));
    }

    private AttributeAssistRequest sample(List<AssistExchange> history) {
        return new AttributeAssistRequest(SAMPLE, prod, api, splunk, history);
    }

    private static Usage usage(double cost) {
        return new Usage("flowark/v1", "attr-1", new Tokens(1200, 80),
                List.of(new AgentUsage("orchestrator", "claude-haiku-5-5", new Tokens(1200, 80))), 0,
                new Cost(cost, "USD", "price_list"));
    }

    @Test
    void shouldSendTheSampleTheProductAndWhatTheRulesReadAndRelayAQuestion() throws Exception {
        aiOn(null);
        agent.assistTurn = new AttributesAssistTurn("flowark/v1", "attr-1", List.of("kube_cluster_name is the cluster."),
                new AssistQuestion("What is the cluster in test?", List.of("test_aks", "Same everywhere"), true), null,
                usage(0.004), null);
        JsonNode result = ask(sample(null));
        assertThat(result.get("status").asText()).isEqualTo("question");
        assertThat(result.get("question").get("text").asText()).isEqualTo("What is the cluster in test?");
        assertThat(result.get("question").get("options")).hasSize(2);
        assertThat(result.get("understood").get(0).asText()).contains("cluster");
        assertThat(result.get("cost").asDouble()).isEqualTo(0.004);

        AttributesAssistRequest sent = agent.assists.get(0);
        assertThat(sent.sample()).isEqualTo(SAMPLE);
        assertThat(sent.sampleSystemId()).isEqualTo(api);
        assertThat(sent.sampleEnvironmentId()).isEqualTo(prod);
        assertThat(sent.environments()).extracting(e -> e.name()).contains("production", "test");
        assertThat(sent.platforms()).extracting(p -> p.name()).containsExactly("AKS payments");
        assertThat(sent.systems()).extracting(s -> s.name()).containsExactlyInAnyOrder("payment-api", "order-api");
        assertThat(sent.systems()).allMatch(s -> s.platformId() == aks);
        // the rule-based reading goes along: the cluster on the platform, the service on the system
        assertThat(sent.detected()).anySatisfy(d -> {
            assertThat(d.name()).isEqualTo("kube_cluster_name");
            assertThat(d.level()).isEqualTo("platform");
        });
        assertThat(sent.detected()).anySatisfy(d -> assertThat(d.level()).isEqualTo("system"));
    }

    @Test
    void shouldTurnAProposalIntoChangesReadyToSaveWithTheNamesAndDropAnythingOutsideTheProduct() throws Exception {
        aiOn(null);
        agent.assistTurn = new AttributesAssistTurn("flowark/v1", "attr-1", List.of("service is the system name."), null,
                new AssistProposal(List.of(
                        new AssistChange("platform", aks, "kube_cluster_name", "test_aks", "cluster", test, null),
                        new AssistChange("system", orders, "service", "order-api", "service", null, splunk),
                        new AssistChange("product", 999_999L, "index", "payments", "index", null, null),
                        new AssistChange("system", 999_999L, "service", "ghost", "service", null, null),
                        new AssistChange("platform", aks, "x", "y", null, 999_999L, null)),
                        List.of("fraud-check: not on AKS")), usage(0.01), null);
        JsonNode result = ask(sample(List.of(new AssistExchange("Cluster in test?", "test_aks"))));
        assertThat(result.get("status").asText()).isEqualTo("proposal");
        JsonNode changes = result.get("changes");
        assertThat(changes).hasSize(3);
        assertThat(changes.get(0).get("ownerName").asText()).isEqualTo("AKS payments");
        assertThat(changes.get(0).get("environmentName").asText()).isEqualTo("test");
        assertThat(changes.get(0).get("change").get("environmentId").asLong()).isEqualTo(test);
        assertThat(changes.get(0).get("change").get("action").asText()).isEqualTo("set");
        assertThat(changes.get(1).get("ownerName").asText()).isEqualTo("order-api");
        assertThat(changes.get(1).get("change").get("binding").asText()).isEqualTo("tool");
        // the product is always this product, whatever id the model wrote
        assertThat(changes.get(2).get("change").get("ownerId").asLong()).isEqualTo(productId);
        assertThat(changes.get(2).get("ownerName").asText()).isEqualTo("Flowark");
        assertThat(result.get("skipped").get(0).asText()).contains("fraud-check");
        assertThat(agent.assists.get(0).history()).hasSize(1);
        // nothing was saved: the system has no service field yet
        JsonNode view = json(mvc.perform(get("/api/v1/products/" + productId + "/systems/" + orders
                + "/attributes?environmentId=" + prod)));
        assertThat(view.get("rows").toString()).doesNotContain("order-api\",\"role\":\"service");
    }

    @Test
    void shouldCountTheCostOfATurnAgainstTheMonthlyCap() throws Exception {
        aiOn(new BigDecimal("0.01"));
        agent.assistTurn = new AttributesAssistTurn("flowark/v1", "attr-1", List.of(), null,
                new AssistProposal(List.of(), List.of()), usage(0.02), null);
        assertThat(ask(sample(null)).get("status").asText()).isEqualTo("proposal");
        JsonNode capped = ask(sample(null));
        assertThat(capped.get("status").asText()).isEqualTo("unavailable");
        assertThat(capped.get("message").asText()).contains("spend cap");
        assertThat(agent.assists).hasSize(1);
    }

    @Test
    void shouldNotCallTheAgentForALinksOnlyProductOrWhenAiIsOffForTheEnvironment() throws Exception {
        JsonNode off = ask(sample(null));
        assertThat(off.get("status").asText()).isEqualTo("unavailable");
        assertThat(off.get("message").asText()).contains("switched off").contains("Find the fields");
        putJson("/api/v1/products/" + productId, new ProductRequest("Flowark", null, null, null,
                InvestigationMode.LINKS_ONLY, null, null, null)).andExpect(status().isOk());
        aiOn(null);
        JsonNode linksOnly = ask(sample(null));
        assertThat(linksOnly.get("message").asText()).contains("Links-Only");
        assertThat(agent.assists).isEmpty();
    }

    @Test
    void shouldSayWhenNoModelIsSetUpOrTheAgentServiceIsDown() throws Exception {
        aiOn(null);
        agent.assistTurn = new AttributesAssistTurn("flowark/v1", "attr-1", List.of(), null, null, null,
                new AssistError("no_model", "No AI model is set up for the agent service"));
        JsonNode noModel = ask(sample(null));
        assertThat(noModel.get("status").asText()).isEqualTo("unavailable");
        assertThat(noModel.get("message").asText()).contains("No AI model").contains("Find the fields");
        agent.failure = new AgentUnavailableException("The agent service could not be reached");
        assertThat(ask(sample(null)).get("message").asText()).contains("could not be reached");
    }

    @Test
    void shouldRejectAnEmptySampleTooManyExchangesAndAnUnknownProduct() throws Exception {
        String base = "/api/v1/products/" + productId + "/attributes/assist";
        postJson(base, new AttributeAssistRequest(" ", prod, null, null, null)).andExpect(status().isBadRequest());
        postJson(base, new AttributeAssistRequest(SAMPLE, null, null, null, null)).andExpect(status().isBadRequest());
        List<AssistExchange> eleven = java.util.stream.IntStream.range(0, 11)
                .mapToObj(i -> new AssistExchange("q" + i, "a")).toList();
        postJson(base, new AttributeAssistRequest(SAMPLE, prod, null, null, eleven)).andExpect(status().isBadRequest());
        postJson("/api/v1/products/999999/attributes/assist", sample(null)).andExpect(status().isNotFound());
    }
}
