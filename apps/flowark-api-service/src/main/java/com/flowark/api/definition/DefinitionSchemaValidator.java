package com.flowark.api.definition;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowark.model.configuration.ConfigurationIssue;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** Checks a product definition against its JSON Schema and reports problems as JSON pointers. */
@Component
public class DefinitionSchemaValidator {

    private static final Pattern SEGMENT = Pattern.compile("\\[(\\d+)]|\\.([^.\\[]+)");

    private final JsonSchema schema;
    private final ObjectMapper mapper;
    private final JsonNode root;
    private final Map<String, JsonSchema> items = new ConcurrentHashMap<>();

    public DefinitionSchemaValidator(ObjectMapper mapper) {
        try (InputStream in = new ClassPathResource("schema/product-definition-v1.schema.json").getInputStream()) {
            JsonNode node = mapper.readTree(in);
            this.mapper = mapper;
            this.root = node;
            this.schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(node);
        } catch (IOException e) {
            throw new UncheckedIOException("The product definition schema is missing from the model jar", e);
        }
    }

    public List<ConfigurationIssue> validate(JsonNode document) {
        return schema.validate(document).stream()
                .sorted(Comparator.comparing((ValidationMessage m) -> pointer(m.getInstanceLocation().toString()))
                        .thenComparing(ValidationMessage::getMessage))
                .map(m -> new ConfigurationIssue(pointer(m.getInstanceLocation().toString()), message(m), null))
                .toList();
    }

    /**
     * Checks one platform, system or workflow object against its part of the schema ({@code $defs}). Pointers are
     * relative to the item, for example {@code /entryPoint/system}.
     *
     * @param def platform, system or workflow
     */
    public List<ConfigurationIssue> validateItem(String def, JsonNode item) {
        JsonSchema compiled = items.computeIfAbsent(def, d -> {
            var wrapper = mapper.createObjectNode();
            wrapper.put("$schema", "https://json-schema.org/draft/2020-12/schema");
            wrapper.put("$id", "urn:flowark:schema:product-definition:v1:" + d);
            wrapper.set("$defs", root.get("$defs"));
            wrapper.put("$ref", "#/$defs/" + d);
            return JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(wrapper);
        });
        return compiled.validate(item).stream()
                .sorted(Comparator.comparing((ValidationMessage m) -> pointer(m.getInstanceLocation().toString()))
                        .thenComparing(ValidationMessage::getMessage))
                .map(m -> new ConfigurationIssue(pointer(m.getInstanceLocation().toString()), message(m), null))
                .toList();
    }

    private static String message(ValidationMessage message) {
        String text = message.getMessage();
        String location = message.getInstanceLocation().toString();
        return text.startsWith(location) ? text.substring(location.length()).trim() : text;
    }

    /** Converts {@code $.systems[2].type} into {@code /systems/2/type}. */
    static String pointer(String location) {
        StringBuilder out = new StringBuilder();
        Matcher matcher = SEGMENT.matcher(location);
        while (matcher.find()) {
            out.append('/').append(matcher.group(1) != null ? matcher.group(1) : matcher.group(2));
        }
        return out.toString();
    }
}
