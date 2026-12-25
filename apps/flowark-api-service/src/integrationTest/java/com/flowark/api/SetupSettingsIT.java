package com.flowark.api;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowark.model.enums.ThemeMode;
import com.flowark.model.settings.AdvancedSettings;
import com.flowark.model.settings.AnalysisSettings;
import com.flowark.model.settings.EssentialSettings;
import com.flowark.model.setup.SetupData;
import com.flowark.model.setup.SetupStepRequest;
import com.flowark.model.setup.ToolSelection;
import com.flowark.model.setup.ValidateToolRequest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SetupSettingsIT extends AbstractApiIT {

    private long productId;
    private String setup;
    private String settings;

    @BeforeEach
    void setUp() throws Exception {
        productId = product("Draft");
        setup = "/api/v1/products/" + productId + "/setup";
        settings = "/api/v1/products/" + productId + "/settings";
    }

    private SetupData data(String name, String mode, List<ToolSelection> tools) {
        return new SetupData(name, mode, tools);
    }

    private SetupData full() {
        return data("Payments Platform", "links_only",
                List.of(new ToolSelection("Splunk", "splunk", "https://splunk.example.com", null)));
    }

    @Test
    void shouldStartAtStepOneWithTheProductName() throws Exception {
        mvc.perform(get(setup + "/state")).andExpect(status().isOk())
                .andExpect(jsonPath("$.currentStep", is(1)))
                .andExpect(jsonPath("$.completed", is(false)))
                .andExpect(jsonPath("$.data.productName", is("Draft")));
    }

    @Test
    void shouldValidateEachStepBeforeAllowingProgress() throws Exception {
        putJson(setup + "/state", new SetupStepRequest(2, data(" ", "links_only", List.of())))
                .andExpect(status().isBadRequest());
        putJson(setup + "/state", new SetupStepRequest(3, data("X", "something_else", List.of())))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.details[0].field", is("defaultMode")));
        putJson(setup + "/state", new SetupStepRequest(3, data("X", "ai_assisted", List.of())))
                .andExpect(status().isOk());
        putJson(setup + "/state", new SetupStepRequest(4, data("X", "links_only", List.of())))
                .andExpect(status().isBadRequest());
        putJson(setup + "/state", new SetupStepRequest(4, data("X", "links_only",
                List.of(new ToolSelection("S", "splunk", "ftp://nope", null)))))
                .andExpect(status().isBadRequest());
        putJson(setup + "/state", new SetupStepRequest(4, data("X", "links_only",
                List.of(new ToolSelection("S", "splunk", "https://s.example.com", null),
                        new ToolSelection("s", "datadog", "https://d.example.com", null)))))
                .andExpect(status().isBadRequest());
        putJson(setup + "/state", new SetupStepRequest(5, data("X", "links_only",
                List.of(new ToolSelection("S", "splunk", "https://s.example.com", null)))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.currentStep", is(5)));
        putJson(setup + "/state", new SetupStepRequest(7, full())).andExpect(status().isBadRequest());
    }

    @Test
    void shouldPersistProgressAndAllowGoingBack() throws Exception {
        putJson(setup + "/state", new SetupStepRequest(5, full())).andExpect(status().isOk())
                .andExpect(jsonPath("$.currentStep", is(5)));
        mvc.perform(get(setup + "/state")).andExpect(jsonPath("$.currentStep", is(5)))
                .andExpect(jsonPath("$.data.tools", hasSize(1)));
        putJson(setup + "/state", new SetupStepRequest(3, full())).andExpect(jsonPath("$.currentStep", is(3)));
        mvc.perform(get(setup + "/state")).andExpect(jsonPath("$.currentStep", is(3)));
    }

    @Test
    void shouldRefuseToFinishBeforeAllStepsAreDone() throws Exception {
        mvc.perform(post(setup + "/complete")).andExpect(status().isBadRequest());
        putJson(setup + "/state", new SetupStepRequest(4, full())).andExpect(status().isOk());
        mvc.perform(post(setup + "/complete")).andExpect(status().isBadRequest());
    }

    @Test
    void shouldCompleteTheWizardIntoAUsableConfiguration() throws Exception {
        putJson(setup + "/state", new SetupStepRequest(5, full())).andExpect(status().isOk());
        mvc.perform(post(setup + "/complete")).andExpect(status().isOk()).andExpect(jsonPath("$.completed", is(true)));

        mvc.perform(get("/api/v1/products/" + productId))
                .andExpect(jsonPath("$.name", is("Payments Platform")))
                .andExpect(jsonPath("$.setupCompleted", is(true)))
                .andExpect(jsonPath("$.defaultToolId").exists())
                .andExpect(jsonPath("$.defaultEnvironmentId").exists());
        mvc.perform(get("/api/v1/products/" + productId + "/tools")).andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].defaultIdentifierField").doesNotExist())
                .andExpect(jsonPath("$[0].defaultLogIndex").doesNotExist())
                .andExpect(jsonPath("$[0].baseUrl", is("https://splunk.example.com")));
        mvc.perform(get("/api/v1/products/" + productId + "/environments")).andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void shouldStartTheWizardInTheProductsOwnModeAndKeepThatModeOnFinish() throws Exception {
        // a new product is AI Assisted, and the wizard says so
        mvc.perform(get(setup + "/state")).andExpect(jsonPath("$.data.defaultMode", is("ai_assisted")));
        environment(productId, "production");
        // the wizard's stored mode is only what it showed: finishing never writes it over the product's mode
        putJson(setup + "/state", new SetupStepRequest(5, full())).andExpect(status().isOk());
        mvc.perform(post(setup + "/complete")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/products/" + productId))
                .andExpect(jsonPath("$.investigationModeDefault", is("ai_assisted")))
                .andExpect(jsonPath("$.setupCompleted", is(true)));
    }

    @Test
    void shouldAllowTheWizardToBeRerunWithoutDuplicatingTools() throws Exception {
        environment(productId, "production");
        putJson(setup + "/state", new SetupStepRequest(5, full())).andExpect(status().isOk());
        mvc.perform(post(setup + "/complete")).andExpect(status().isOk());
        SetupData changed = data("Payments Platform", "links_only",
                List.of(new ToolSelection("Splunk", "splunk", "https://splunk2.example.com", null)));
        putJson(setup + "/state", new SetupStepRequest(5, changed)).andExpect(status().isOk());
        mvc.perform(post(setup + "/complete")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/products/" + productId + "/tools")).andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].baseUrl", is("https://splunk2.example.com")));
    }

    @Test
    void shouldRejectATeamEmailThatIsNotAnAddress() throws Exception {
        putJson(settings + "/essential", new EssentialSettings("Renamed", List.of("Payments"), null,
                java.util.Map.of("Payments", "not-an-email"))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details[0].field", is("teamEmails.Payments")));
    }

    @Test
    void shouldRefuseToFinishWithANameAlreadyUsedByAnotherProduct() throws Exception {
        product("Payments Platform");
        putJson(setup + "/state", new SetupStepRequest(5, full())).andExpect(status().isOk());
        mvc.perform(post(setup + "/complete")).andExpect(status().isConflict());
    }

    @Test
    void shouldValidateToolUrlsByFormatOnly() throws Exception {
        postJson(setup + "/validate-tool", new ValidateToolRequest("https://splunk.example.com"))
                .andExpect(jsonPath("$.valid", is(true)));
        postJson(setup + "/validate-tool", new ValidateToolRequest("http://169.254.169.254/latest"))
                .andExpect(jsonPath("$.valid", is(true))).andExpect(jsonPath("$.message", containsString("not tested")));
        postJson(setup + "/validate-tool", new ValidateToolRequest("javascript:alert(1)"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldReadAndUpdateEssentialSettings() throws Exception {
        mvc.perform(get(settings + "/essential")).andExpect(jsonPath("$.productName", is("Draft")))
                .andExpect(jsonPath("$.theme", is("system"))).andExpect(jsonPath("$.teams", hasSize(0)));
        putJson(settings + "/essential", new EssentialSettings("Renamed", List.of("Payments", "<i>Ops</i>", "Payments"),
                ThemeMode.DARK, java.util.Map.of("Payments", "payments@example.com", "Ghost", "g@example.com")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.teamEmails.Payments", is("payments@example.com")))
                .andExpect(jsonPath("$.teamEmails.Ghost").doesNotExist())
                .andExpect(jsonPath("$.productName", is("Renamed"))).andExpect(jsonPath("$.theme", is("dark")))
                .andExpect(jsonPath("$.teams", hasSize(2))).andExpect(jsonPath("$.teams[1]", is("Ops")));
        product("Taken");
        putJson(settings + "/essential", new EssentialSettings("taken", List.of(), null, null))
                .andExpect(status().isConflict());
        putJson(settings + "/essential", new EssentialSettings(" ", List.of(), null, null))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldValidateAnalysisSettings() throws Exception {
        putJson(settings + "/analysis", new AnalysisSettings(true, List.of("\\b\\d{16}\\b"),
                Map.of("splunkUrl", "https://splunk.example.com", "timeout", "30")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.piiPatterns", hasSize(1)))
                .andExpect(jsonPath("$.connectorConfig.timeout", is("30")));
        putJson(settings + "/analysis", new AnalysisSettings(true, List.of("("), Map.of()))
                .andExpect(status().isBadRequest());
        putJson(settings + "/analysis", new AnalysisSettings(true, List.of(), Map.of("splunkUrl", "nope")))
                .andExpect(status().isBadRequest());
        mvc.perform(get(settings + "/analysis")).andExpect(jsonPath("$.piiMaskingEnabled", is(true)));
    }

    @Test
    void shouldStoreTheAiKeyEncryptedAndNeverReturnIt() throws Exception {
        mvc.perform(get(settings + "/advanced")).andExpect(jsonPath("$.aiProvider", is("none")))
                .andExpect(jsonPath("$.dataRetentionDays", is(90))).andExpect(jsonPath("$.canvasEdgeStyle", is("bezier")));
        putJson(settings + "/advanced", new AdvancedSettings("anthropic", "claude-model", "sk-super-secret-key", false,
                30, "step", "lg", "vertical"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.aiApiKeySet", is(true)))
                .andExpect(jsonPath("$.aiApiKey").doesNotExist())
                .andExpect(jsonPath("$.canvasLayout", is("vertical")));
        mvc.perform(get(settings + "/advanced")).andExpect(jsonPath("$.aiApiKey").doesNotExist())
                .andExpect(content -> org.assertj.core.api.Assertions
                        .assertThat(content.getResponse().getContentAsString()).doesNotContain("sk-super-secret-key"));
        putJson(settings + "/advanced", new AdvancedSettings("openai", "m", null, false, 30, null, null, null))
                .andExpect(status().isOk()).andExpect(jsonPath("$.aiApiKeySet", is(true)));
        putJson(settings + "/advanced", new AdvancedSettings("none", null, null, false, 90, null, null, null))
                .andExpect(jsonPath("$.aiApiKeySet", is(false)));
    }

    @Test
    void shouldValidateAdvancedSettings() throws Exception {
        putJson(settings + "/advanced", new AdvancedSettings("anthropic", "m", null, false, 30, null, null, null))
                .andExpect(status().isBadRequest());
        putJson(settings + "/advanced", new AdvancedSettings("anthropic", "m", "short", false, 30, null, null, null))
                .andExpect(status().isBadRequest());
        putJson(settings + "/advanced", new AdvancedSettings("anthropic", "m", "has a space inside", false, 30, null,
                null, null)).andExpect(status().isBadRequest());
        putJson(settings + "/advanced", new AdvancedSettings("skynet", null, null, false, 30, null, null, null))
                .andExpect(status().isBadRequest());
        putJson(settings + "/advanced", new AdvancedSettings("none", null, null, false, 0, null, null, null))
                .andExpect(status().isBadRequest());
        putJson(settings + "/advanced", new AdvancedSettings("none", null, null, false, 30, "zigzag", null, null))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldNotBreakExistingWorkflowsWhenSettingsChange() throws Exception {
        long env = environment(productId, "production");
        long sys = systemInEnv(productId, "Api", "application", null, env);
        long wf = workflowId(productId, workflow("W", sys, List.of(sys), List.of()));
        putJson(settings + "/essential", new EssentialSettings("Renamed Again", List.of(), ThemeMode.LIGHT, null))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/products/" + productId + "/workflows/" + wf)).andExpect(status().isOk())
                .andExpect(jsonPath("$.systems", hasSize(1))).andExpect(jsonPath("$.name", not("Renamed Again")));
    }
}
