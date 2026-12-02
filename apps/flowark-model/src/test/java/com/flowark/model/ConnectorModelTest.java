package com.flowark.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowark.model.agent.AgentEnums.Operation;
import com.flowark.model.agent.AgentEnums.Transport;
import com.flowark.model.settings.ConnectorDto;
import com.flowark.model.settings.ConnectorRequest;
import com.flowark.model.settings.ConnectorTestResult;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** The connector DTOs of Settings → Connectors: golden JSON round trips and the structural validation. */
class ConnectorModelTest {

    private final ObjectMapper mapper = new ObjectMapper().setSerializationInclusion(JsonInclude.Include.NON_NULL);
    private final ValidatorFactory factory = Validation.buildDefaultValidatorFactory();
    private final Validator validator = factory.getValidator();

    private JsonNode fixture(String name) throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/contracts/" + name)) {
            return mapper.readTree(in);
        }
    }

    private void roundTrip(String name, Class<?> type) throws IOException {
        JsonNode expected = fixture(name);
        JsonNode actual = mapper.readTree(mapper.writeValueAsString(mapper.treeToValue(expected, type)));
        assertThat(actual).as(name).isEqualTo(expected);
    }

    private Set<String> properties(Object value) {
        return validator.validate(value).stream().map(v -> v.getPropertyPath().toString()).collect(Collectors.toSet());
    }

    private ConnectorRequest request(Transport transport, List<Operation> operations, String mcpUrl, String secretRef) {
        return new ConnectorRequest(transport, operations, null, null, null, mcpUrl, secretRef);
    }

    @Test
    void shouldRoundTripTheConnectorFixtures() throws IOException {
        roundTrip("connector-dto.json", ConnectorDto.class);
        roundTrip("connector-dto-unconfigured.json", ConnectorDto.class);
        roundTrip("connector-request.json", ConnectorRequest.class);
        roundTrip("connector-test-result.json", ConnectorTestResult.class);
    }

    @Test
    void shouldUseLowercaseWireValues() throws IOException {
        JsonNode dto = fixture("connector-dto.json");
        assertThat(dto.get("transport").asText()).isEqualTo("cli");
        assertThat(dto.get("capabilities").get(1).asText()).isEqualTo("run_panel_query");
    }

    @Test
    void shouldAcceptAValidRequest() {
        assertThat(properties(request(Transport.CLI, List.of(Operation.SEARCH_LOGS), null, "env:X"))).isEmpty();
    }

    @Test
    void shouldRequireTransportCapabilitiesAndASecretReference() {
        assertThat(properties(request(null, List.of(Operation.SEARCH_LOGS), null, "env:X"))).containsExactly("transport");
        assertThat(properties(request(Transport.CLI, List.of(), null, "env:X"))).containsExactly("capabilities");
        assertThat(properties(request(Transport.CLI, List.of(Operation.SEARCH_LOGS), null, " "))).containsExactly("secretRef");
    }

    @Test
    void shouldRejectAnMcpAddressThatIsNotHttp() {
        assertThat(properties(request(Transport.MCP, List.of(Operation.SEARCH_LOGS), "ftp://host", "env:X")))
                .containsExactly("mcpUrl");
    }

    @Test
    void shouldRejectLimitsBelowOne() {
        ConnectorRequest bad = new ConnectorRequest(Transport.CLI, List.of(Operation.SEARCH_LOGS), 0, 0, null, null, "env:X");
        assertThat(properties(bad)).containsExactlyInAnyOrder("maxConcurrent", "rateLimitPerMinute");
    }
}
