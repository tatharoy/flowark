package com.flowark.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.flowark.model.common.ErrorResponse;
import com.flowark.model.enums.DeploymentModel;
import com.flowark.model.enums.HttpMethod;
import com.flowark.model.enums.Protocol;
import com.flowark.model.investigation.InvestigationResult;
import com.flowark.model.platform.PlatformRequest;
import com.flowark.model.workflow.WorkflowImportItem;
import com.flowark.model.workflow.WorkflowRequest;
import java.io.IOException;
import java.io.InputStream;
import org.junit.jupiter.api.Test;

class ContractSerializationTest {

    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.ADJUST_DATES_TO_CONTEXT_TIME_ZONE)
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);

    private JsonNode fixture(String name) throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/contracts/" + name)) {
            return mapper.readTree(in);
        }
    }

    private void assertRoundTrip(String fixtureName, Class<?> type) throws IOException {
        JsonNode expected = fixture(fixtureName);
        Object value = mapper.treeToValue(expected, type);
        JsonNode actual = mapper.readTree(mapper.writeValueAsString(value));
        assertThat(actual.equals(expected)).as("round trip of %s", fixtureName).isTrue();
    }

    @Test
    void shouldRoundTripWorkflowRequestAsCamelCase() throws IOException {
        assertRoundTrip("workflow-request.json", WorkflowRequest.class);
        WorkflowRequest request = mapper.treeToValue(fixture("workflow-request.json"), WorkflowRequest.class);
        assertThat(request.entryPoint().method()).isEqualTo(HttpMethod.POST);
        assertThat(request.connections().get(0).protocol()).isEqualTo(Protocol.HTTP);
        assertThat(request.connections().get(0).correlationMapping().downstreamField()).isEqualTo("paymentRef");
    }

    @Test
    void shouldRoundTripPlatformRequestWithDefaultLocationFlag() throws IOException {
        assertRoundTrip("platform-request.json", PlatformRequest.class);
        PlatformRequest request = mapper.treeToValue(fixture("platform-request.json"), PlatformRequest.class);
        assertThat(request.locations().get(0).defaultLocation()).isTrue();
        assertThat(request.deploymentModel()).isEqualTo(DeploymentModel.CLOUD);
    }

    @Test
    void shouldRoundTripErrorResponseEnvelope() throws IOException {
        assertRoundTrip("error-response.json", ErrorResponse.class);
    }

    @Test
    void shouldRoundTripInvestigationResult() throws IOException {
        assertRoundTrip("investigation-result.json", InvestigationResult.class);
        InvestigationResult result = mapper.treeToValue(fixture("investigation-result.json"), InvestigationResult.class);
        assertThat(result.links().get(0).systemType()).isEqualTo("application");
        assertThat(result.dashboards().get(0).ownerType()).isEqualTo("platform");
    }

    @Test
    void shouldSerializeEnumsAsLowercaseWireValues() {
        assertThat(mapper.valueToTree(DeploymentModel.ON_PREM).asText()).isEqualTo("on-prem");
        assertThat(mapper.valueToTree(Protocol.IBM_MQ).asText()).isEqualTo("ibm_mq");
        assertThat(mapper.valueToTree(HttpMethod.PATCH).asText()).isEqualTo("PATCH");
    }

    @Test
    void shouldIgnoreUnknownPropertiesOnImportedWorkflows() throws IOException {
        WorkflowImportItem item = mapper.readValue(
                "{\"name\":\"w\",\"systems\":[\"a\"],\"unexpected\":true}", WorkflowImportItem.class);
        assertThat(item.name()).isEqualTo("w");
    }
}
