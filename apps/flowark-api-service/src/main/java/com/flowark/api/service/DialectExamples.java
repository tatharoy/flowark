package com.flowark.api.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.flowark.model.catalog.DialectExample;
import com.flowark.model.enums.LinkKind;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Reads the golden examples shipped with a vendor dialect file ({@code flowark/dialects/<vendor>/v<major>.examples.yaml}) and
 * offers one link per kind, so the Tools screen can show a user what a built-in link looks like. Only examples that
 * have an expected URL qualify, and the first one of each kind wins. Dialect files added through
 * {@code FLOWARK_DIALECTS_DIR} have no examples here.
 */
@Component
public class DialectExamples {

    private static final Logger LOG = LoggerFactory.getLogger(DialectExamples.class);
    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());

    private final Map<String, List<DialectExample>> cache = new ConcurrentHashMap<>();

    /** One example per link kind for one dialect file of the vendor, in file order; empty when it has none. */
    public List<DialectExample> of(String vendor, int major) {
        return cache.computeIfAbsent(vendor + "@" + major, key -> load(vendor, major));
    }

    private List<DialectExample> load(String vendor, int major) {
        if (!vendor.matches("[a-z0-9-]+")) {
            return List.of();
        }
        String resource = "flowark/dialects/" + vendor + "/v" + major + ".examples.yaml";
        try (InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                return List.of();
            }
            return parse(YAML.readTree(in));
        } catch (IOException | RuntimeException e) {
            LOG.warn("Could not read the examples of dialect {}: {}", vendor, e.getMessage());
            return List.of();
        }
    }

    static List<DialectExample> parse(JsonNode root) {
        Map<LinkKind, DialectExample> byKind = new EnumMap<>(LinkKind.class);
        for (JsonNode example : root.path("examples")) {
            String url = example.path("expect").path("url").asText("");
            String address = example.path("tool").path("address").asText("");
            LinkKind kind = kind(example.path("kind").asText(""));
            if (kind == null || url.isBlank() || address.isBlank() || byKind.containsKey(kind)) {
                continue;
            }
            byKind.put(kind, new DialectExample(kind, example.path("name").asText(""), address,
                    example.path("expect").path("query").asText(""), url));
        }
        return new ArrayList<>(byKind.values());
    }

    private static LinkKind kind(String value) {
        try {
            return LinkKind.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
