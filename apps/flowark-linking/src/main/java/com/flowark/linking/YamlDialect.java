package com.flowark.linking;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowark.model.enums.AttributeRole;
import com.flowark.model.enums.HostingKind;
import com.flowark.model.enums.LinkKind;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** A dialect read from a YAML file (see {@code flowark-dialects}). Immutable. */
public final class YamlDialect implements Dialect {

    private static final int FORMAT_VERSION = 1;

    private final String vendor;
    private final String label;
    private final String version;
    private final int major;
    private final List<String> aliases;
    private final Map<AttributeRole, String> roleFields;
    private final Set<AttributeRole> sourceRoles;
    private final List<String> errorValues;
    private final Map<String, String> variables;
    private final Map<LinkKind, KindSpec> kinds;
    private final List<Hosting> hostings;

    private YamlDialect(String vendor, String label, String version, List<String> aliases,
                        Map<AttributeRole, String> roleFields, Set<AttributeRole> sourceRoles, List<String> errorValues,
                        Map<String, String> variables, Map<LinkKind, KindSpec> kinds, List<Hosting> hostings) {
        this.vendor = vendor;
        this.label = label;
        this.version = version;
        this.major = Integer.parseInt(version.split("\\.")[0]);
        this.aliases = aliases;
        this.roleFields = roleFields;
        this.sourceRoles = sourceRoles;
        this.errorValues = errorValues;
        this.variables = variables;
        this.kinds = kinds;
        this.hostings = hostings;
    }

    /** Reads one dialect; {@code origin} names the file in error messages. */
    public static YamlDialect parse(JsonNode root, String origin) {
        try {
            int format = root.path("formatVersion").asInt(0);
            if (format != FORMAT_VERSION) {
                throw new IllegalArgumentException("unsupported formatVersion " + format);
            }
            String vendor = required(root, "vendor").toLowerCase(Locale.ROOT);
            String version = required(root, "version");
            if (!version.matches("\\d+\\.\\d+\\.\\d+")) {
                throw new IllegalArgumentException("version must look like 1.0.0, not " + version);
            }
            Map<AttributeRole, String> roleFields = new EnumMap<>(AttributeRole.class);
            root.path("roleFields").fields().forEachRemaining(e -> roleFields.put(role(e.getKey()), e.getValue().asText()));
            Map<String, String> variables = new LinkedHashMap<>();
            root.path("variables").fields().forEachRemaining(e -> variables.put(e.getKey(), e.getValue().asText()));
            Map<LinkKind, KindSpec> kinds = new EnumMap<>(LinkKind.class);
            root.path("links").fields().forEachRemaining(e -> kinds.put(kind(e.getKey()), spec(e.getValue(), e.getKey())));
            if (kinds.isEmpty()) {
                throw new IllegalArgumentException("a dialect needs at least one link kind under links");
            }
            return new YamlDialect(vendor, root.path("label").asText(vendor), version, strings(root.path("aliases")),
                    roleFields, roles(root.path("sourceRoles")), strings(root.path("errorValues")), variables, kinds,
                    hostings(root.path("hostings")));
        } catch (IllegalArgumentException e) {
            throw new DialectException(origin + ": " + e.getMessage(), e);
        }
    }

