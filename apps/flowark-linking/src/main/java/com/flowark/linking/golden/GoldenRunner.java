package com.flowark.linking.golden;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.flowark.linking.BuildRequest;
import com.flowark.linking.Built;
import com.flowark.linking.Dialect;
import com.flowark.linking.DialectRegistry;
import com.flowark.linking.Identifier;
import com.flowark.linking.LinkBuilder;
import com.flowark.linking.ResolvedField;
import com.flowark.model.enums.AttributeRole;
import com.flowark.model.enums.LinkKind;
import com.flowark.model.enums.MissingReason;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Runs the golden examples of a dialect file through the real link builder. An example gives the fields as the resolver
 * would produce them, the identifier and the time window, and the exact query and URL expected (or the missing reason).
 * Every published version keeps its examples, so a change to an existing output fails the build.
 */
public final class GoldenRunner {

    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());

    private GoldenRunner() {
    }

    /** An example whose output differs from what is expected. */
    public record Failure(String dialect, String example, String message) {
        @Override
        public String toString() {
            return dialect + " / " + example + ": " + message;
        }
    }

    public static List<Failure> run(DialectRegistry registry, InputStream examples) throws IOException {
        JsonNode root;
        try (examples) {
            root = YAML.readTree(examples);
        }
        String pin = root.path("dialect").asText();
        Dialect dialect = registry.lookup(pin).orElse(null);
        List<Failure> failures = new ArrayList<>();
        if (dialect == null) {
            failures.add(new Failure(pin, "(file)", "no dialect for the pin " + pin));
            return failures;
        }
        JsonNode list = root.path("examples");
        if (!list.isArray() || list.isEmpty()) {
            failures.add(new Failure(pin, "(file)", "a dialect needs golden examples"));
            return failures;
        }
        LinkBuilder builder = new LinkBuilder(registry);
        for (JsonNode example : list) {
            check(builder, pin, example).ifPresent(failures::add);
        }
        return failures;
    }

    private static java.util.Optional<Failure> check(LinkBuilder builder, String pin, JsonNode ex) {
        String name = ex.path("name").asText("(unnamed)");
        Built built = builder.build(request(pin, ex));
        JsonNode expect = ex.path("expect");
        if (expect.has("missing")) {
            MissingReason wanted = MissingReason.valueOf(expect.path("missing").asText().toUpperCase(Locale.ROOT));
            return built.missing() == wanted ? java.util.Optional.empty()
                    : java.util.Optional.of(new Failure(pin, name, "expected missing " + wanted + " but got " + describe(built)));
        }
        if (built.isMissing()) {
            return java.util.Optional.of(new Failure(pin, name, "expected a link but got " + describe(built)));
        }
        if (expect.has("query") && !expect.path("query").asText().equals(built.query())) {
            return java.util.Optional.of(new Failure(pin, name, "query was\n  " + built.query() + "\nexpected\n  "
                    + expect.path("query").asText()));
        }
        if (expect.has("url") && !expect.path("url").asText().equals(built.url())) {
            return java.util.Optional.of(new Failure(pin, name, "url was\n  " + built.url() + "\nexpected\n  "
                    + expect.path("url").asText()));
        }
        return java.util.Optional.empty();
    }

    private static String describe(Built built) {
        return built.isMissing() ? "missing " + built.missing() + " (" + built.detail() + ")" : "a link " + built.url();
    }

    private static BuildRequest request(String pin, JsonNode ex) {
        JsonNode tool = ex.path("tool");
        BuildRequest.Builder b = BuildRequest.builder(LinkKind.valueOf(ex.path("kind").asText().toUpperCase(Locale.ROOT)))
                .vendor(pin).address(tool.path("address").asText(null)).toolPattern(tool.path("pattern").asText(null))
                .errorsOnly(ex.path("errorsOnly").asBoolean(false))
                .searchAnywhere(ex.path("searchAnywhere").asBoolean(false)).region(ex.path("region").asText(null))
                .environment(ex.path("environment").asText(null));
        List<ResolvedField> fields = new ArrayList<>(fields(ex.path("fields")));
        ex.path("sources").fields().forEachRemaining(e -> {
            AttributeRole role = AttributeRole.valueOf(e.getKey().toUpperCase(Locale.ROOT));
            e.getValue().forEach(v -> fields.add(new ResolvedField(e.getKey(), v.asText(), role)));
        });
        JsonNode id = ex.path("identifier");
        if (id.has("value")) {
            AttributeRole role = AttributeRole.valueOf(id.path("role").asText("correlation_id").toUpperCase(Locale.ROOT));
            b.identifier(new Identifier(role, id.path("value").asText()));
            if (id.has("field")) {
                fields.add(new ResolvedField(id.path("field").asText(), "{identifier}", role));
            }
        }
        if (ex.has("systems")) {
            List<ResolvedField> shared = fields(ex.path("shared"));
            List<List<ResolvedField>> groups = new ArrayList<>();
            ex.path("systems").forEach(s -> {
                List<ResolvedField> group = new ArrayList<>(shared);
                group.addAll(fields(s));
                groups.add(group);
            });
            b.groups(groups);
        }
        java.util.Map<String, String> variables = new java.util.LinkedHashMap<>();
        tool.path("variables").fields().forEachRemaining(e -> variables.put(e.getKey(), e.getValue().asText()));
        b.variables(variables);
        List<String> services = new ArrayList<>();
        ex.path("services").forEach(s -> services.add(s.asText()));
        JsonNode window = ex.path("window");
        b.fields(fields).services(services).window(Instant.parse(window.path("from").asText("2026-11-09T10:00:00Z")),
                Instant.parse(window.path("to").asText("2026-11-09T11:00:00Z")));
        return b.build();
    }

    private static List<ResolvedField> fields(JsonNode node) {
        List<ResolvedField> out = new ArrayList<>();
        node.forEach(f -> out.add(new ResolvedField(f.path("name").asText(), f.path("value").asText(),
                f.has("role") ? AttributeRole.valueOf(f.path("role").asText().toUpperCase(Locale.ROOT)) : null)));
        return out;
    }
}
