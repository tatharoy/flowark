package com.flowark.api.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowark.model.attributes.DetectedField;
import com.flowark.model.attributes.LogSampleResult;
import com.flowark.model.enums.AttributeRole;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Reads a pasted tool sample (an app log line, JSON, an access log, a Kubernetes prefix or a search query) and proposes
 * which fields are attributes and what they mean. Deterministic and rule based: the same input always gives the same
 * output; nothing is stored and no tool is called. Where the proposed fields should be saved is decided by
 * {@link AttributesService}, which knows the stored values and the chosen filters.
 */
@Component
public class AttributeDetector {

    /** The most text a sample may have. */
    public static final int MAX_BYTES = 64 * 1024;

    private static final Pattern PAIR = Pattern.compile(
            "([A-Za-z_@][A-Za-z0-9_.@-]*)\\s*[=:]\\s*(\"([^\"]*)\"|'([^']*)'|([^\\s,;|)\\]]+))");
    private static final Pattern ACCESS = Pattern.compile("^\\S+ \\S+ \\S+ \\[[^\\]]+] \"([A-Z]+) (\\S+) [^\"]*\" (\\d{3})");
    private static final Pattern UUID = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern BUSINESS_ID = Pattern.compile("[A-Za-z]{2,6}-[0-9][0-9A-Za-z-]{3,}");

    /** Name patterns, checked in order; the first match gives the role. The table is data, not code. */
    private static final Map<Pattern, AttributeRole> BY_NAME = new LinkedHashMap<>();

    static {
        rule("^@?(x[_-]?)?(correlation|request|req|trace|transaction[_-]?correlation)[_-]?id$", AttributeRole.CORRELATION_ID);
        rule("^@?(payment|order|transaction|object|business|customer|shipment)[_-]?id$", AttributeRole.OBJECT_ID);
        rule("^(env|environment|deployment\\.environment|environment[_-]?name)$", AttributeRole.ENVIRONMENT_TAG);
        // dotted (k8s.cluster.name) and underscored (Datadog kube_cluster_name, kube_namespace) names alike
        rule("(^|[._])(k8s[._]|kube[._]|kubernetes[._])?cluster([_.-]?name)?$", AttributeRole.CLUSTER);
        rule("(^|[._])namespace([_.-]?name)?$", AttributeRole.NAMESPACE);
        rule("^(aws[_-]?)?region$", AttributeRole.REGION);
        rule("account([_-]?id)?$", AttributeRole.ACCOUNT);
        rule("^(service|service\\.name|service[_-]?name)$", AttributeRole.SERVICE);
        rule("^(app|application|app[_-]?name|container[_-]?name|kubernetes\\.container_name|kubernetes\\.labels\\.app)$",
                AttributeRole.APPLICATION);
        rule("^(index|_index)$", AttributeRole.INDEX);
        rule("^data[_-]?view$", AttributeRole.DATA_VIEW);
        rule("^log[_-]?group$", AttributeRole.LOG_GROUP);
        rule("^(logger|logger[_-]?name|source)$", AttributeRole.LOGGER);
        rule("^(sourcetype|source[_-]?type|stream|log[_-]?stream)$", AttributeRole.STREAM);
        rule("^(level|log[_-]?level|loglevel|severity|status)$", AttributeRole.LEVEL);
        rule("^(message|msg|log)$", AttributeRole.MESSAGE);
        rule("^(@?timestamp|time|ts|@t|date)$", AttributeRole.TIMESTAMP);
    }

    private final ObjectMapper mapper;

