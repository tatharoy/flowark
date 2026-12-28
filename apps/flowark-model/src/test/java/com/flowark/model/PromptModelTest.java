package com.flowark.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.flowark.model.agent.AgentEnums;
import com.flowark.model.agent.AgentMessages;
import com.flowark.model.agent.AskRequest;
import com.flowark.model.agent.QueryMessages;
import com.flowark.model.enums.BlankChoice;
import com.flowark.model.prompt.PromptConversion;
import com.flowark.model.prompt.PromptConvertRequest;
import com.flowark.model.prompt.PromptDto;
import com.flowark.model.prompt.PromptRequest;
import com.flowark.model.prompt.PromptTestRequest;
import com.flowark.model.prompt.PromptTestResult;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Saved prompts: golden JSON round trips, the structural validation and the documentation of every field. */
class PromptModelTest {

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    private JsonNode fixture(String name) throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/contracts/" + name)) {
            return mapper.readTree(in);
        }
    }

    private void roundTrip(String name, Class<?> type) throws IOException {
        JsonNode expected = fixture(name);
        Object value = mapper.treeToValue(expected, type);
        JsonNode actual = mapper.readTree(mapper.writeValueAsString(value));
        assertThat(actual).as(name).isEqualTo(mapper.readTree(mapper.writeValueAsString(expected)));
    }

    private Set<String> properties(Object value) {
        return validator.validate(value).stream().map(v -> v.getPropertyPath().toString()).collect(Collectors.toSet());
    }

    @Test
    void shouldRoundTripThePromptFixtures() throws IOException {
        roundTrip("prompt-dto.json", PromptDto.class);
        roundTrip("prompt-dto-default.json", PromptDto.class);
        roundTrip("prompt-request.json", PromptRequest.class);
        roundTrip("prompt-convert-request.json", PromptConvertRequest.class);
        roundTrip("prompt-conversion.json", PromptConversion.class);
        roundTrip("prompt-test-request.json", PromptTestRequest.class);
        roundTrip("prompt-test-result.json", PromptTestResult.class);
        roundTrip("ask-request-prompt.json", AskRequest.class);
    }

    @Test
    void shouldRoundTripTheAgentMessagesOfSavedPrompts() throws IOException {
        roundTrip("saved-query.json", QueryMessages.SavedQuery.class);
        roundTrip("query-convert-request.json", QueryMessages.QueryConvertRequest.class);
        roundTrip("query-test-request.json", QueryMessages.QueryTestRequest.class);
        roundTrip("finding-check.json", AgentMessages.Check.class);
        roundTrip("query-run.json", AgentMessages.QueryRun.class);
    }

    @Test
    void shouldUseTheWireValuesOfTheContract() throws IOException {
        assertThat(mapper.writeValueAsString(BlankChoice.CORRELATION_ID)).isEqualTo("\"correlationId\"");
        assertThat(mapper.writeValueAsString(BlankChoice.SYSTEM)).isEqualTo("\"system\"");
        assertThat(mapper.writeValueAsString(AgentEnums.Status.INFO)).isEqualTo("\"info\"");
        assertThat(mapper.writeValueAsString(AgentEnums.Verdict.INFO)).isEqualTo("\"info\"");
        assertThat(mapper.writeValueAsString(AgentEnums.CheckKind.RESPONSE_TIME)).isEqualTo("\"response_time\"");
    }

    @Test
    void shouldRefuseAPromptWithoutNameOrTextOrThatIsTooLong() {
        assertThat(properties(new PromptRequest(" ", "", null, null, null, null))).containsExactlyInAnyOrder("name", "text");
        assertThat(properties(new PromptRequest("x".repeat(81), "y".repeat(2001), true, 0L, "q".repeat(8001), "dynatrace")))
                .containsExactlyInAnyOrder("name", "text", "query");
        assertThat(properties(new PromptRequest("x".repeat(80), "y".repeat(2000), true, 0L, "q".repeat(8000), "dynatrace")))
                .isEmpty();
    }

    @Test
    void shouldRefuseAQueryThatIsMissingOrTooLong() {
        assertThat(properties(new PromptConvertRequest("", " ", null, null, null)))
                .containsExactlyInAnyOrder("tool", "query");
        assertThat(properties(new PromptTestRequest("dynatrace", "q".repeat(8001), null, null)))
                .containsExactly("query");
        assertThat(validator.validate(new PromptTestRequest("dynatrace", "fetch logs",
                Map.of("id", "x".repeat(501)), null))).hasSize(1);
    }

    @Test
    void shouldLimitThePromptFieldsOfAQuestion() {
        AskRequest request = new AskRequest("q", 1L, null, null, null, null, null, "k".repeat(81),
                Map.of("id", "x".repeat(501)));
        assertThat(validator.validate(request)).hasSize(2);
    }

    @Test
    void shouldDocumentEveryRecordAndComponent() {
        List<String> problems = new ArrayList<>();
        List<Class<?>> types = new ArrayList<>(List.of(PromptDto.class, PromptRequest.class, PromptConvertRequest.class,
                PromptConversion.class, PromptConversion.Value.class, PromptTestRequest.class, PromptTestResult.class,
                QueryMessages.class, AskRequest.class));
        types.addAll(List.of(QueryMessages.class.getDeclaredClasses()));
        for (Class<?> type : types) {
            if (type != QueryMessages.class && type.getAnnotation(Schema.class) == null) {
                problems.add(type.getSimpleName() + " has no description");
            }
            if (!type.isRecord()) {
                continue;
            }
            for (RecordComponent c : type.getRecordComponents()) {
                try {
                    Schema s = type.getDeclaredField(c.getName()).getAnnotation(Schema.class);
                    if (s == null || s.description().isBlank()) {
                        problems.add(type.getSimpleName() + "." + c.getName() + " has no description");
                    }
                } catch (NoSuchFieldException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        assertThat(problems).isEmpty();
    }
}
