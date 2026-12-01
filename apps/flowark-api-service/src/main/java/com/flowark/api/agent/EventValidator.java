package com.flowark.api.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SchemaValidatorsConfig;
import com.networknt.schema.SpecVersion;
import java.io.IOException;
import org.springframework.stereotype.Component;

/** Checks every stream event against the versioned StreamEvent schema, so an invalid event never reaches the UI. */
@Component
public class EventValidator {

    private static final String BASE = "https://flowark.dev/schema/agents/v1/";

    private final ObjectMapper mapper;
    private final JsonSchema schema;

    public EventValidator(ObjectMapper mapper) throws IOException {
        this.mapper = mapper;
        JsonSchemaFactory factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012,
                builder -> builder.schemaMappers(mappers -> mappers.mapPrefix(BASE, "classpath:schema/agents/")));
        JsonNode wrapper = mapper.readTree("{\"$ref\":\"" + BASE + "events.schema.json#/$defs/StreamEvent\"}");
        this.schema = factory.getSchema(wrapper, SchemaValidatorsConfig.builder().build());
    }

    /** The parsed event, or null when the text is not JSON or does not match the schema. */
    public JsonNode valid(String json) {
        try {
            JsonNode node = mapper.readTree(json);
            return node != null && schema.validate(node).isEmpty() ? node : null;
        } catch (IOException e) {
            return null;
        }
    }
}
