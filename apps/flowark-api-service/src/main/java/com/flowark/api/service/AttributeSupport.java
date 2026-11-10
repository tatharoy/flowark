package com.flowark.api.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.flowark.api.catalog.EnvironmentCatalog;
import com.flowark.api.domain.model.Environment;
import com.flowark.api.domain.model.Tool;
import com.flowark.api.domain.repository.ToolRepository;
import com.flowark.api.support.JsonSupport;
import com.flowark.api.support.Suggestions;
import com.flowark.api.support.TextSanitizer;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.AttributeField;
import com.flowark.model.context.Dashboard;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Validates attribute entries and dashboards and stores them in one canonical form: tools and environments are
 * always referenced by id (names given in a request are resolved), so a stored document never depends on names.
 */
@Component
public class AttributeSupport {

    private static final TypeReference<List<AttributeEntry>> ATTRIBUTES = new TypeReference<>() { };
    private static final TypeReference<List<Dashboard>> DASHBOARDS = new TypeReference<>() { };

    private final ToolRepository tools;
    private final EnvironmentCatalog environments;
    private final JsonSupport json;

    public AttributeSupport(ToolRepository tools, EnvironmentCatalog environments, JsonSupport json) {
        this.tools = tools;
        this.environments = environments;
        this.json = json;
    }

    public List<AttributeEntry> read(String stored) {
        List<AttributeEntry> entries = json.read(stored, ATTRIBUTES);
        return entries == null ? List.of() : entries;
    }

    public List<Dashboard> readDashboards(String stored) {
        List<Dashboard> dashboards = json.read(stored, DASHBOARDS);
        return dashboards == null ? List.of() : dashboards;
    }

    /** True when stored attributes or dashboards name the tool. */
    public boolean referencesTool(String storedAttributes, String storedDashboards, Long toolId) {
        return read(storedAttributes).stream().anyMatch(e -> toolId.equals(e.toolId()))
                || readDashboards(storedDashboards).stream().anyMatch(d -> toolId.equals(d.toolId()));
    }

    /** Serialises a list, or returns null when it is empty so the column stays clean. */
    public String store(List<?> values) {
        return values == null || values.isEmpty() ? null : json.write(values);
    }

    /**
     * Checks and canonicalises attribute entries.
     *
     * @param locations the location names of the owning platform, or null when there is no platform to check against
     */
    public List<AttributeEntry> normalize(Long productId, List<AttributeEntry> entries, Set<String> locations) {
        List<AttributeEntry> out = new ArrayList<>();
        if (entries == null) {
            return out;
        }
        for (int i = 0; i < entries.size(); i++) {
            AttributeEntry entry = entries.get(i);
            String path = "attributes[" + i + "]";
            Tool tool = resolveTool(productId, entry.toolId(), entry.tool(), path);
            boolean hasFields = entry.fields() != null && !entry.fields().isEmpty();
            if (!hasFields && tool == null) {
                throw new BadRequestException(path + " needs at least one field or a tool");
            }
            if (tool != null && entry.type() != null && entry.type() != tool.getCategory()) {
                throw new BadRequestException(path + " has type " + entry.type().value() + " but tool '"
                        + tool.getName() + "' is " + tool.getCategory().value());
            }
            List<AttributeField> fields = new ArrayList<>();
            if (hasFields) {
                for (int f = 0; f < entry.fields().size(); f++) {
                    fields.add(normalizeField(productId, entry.fields().get(f), path + ".fields[" + f + "]", locations));
                }
            }
            out.add(new AttributeEntry(entry.type(), tool == null ? null : tool.getId(), null, fields));
        }
        return out;
    }

    private AttributeField normalizeField(Long productId, AttributeField field, String path, Set<String> locations) {
        Environment env = resolveEnvironment(productId, field.environmentId(), field.environment(), path);
        String region = TextSanitizer.clean(field.region());
        checkRegion(env, region, locations, path);
        String value = TextSanitizer.clean(field.value());
        return new AttributeField(null, env == null ? null : env.getId(), region, field.name().trim(),
                value == null ? "" : value, field.role());
    }

    public List<Dashboard> normalizeDashboards(Long productId, List<Dashboard> dashboards, Set<String> locations) {
        List<Dashboard> out = new ArrayList<>();
        if (dashboards == null) {
            return out;
        }
        for (int i = 0; i < dashboards.size(); i++) {
            Dashboard d = dashboards.get(i);
            String path = "dashboards[" + i + "]";
            Tool tool = resolveTool(productId, d.toolId(), d.tool(), path);
            Environment env = resolveEnvironment(productId, d.environmentId(), d.environment(), path);
            String region = TextSanitizer.clean(d.region());
            checkRegion(env, region, locations, path);
            out.add(new Dashboard(TextSanitizer.clean(d.name()), d.url().trim(), TextSanitizer.clean(d.description()),
                    tool == null ? null : tool.getId(), null, env == null ? null : env.getId(), null, region,
                    TextSanitizer.clean(d.workflow())));
        }
        return out;
    }

    private Tool resolveTool(Long productId, Long id, String name, String path) {
        Tool byId = id == null ? null : tools.findByIdAndProductId(id, productId).orElseThrow(
                () -> new BadRequestException(path + ": tool " + id + " does not belong to this product"));
        String cleaned = TextSanitizer.clean(name);
        Tool byName = cleaned == null ? null : tools.findByProductIdAndNameIgnoreCase(productId, cleaned).orElseThrow(
                () -> new BadRequestException(path + ": unknown tool '" + cleaned + "'" + Suggestions.hint(cleaned,
                        tools.findByProductIdOrderByNameAsc(productId).stream().map(Tool::getName).toList())));
        if (byId != null && byName != null && !byId.getId().equals(byName.getId())) {
            throw new BadRequestException(path + ": toolId " + id + " and tool '" + cleaned + "' are different tools");
        }
        return byId != null ? byId : byName;
    }

    private Environment resolveEnvironment(Long productId, Long id, String name, String path) {
        Environment byId = id == null ? null : environments.find(productId, id).orElseThrow(
                () -> new BadRequestException(path + ": environment " + id + " does not belong to this product"));
        String cleaned = TextSanitizer.clean(name);
        Environment byName = cleaned == null ? null : environments.findByName(productId, cleaned).orElseThrow(
                () -> new BadRequestException(path + ": unknown environment '" + cleaned + "'" + Suggestions.hint(cleaned,
                        environments.list(productId).stream().map(Environment::getName).toList())));
        if (byId != null && byName != null && !byId.getId().equals(byName.getId())) {
            throw new BadRequestException(path + ": environmentId " + id + " and environment '" + cleaned
                    + "' are different environments");
        }
        return byId != null ? byId : byName;
    }

    private static void checkRegion(Environment env, String region, Set<String> locations, String path) {
        if (region == null) {
            return;
        }
        if (env != null && !env.isMultiRegion()) {
            throw new BadRequestException(path + ": environment '" + env.getName() + "' is not multi-region, "
                    + "so a region cannot be set");
        }
        if (locations != null && locations.stream().noneMatch(l -> l.equalsIgnoreCase(region))) {
            throw new BadRequestException(path + ": region '" + region + "' is not a location of the platform ("
                    + String.join(", ", locations.stream().map(l -> l.toLowerCase(Locale.ROOT)).toList()) + ")");
        }
    }
}
