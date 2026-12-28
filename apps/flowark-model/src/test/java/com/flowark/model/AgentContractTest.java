package com.flowark.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.flowark.model.agent.AgentCommon;
import com.flowark.model.agent.AgentEnums;
import com.flowark.model.agent.AgentMessages;
import com.flowark.model.agent.AttributesAssistMessages;
import com.flowark.model.agent.FlowarkTools;
import com.flowark.model.agent.PulseMessages;
import com.flowark.model.agent.QueryMessages;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SchemaValidatorsConfig;
import com.networknt.schema.SpecVersion;
import io.swagger.v3.oas.annotations.media.Schema;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The agent contracts (docs/schema/agents): every golden fixture is checked against its JSON Schema, valid ones
 * round-trip through the Java records unchanged, invalid ones are rejected.
 */
class AgentContractTest {

    private static final String BASE = "https://flowark.dev/schema/agents/v1/";
    private static final Comparator<JsonNode> NUMBERS = (a, b) ->
            Double.compare(a.doubleValue(), b.doubleValue());

    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.ADJUST_DATES_TO_CONTEXT_TIME_ZONE)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);

    /** Schema definition name to the Java record carrying it. */
    private static final Map<String, Class<?>> RECORDS = Map.ofEntries(
            Map.entry("RunRequest", AgentMessages.RunRequest.class),
            Map.entry("SavedQuery", QueryMessages.SavedQuery.class),
            Map.entry("QueryConvertRequest", QueryMessages.QueryConvertRequest.class),
            Map.entry("QueryTestRequest", QueryMessages.QueryTestRequest.class),
            Map.entry("PromptConversion", com.flowark.model.prompt.PromptConversion.class),
            Map.entry("PromptTestResult", com.flowark.model.prompt.PromptTestResult.class),
            Map.entry("QueryError", QueryMessages.QueryError.class),
            Map.entry("ListScopeRequest", FlowarkTools.ListScopeRequest.class),
            Map.entry("ListScopeResponse", FlowarkTools.ListScopeResponse.class),
            Map.entry("GetWorkflowRequest", FlowarkTools.GetWorkflowRequest.class),
            Map.entry("GetWorkflowResponse", FlowarkTools.GetWorkflowResponse.class),
            Map.entry("GetQueriesRequest", FlowarkTools.GetQueriesRequest.class),
            Map.entry("GetQueriesResponse", FlowarkTools.GetQueriesResponse.class),
            Map.entry("GetSystemContextRequest", FlowarkTools.GetSystemContextRequest.class),
            Map.entry("GetSystemContextResponse", FlowarkTools.GetSystemContextResponse.class),
            Map.entry("GetConnectorsRequest", FlowarkTools.GetConnectorsRequest.class),
            Map.entry("GetConnectorsResponse", FlowarkTools.GetConnectorsResponse.class),
            Map.entry("AdapterRequest", AgentMessages.AdapterRequest.class),
            Map.entry("AdapterResult", AgentMessages.AdapterResult.class),
            Map.entry("Plan", AgentMessages.Plan.class),
            Map.entry("SubagentTask", AgentMessages.SubagentTask.class),
            Map.entry("Finding", AgentMessages.Finding.class),
            Map.entry("Clarification", AgentMessages.Clarification.class),
            Map.entry("ClarificationAnswer", AgentMessages.ClarificationAnswer.class),
            Map.entry("Answer", AgentMessages.Answer.class),
            Map.entry("Usage", AgentMessages.Usage.class),
            Map.entry("StreamEvent", AgentMessages.StreamEvent.class),
            Map.entry("PlanEvent", AgentMessages.StreamEvent.class),
            Map.entry("ProgressEvent", AgentMessages.StreamEvent.class),
            Map.entry("SystemResultEvent", AgentMessages.StreamEvent.class),
            Map.entry("ClarifyEvent", AgentMessages.StreamEvent.class),
            Map.entry("AnswerEvent", AgentMessages.StreamEvent.class),
            Map.entry("UsageEvent", AgentMessages.StreamEvent.class),
            Map.entry("FallbackEvent", AgentMessages.StreamEvent.class),
            Map.entry("ErrorEvent", AgentMessages.StreamEvent.class),
            Map.entry("TraceEvent", AgentMessages.StreamEvent.class),
            Map.entry("PulseRequest", PulseMessages.PulseRequest.class),
            Map.entry("PulseResult", PulseMessages.PulseResult.class),
            Map.entry("ConnectorTestRequest", AgentMessages.ConnectorTestRequest.class),
            Map.entry("ConnectorTestResult", AgentMessages.ConnectorTestResult.class),
            Map.entry("LogEntry", AgentMessages.LogEntry.class),
            Map.entry("AttributesAssistRequest", AttributesAssistMessages.AttributesAssistRequest.class),
            Map.entry("AttributesAssistTurn", AttributesAssistMessages.AttributesAssistTurn.class));

    private JsonNode read(String path) throws IOException {
        try (InputStream in = getClass().getResourceAsStream(path)) {
            assertThat(in).as(path).isNotNull();
            return mapper.readTree(in);
        }
    }

    private JsonSchema schemaFor(String file, String def) {
        SchemaValidatorsConfig config = SchemaValidatorsConfig.builder().build();
        JsonSchemaFactory factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012,
                builder -> builder.schemaMappers(mappers -> mappers.mapPrefix(BASE, "classpath:schema/agents/")));
        try {
            JsonNode wrapper = mapper.readTree("{\"$ref\":\"" + BASE + file + "#/$defs/" + def + "\"}");
            return factory.getSchema(wrapper, config);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private List<JsonNode> fixtures() throws IOException {
        List<JsonNode> list = new ArrayList<>();
        read("/agents/examples/manifest.json").get("fixtures").forEach(list::add);
        return list;
    }

    @Test
    void shouldPackageEverySchemaIntoTheJar() throws IOException {
        for (String name : List.of("common", "run", "flowark-tools", "adapter", "agents", "answer", "events",
                "pulse", "log-entry")) {
            assertThat(read("/schema/agents/" + name + ".schema.json").get("$id").asText())
                    .isEqualTo(BASE + name + ".schema.json");
        }
    }

    @Test
    void shouldCheckEveryFixtureAgainstItsSchema() throws IOException {
        List<JsonNode> fixtures = fixtures();
        assertThat(fixtures).hasSizeGreaterThanOrEqualTo(30);
        for (JsonNode entry : fixtures) {
            JsonNode document = read("/agents/examples/" + entry.get("file").asText());
            JsonSchema schema = schemaFor(entry.get("schema").asText(), entry.get("def").asText());
            boolean valid = schema.validate(document).isEmpty();
            assertThat(valid).as("%s should be %s", entry.get("file").asText(),
                    entry.get("valid").asBoolean() ? "valid" : "invalid").isEqualTo(entry.get("valid").asBoolean());
        }
    }

    @Test
    void shouldRoundTripEveryValidFixtureThroughItsRecord() throws IOException {
        int checked = 0;
        for (JsonNode entry : fixtures()) {
            if (!entry.get("valid").asBoolean()) {
                continue;
            }
            String def = entry.get("def").asText();
            Class<?> type = RECORDS.get(entry.get("file").asText().replace(".json", ""));
            if (type == null) {
                type = RECORDS.get(def);
            }
            assertThat(type).as("record for %s", entry.get("file").asText()).isNotNull();
            JsonNode expected = read("/agents/examples/" + entry.get("file").asText());
            Object value = mapper.treeToValue(expected, type);
            JsonNode actual = mapper.readTree(mapper.writeValueAsString(value));
            assertThat(expected.equals(NUMBERS, actual)).as("round trip of %s: %s", entry.get("file").asText(),
                    actual).isTrue();
            checked++;
        }
        assertThat(checked).isGreaterThanOrEqualTo(30);
    }

    @Test
    void shouldCarryTheScopeOfTheAnswerSoTheLinksCanBeBuiltForIt() throws IOException {
        String json = "{\"version\":\"flowark/v1\",\"runId\":\"run-1\",\"headline\":\"H\",\"systems\":[],"
                + "\"scope\":{\"identifier\":\"ord-1\",\"workflowId\":4,\"systemId\":2,\"environmentId\":3,"
                + "\"window\":{\"from\":\"2026-11-05T09:00:00Z\",\"to\":\"2026-11-05T10:00:00Z\"}}}";
        AgentMessages.Answer answer = mapper.readValue(json, AgentMessages.Answer.class);
        assertThat(answer.scope().identifier()).isEqualTo("ord-1");
        assertThat(answer.scope().workflowId()).isEqualTo(4L);
        assertThat(answer.scope().systemId()).isEqualTo(2L);
        assertThat(answer.scope().environmentId()).isEqualTo(3L);
        assertThat(answer.scope().window().to()).isEqualTo(java.time.Instant.parse("2026-11-05T10:00:00Z"));
        JsonNode again = mapper.readTree(mapper.writeValueAsString(answer));
        assertThat(again.equals(NUMBERS, mapper.readTree(json))).isTrue();
        AgentMessages.Answer without = mapper.readValue("{\"version\":\"flowark/v1\",\"runId\":\"r\","
                + "\"headline\":\"H\",\"systems\":[]}", AgentMessages.Answer.class);
        assertThat(without.scope()).isNull();
    }

    @Test
    void shouldWriteTheIdentifierKindTheVerdictAndTheNotApplicableStatusInWireForm() throws IOException {
        assertThat(mapper.writeValueAsString(AgentEnums.Status.NOT_APPLICABLE)).isEqualTo("\"not_applicable\"");
        assertThat(mapper.writeValueAsString(AgentEnums.IdentifierRole.OBJECT_ID)).isEqualTo("\"object_id\"");
        assertThat(mapper.writeValueAsString(AgentEnums.IdentifierRole.CORRELATION_ID)).isEqualTo("\"correlation_id\"");
        assertThat(mapper.writeValueAsString(AgentEnums.Verdict.UNCLEAR)).isEqualTo("\"unclear\"");
        FlowarkTools.GetQueriesRequest request = mapper.readValue(
                "{\"version\":\"flowark/v1\",\"runId\":\"r\",\"identifier\":\"ORD-1\",\"identifierRole\":\"object_id\"}",
                FlowarkTools.GetQueriesRequest.class);
        assertThat(request.identifierRole()).isEqualTo(AgentEnums.IdentifierRole.OBJECT_ID);
        assertThat(mapper.readValue("{\"version\":\"flowark/v1\",\"runId\":\"r\"}",
                FlowarkTools.GetQueriesRequest.class).identifierRole()).isNull();
    }

    @Test
    void shouldUseTheContractVersionConstant() {
        assertThat(AgentEnums.VERSION).isEqualTo("flowark/v1");
    }

    private static Schema field(Class<?> type, String name) {
        try {
            return type.getDeclaredField(name).getAnnotation(Schema.class);
        } catch (NoSuchFieldException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void shouldCarryTheIndexMaxAndAllowTextOfAClarifyingQuestion() throws IOException {
        String json = "{\"version\":\"flowark/v1\",\"runId\":\"run-1\",\"question\":\"Which system?\","
                + "\"options\":[{\"id\":\"a\",\"label\":\"Order API\"},{\"id\":\"b\",\"label\":\"Payment API\"}],"
                + "\"index\":2,\"max\":4,\"allowText\":true}";
        AgentMessages.Clarification question = mapper.readValue(json, AgentMessages.Clarification.class);
        assertThat(question.index()).isEqualTo(2);
        assertThat(question.max()).isEqualTo(4);
        assertThat(question.allowText()).isTrue();
        assertThat(mapper.readTree(mapper.writeValueAsString(question)).equals(NUMBERS, mapper.readTree(json))).isTrue();
        AgentMessages.Clarification plain = mapper.readValue("{\"version\":\"flowark/v1\",\"runId\":\"r\","
                + "\"question\":\"Q?\",\"options\":[]}", AgentMessages.Clarification.class);
        assertThat(plain.index()).isNull();
        assertThat(plain.max()).isNull();
        assertThat(plain.allowText()).isNull();
        // the old four-argument form still builds a question without them
        AgentMessages.Clarification old = new AgentMessages.Clarification("flowark/v1", "r", "Q?", java.util.List.of());
        assertThat(old.allowText()).isNull();
    }

    @Test
    void shouldCarryATypedAnswerAsTextAndStayCompatibleWithAButtonAnswer() throws IOException {
        AgentMessages.ClarificationAnswer typed = mapper.readValue("{\"version\":\"flowark/v1\",\"runId\":\"r\","
                + "\"optionId\":\"other\",\"text\":\"the settlement batch\"}", AgentMessages.ClarificationAnswer.class);
        assertThat(typed.optionId()).isEqualTo("other");
        assertThat(typed.text()).isEqualTo("the settlement batch");
        AgentMessages.ClarificationAnswer button = new AgentMessages.ClarificationAnswer("flowark/v1", "r", "prod");
        assertThat(button.text()).isNull();
        assertThat(mapper.writeValueAsString(button)).doesNotContain("text");
    }

    @Test
    void shouldRefuseATypedAnswerOfMoreThan300Characters() {
        jakarta.validation.Validator validator = jakarta.validation.Validation.buildDefaultValidatorFactory().getValidator();
        assertThat(validator.validate(new AgentMessages.ClarificationAnswer("flowark/v1", "r", "other", "x".repeat(300))))
                .isEmpty();
        assertThat(validator.validate(new AgentMessages.ClarificationAnswer("flowark/v1", "r", "other", "x".repeat(301))))
                .hasSize(1);
    }

    @Test
    void shouldDocumentEveryRecordAndComponent() {
        List<String> problems = new ArrayList<>();
        for (Class<?> holder : List.of(AgentCommon.class, AgentMessages.class, FlowarkTools.class,
                PulseMessages.class, QueryMessages.class)) {
            for (Class<?> type : holder.getDeclaredClasses()) {
                Schema schema = type.getAnnotation(Schema.class);
                if (schema == null || schema.description().isBlank()) {
                    problems.add(type.getSimpleName() + " has no description");
                }
                if (!type.isRecord()) {
                    continue;
                }
                for (RecordComponent c : type.getRecordComponents()) {
                    Schema s = field(type, c.getName());
                    if (s == null || s.description().isBlank()) {
                        problems.add(type.getSimpleName() + "." + c.getName() + " has no description");
                    } else if ((c.getType() == String.class || c.getType().isPrimitive()
                            || Number.class.isAssignableFrom(c.getType())) && s.example().isBlank()) {
                        problems.add(type.getSimpleName() + "." + c.getName() + " has no example");
                    }
                }
            }
        }
        assertThat(problems).isEmpty();
    }
}