    public AttributeDetector(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    private static void rule(String regex, AttributeRole role) {
        BY_NAME.put(Pattern.compile(regex, Pattern.CASE_INSENSITIVE), role);
    }

    /** Reads the sample; fields come back unplaced (no target object) with their role and confidence. */
    public LogSampleResult detect(String sample) {
        String text = sample.strip();
        List<String> warnings = new ArrayList<>();
        Map<String, String> pairs = new LinkedHashMap<>();
        String format;
        if (text.startsWith("{") || text.startsWith("[")) {
            format = "json";
            try {
                flatten("", mapper.readTree(text), pairs);
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                warnings.add("The sample looks like JSON but could not be read; it was read as text instead");
                format = "keyvalue";
                pairs.clear();
                text(text, pairs);
            }
        } else if (ACCESS.matcher(firstLine(text)).find()) {
            format = "access_log";
            access(firstLine(text), pairs);
        } else if (text.contains("|") && text.toLowerCase(Locale.ROOT).contains("where")
                || text.toLowerCase(Locale.ROOT).startsWith("search ") || text.toLowerCase(Locale.ROOT).startsWith("index=")) {
            format = "query";
            text(text, pairs);
        } else if (text.matches("(?s)^\\S+/\\S+\\s.*") && !text.contains("=")) {
            format = "kubernetes_prefix";
            kubernetes(text, pairs);
        } else {
            format = "keyvalue";
            text(text, pairs);
        }
        List<DetectedField> fields = new ArrayList<>();
        pairs.forEach((name, value) -> fields.add(field(name, value)));
        if (fields.isEmpty()) {
            warnings.add("No fields were found in the sample");
        }
        return new LogSampleResult(format, fields, warnings);
    }

    private static String firstLine(String text) {
        int end = text.indexOf('\n');
        return end < 0 ? text : text.substring(0, end);
    }

    private void flatten(String prefix, JsonNode node, Map<String, String> out) {
        if (node.isObject()) {
            node.fields().forEachRemaining(e -> flatten(prefix.isEmpty() ? e.getKey() : prefix + "." + e.getKey(),
                    e.getValue(), out));
        } else if (node.isArray()) {
            if (node.size() > 0) {
                flatten(prefix, node.get(0), out);
            }
        } else if (!prefix.isEmpty() && !node.isNull()) {
            out.putIfAbsent(prefix, node.asText());
        }
    }

    private static void text(String text, Map<String, String> out) {
        Matcher m = PAIR.matcher(text);
        while (m.find()) {
            String value = m.group(3) != null ? m.group(3) : m.group(4) != null ? m.group(4) : m.group(5);
            out.putIfAbsent(m.group(1), value);
        }
    }

    private static void access(String line, Map<String, String> out) {
        Matcher m = ACCESS.matcher(line);
        if (!m.find()) {
            return;
        }
        String[] segments = m.group(2).split("\\?")[0].split("/");
        for (int i = 0; i < segments.length; i++) {
            String s = segments[i];
            if (UUID.matcher(s).matches() || BUSINESS_ID.matcher(s).matches() || s.matches("\\d{5,}")) {
                String owner = i > 0 && !segments[i - 1].isBlank() ? segments[i - 1] : "id";
                out.putIfAbsent(owner.replaceAll("s$", "") + "Id", s);
            }
        }
        Matcher query = PAIR.matcher(m.group(2).contains("?") ? m.group(2).substring(m.group(2).indexOf('?') + 1) : "");
        while (query.find()) {
            out.putIfAbsent(query.group(1), query.group(5) != null ? query.group(5) : query.group(3));
        }
    }

    private static void kubernetes(String text, Map<String, String> out) {
        String[] parts = text.split("\\s+");
        String[] podPath = parts[0].split("/");
        if (podPath.length >= 2) {
            out.putIfAbsent("kubernetes.namespace", podPath[0]);
            out.putIfAbsent("kubernetes.pod", podPath[1]);
        }
        if (parts.length > 1) {
            out.putIfAbsent("kubernetes.container_name", parts[1]);
        }
    }

    private DetectedField field(String name, String value) {
        AttributeRole role = null;
        String reason;
        String confidence;
        for (Map.Entry<Pattern, AttributeRole> rule : BY_NAME.entrySet()) {
            if (rule.getKey().matcher(name).find()) {
                role = rule.getValue();
                break;
            }
        }
        if (role == null) {
            if (UUID.matcher(value).matches() || BUSINESS_ID.matcher(value).matches()) {
                return new DetectedField(name, value, AttributeRole.OBJECT_ID, "confirm",
                        "The value looks like an identifier, but the name does not say which",
                        idValue(AttributeRole.OBJECT_ID, value), null, null, null, "any", null);
            }
            return new DetectedField(name, value, AttributeRole.OTHER, "confirm",
                    "Not recognised; choose what it means or ignore it", value, null, null, null, "any", null);
        }
        if (role == AttributeRole.LEVEL || role == AttributeRole.MESSAGE || role == AttributeRole.TIMESTAMP
                || value.matches("\\d{3}")) {
            confidence = "ignored";
            reason = "Changes with every request, so it is not a fixed attribute";
        } else if (role == AttributeRole.CORRELATION_ID || role == AttributeRole.OBJECT_ID) {
            confidence = "auto";
            reason = "The field name says it carries an identifier";
        } else {
            confidence = "auto";
            reason = "The field name says what it is";
        }
        return new DetectedField(name, value, role, confidence, reason, idValue(role, value), null, null, null, "any",
                null);
    }

    private static String idValue(AttributeRole role, String value) {
        return role == AttributeRole.CORRELATION_ID || role == AttributeRole.OBJECT_ID ? "{identifier}" : value;
    }
}
