package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowark.model.settings.AiModelSettings;
import com.flowark.model.settings.AiModelSettings.EnvironmentSwitch;
import com.flowark.model.settings.AiModelSettings.InvestigationLimits;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Settings → AI model: the kill switch per environment, the limits per investigation and the monthly cap. */
class AiModelSettingsIT extends AbstractApiIT {

    private long organizationId;
    private long prod;
    private long staging;
    private String url;

    @BeforeEach
    void setUp() throws Exception {
        long productId = product("Flowark");
        organizationId = json(mvc.perform(get("/api/v1/products/" + productId))).get("organizationId").asLong();
        prod = environment(productId, "production");
        staging = environment(productId, "staging");
        url = "/api/v1/organizations/" + organizationId + "/ai-model";
    }

    private AiModelSettings settings(List<EnvironmentSwitch> switches, int time, int reads, BigDecimal cap) {
        return new AiModelSettings(switches, new InvestigationLimits(time, reads), cap, null, null);
    }

    @Test
    void shouldStartWithAiOffEverywhereAndTheDefaultLimits() throws Exception {
        JsonNode result = json(mvc.perform(get(url)).andExpect(status().isOk()));
        assertThat(result.get("environments")).hasSize(2);
        result.get("environments").forEach(e -> assertThat(e.get("enabled").asBoolean()).isFalse());
        assertThat(result.get("limits").get("timeSeconds").asInt()).isEqualTo(60);
        assertThat(result.get("limits").get("reads").asInt()).isEqualTo(40);
        assertThat(result.has("monthlySpendCap")).isFalse();
        assertThat(result.get("spentThisMonth").decimalValue()).isEqualByComparingTo("0");
    }

    @Test
    void shouldSwitchOneEnvironmentOnAndKeepTheOther() throws Exception {
        JsonNode saved = json(putJson(url, settings(List.of(new EnvironmentSwitch(prod, null, true)), 30, 20,
                new BigDecimal("200.00"))).andExpect(status().isOk()));
        assertThat(saved.get("limits").get("timeSeconds").asInt()).isEqualTo(30);
        assertThat(saved.get("limits").get("reads").asInt()).isEqualTo(20);
        assertThat(saved.get("monthlySpendCap").decimalValue()).isEqualByComparingTo("200");
        for (JsonNode e : saved.get("environments")) {
            assertThat(e.get("enabled").asBoolean()).isEqualTo(e.get("environmentId").asLong() == prod);
        }
        JsonNode again = json(putJson(url, settings(List.of(new EnvironmentSwitch(staging, null, true)), 30, 20,
                null)).andExpect(status().isOk()));
        assertThat(again.has("monthlySpendCap")).isFalse();
        assertThat(again.get("environments")).allSatisfy(e -> assertThat(e.get("enabled").asBoolean()).isTrue());
    }

    @Test
    void shouldRejectLimitsOutOfRangeAndEnvironmentsOfAnotherOrganization() throws Exception {
        putJson(url, settings(List.of(), 1, 20, null)).andExpect(status().isBadRequest());
        putJson(url, settings(List.of(), 30, 0, null)).andExpect(status().isBadRequest());
        putJson(url, settings(List.of(), 30, 20, new BigDecimal("-1"))).andExpect(status().isBadRequest());
        putJson(url, settings(List.of(new EnvironmentSwitch(999999L, null, true)), 30, 20, null))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldReturn404ForAnUnknownOrganization() throws Exception {
        mvc.perform(get("/api/v1/organizations/999999/ai-model")).andExpect(status().isNotFound());
    }
}
