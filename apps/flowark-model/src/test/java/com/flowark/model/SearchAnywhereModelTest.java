package com.flowark.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.flowark.model.agent.AgentEnums.IdentifierRole;
import com.flowark.model.agent.AgentMessages.AnswerScope;
import com.flowark.model.investigation.InvestigationRequest;
import org.junit.jupiter.api.Test;

/** Search anywhere is additive: old requests still read, the new fields round-trip. */
class SearchAnywhereModelTest {

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);

    @Test
    void shouldReadAnOldInvestigationRequestWithoutSearchAnywhere() throws Exception {
        InvestigationRequest request = mapper.readValue("{\"environmentId\":3,\"identifier\":\"ORD-1\"}",
                InvestigationRequest.class);
        assertThat(request.searchAnywhere()).isNull();
        assertThat(request.identifier()).isEqualTo("ORD-1");
    }

    @Test
    void shouldRoundTripSearchAnywhere() throws Exception {
        InvestigationRequest request = mapper.readValue("{\"environmentId\":3,\"identifier\":\"ORD-1\","
                + "\"searchAnywhere\":true}", InvestigationRequest.class);
        assertThat(request.searchAnywhere()).isTrue();
        assertThat(mapper.readTree(mapper.writeValueAsString(request)).get("searchAnywhere").asBoolean()).isTrue();
    }

    @Test
    void shouldKeepTheElevenArgumentConstructorForExistingCallers() {
        InvestigationRequest request = new InvestigationRequest("x", null, null, 1L, null, null, null, null, null, null, null);
        assertThat(request.searchAnywhere()).isNull();
    }

    @Test
    void shouldCarryAnyAndTheFollowedCorrelationIdInTheScope() throws Exception {
        AnswerScope scope = mapper.readValue("{\"identifier\":\"ORD-1\",\"identifierRole\":\"any\","
                + "\"correlationId\":\"ui-1\",\"environmentId\":5}", AnswerScope.class);
        assertThat(scope.identifierRole()).isEqualTo(IdentifierRole.ANY);
        assertThat(scope.correlationId()).isEqualTo("ui-1");
        assertThat(mapper.writeValueAsString(IdentifierRole.ANY)).isEqualTo("\"any\"");
    }

    @Test
    void shouldCarryTheResolvedCorrelationIdForTraceLinks() throws Exception {
        InvestigationRequest request = mapper.readValue("{\"identifier\":\"ORD-1\",\"environmentId\":1,"
                + "\"searchAnywhere\":true,\"correlationId\":\"gen-1-order\"}", InvestigationRequest.class);
        assertThat(request.correlationId()).isEqualTo("gen-1-order");
        assertThat(mapper.readTree(mapper.writeValueAsString(request)).get("correlationId").asText())
                .isEqualTo("gen-1-order");
        assertThat(mapper.readValue("{\"environmentId\":1}", InvestigationRequest.class).correlationId()).isNull();
    }
}