    /** The hostings of a file: each needs an id, a kind and a label; at most one is the default. */
    private static List<Hosting> hostings(JsonNode node) {
        List<Hosting> out = new ArrayList<>();
        for (JsonNode h : node) {
            String id = required(h, "id");
            HostingKind kind;
            try {
                kind = HostingKind.valueOf(required(h, "kind").trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("hosting " + id + ": kind must be saas or self_hosted", e);
            }
            List<String> patterns = strings(h.path("addresses"));
            for (String pattern : patterns) {
                try {
                    Pattern.compile(pattern);
                } catch (PatternSyntaxException e) {
                    throw new IllegalArgumentException("hosting " + id + ": invalid address pattern " + pattern, e);
                }
            }
            boolean byDefault = h.path("default").asBoolean(false);
            if (patterns.isEmpty() && !byDefault) {
                throw new IllegalArgumentException("hosting " + id + ": needs addresses or default: true");
            }
            String note = h.path("note").asText("");
            out.add(new Hosting(id, kind, required(h, "label"), note.isBlank() ? null : note, patterns, byDefault));
        }
        if (out.stream().filter(Hosting::byDefault).count() > 1) {
            throw new IllegalArgumentException("only one hosting can be the default");
        }
        return List.copyOf(out);
    }

    private static KindSpec spec(JsonNode n, String kindName) {
        JsonNode clause = n.path("clause");
        Map<String, String> escape = new LinkedHashMap<>();
        clause.path("escape").fields().forEachRemaining(e -> escape.put(e.getKey(), e.getValue().asText()));
        for (String key : escape.keySet()) {
            if (key.length() != 1) {
                throw new IllegalArgumentException(kindName + ": escape keys must be one character, not '" + key + "'");
            }
        }
        String pattern = n.path("url").path("pattern").isMissingNode() ? null : n.path("url").path("pattern").asText();
        UrlEncoding encoding;
        TimeStyle time;
        try {
            encoding = UrlEncoding.parse(n.path("url").path("encoding").asText(null));
            time = TimeStyle.parse(n.path("time").path("style").asText(null));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(kindName + ": unknown time style or url encoding (" + e.getMessage() + ")");
        }
        return new KindSpec(roles(n.path("identifierRoles")), roles(n.path("requiredRoles")), roles(n.path("fieldRoles")),
                roles(n.path("omitRoles")), n.path("queryPrefix").asText(""), n.path("querySuffix").asText(""),
                clause.path("format").asText("{field}={value}"), clause.path("quote").asText(""),
                Collections.unmodifiableMap(escape), n.path("join").asText(" "),
                n.path("anyOf").path("format").asText("({clauses})"), n.path("anyOf").path("join").asText(" OR "),
                n.path("group").path("format").asText("({clauses})"), n.path("list").path("format").asText("{items}"),
                n.path("list").path("join").asText(","), time, pattern, encoding,
                n.path("freeText").path("format").isMissingNode() ? null : n.path("freeText").path("format").asText(),
                n.path("emptyQuery").isMissingNode() ? null : n.path("emptyQuery").asText());
    }

    private static String required(JsonNode root, String key) {
        String value = root.path(key).asText("");
        if (value.isBlank()) {
            throw new IllegalArgumentException("missing " + key);
        }
        return value;
    }

    private static AttributeRole role(String key) {
        try {
            return AttributeRole.valueOf(key.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown role '" + key + "'", e);
        }
    }

    private static LinkKind kind(String key) {
        try {
            return LinkKind.valueOf(key.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown link kind '" + key + "'", e);
        }
    }

    private static Set<AttributeRole> roles(JsonNode node) {
        Set<AttributeRole> out = new LinkedHashSet<>();
        node.forEach(n -> out.add(role(n.asText())));
        return Collections.unmodifiableSet(out);
    }

    private static List<String> strings(JsonNode node) {
        List<String> out = new ArrayList<>();
        node.forEach(n -> out.add(n.asText()));
        return List.copyOf(out);
    }

    @Override
    public String vendor() {
        return vendor;
    }

    @Override
    public String label() {
        return label;
    }

    @Override
    public String version() {
        return version;
    }

    @Override
    public int major() {
        return major;
    }

    @Override
    public List<String> aliases() {
        return aliases;
    }

    @Override
    public Set<LinkKind> kinds() {
        return Collections.unmodifiableSet(kinds.keySet());
    }

    @Override
    public Optional<KindSpec> kind(LinkKind kind) {
        return Optional.ofNullable(kinds.get(kind));
    }

    @Override
    public Optional<String> roleField(AttributeRole role) {
        return Optional.ofNullable(roleFields.get(role));
    }

    @Override
    public Set<AttributeRole> sourceRoles() {
        return sourceRoles;
    }

    @Override
    public List<String> errorValues() {
        return errorValues;
    }

    @Override
    public List<Hosting> hostings() {
        return hostings;
    }

    @Override
    public Map<String, String> variables() {
        return Collections.unmodifiableMap(variables);
    }
}
