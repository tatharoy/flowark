package com.flowark.api.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.flowark.api.catalog.EnvironmentCatalog;
import com.flowark.api.domain.model.Environment;
import com.flowark.api.domain.model.Tool;
import com.flowark.api.catalog.ToolCatalog;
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
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * Validates attribute entries and dashboards and stores them in one canonical form: tools and environments are
 * always referenced by id (names given in a request are resolved), so a stored document never depends on names.
 */
@Component
public class AttributeSupport {

    private static final TypeReference<List<AttributeEntry>> ATTRIBUTES = new TypeReference<>() { };
    private static final TypeReference<List<Dashboard>> DASHBOARDS = new TypeReference<>() { };

    /** Where tool and environment references are looked up: a product's chosen ones, or a whole organization's. */
    private record Lookup(String owner, Function<Long, Optional<Tool>> toolById,
                          Function<String, Optional<Tool>> toolByName, Supplier<List<Tool>> allTools,
                          Function<Long, Optional<Environment>> envById,
                          Function<String, Optional<Environment>> envByName, Supplier<List<Environment>> allEnvs) {
    }

    private final ToolCatalog tools;
    private final EnvironmentCatalog environments;
    private final JsonSupport json;

    public AttributeSupport(ToolCatalog tools, EnvironmentCatalog environments, JsonSupport json) {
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
        return normalize(product(productId), entries, locations);
    }

    /** Checks entries stored on an organization environment or tool: any tool or environment of it may be named. */
    public List<AttributeEntry> normalizeInOrganization(Long organizationId, List<AttributeEntry> entries) {
        return normalize(organization(organizationId), entries, null);
    }

    /** As {@link #normalizeInOrganization(Long, List)}, also checking regions against a platform's locations. */
    public List<AttributeEntry> normalizeInOrganization(Long organizationId, List<AttributeEntry> entries,
                                                        Set<String> locations) {
        return normalize(organization(organizationId), entries, locations);
    }

    /** Checks dashboards stored on an organization platform. */
    public List<Dashboard> normalizeDashboardsInOrganization(Long organizationId, List<Dashboard> dashboards,
                                                             Set<String> locations) {
        return normalizeDashboards(organization(organizationId), dashboards, locations);
    }

    private Lookup product(Long productId) {
        return new Lookup("this product", id -> tools.find(productId, id), n -> tools.findByName(productId, n),
                () -> tools.list(productId), id -> environments.find(productId, id),
                n -> environments.findByName(productId, n), () -> environments.list(productId));
    }

    private Lookup organization(Long organizationId) {
        return new Lookup("the organization", id -> tools.findInOrganization(organizationId, id),
                n -> tools.findByNameInOrganization(organizationId, n), () -> tools.listInOrganization(organizationId),
                id -> environments.findInOrganization(organizationId, id),
                n -> environments.findByNameInOrganization(organizationId, n),
                () -> environments.listInOrganization(organizationId));
    }

    private List<AttributeEntry> normalize(Lookup productId, List<AttributeEntry> entries, Set<String> locations) {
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

    private AttributeField normalizeField(Lookup productId, AttributeField field, String path, Set<String> locations) {
        Environment env = resolveEnvironment(productId, field.environmentId(), field.environment(), path);
        String region = TextSanitizer.clean(field.region());
        checkRegion(env, region, locations, path);
        String value = TextSanitizer.clean(field.value());
        return new AttributeField(null, env == null ? null : env.getId(), region, field.name().trim(),
                value == null ? "" : value, field.role());
    }

    public List<Dashboard> normalizeDashboards(Long productId, List<Dashboard> dashboards, Set<String> locations) {
        return normalizeDashboards(product(productId), dashboards, locations);
    }

    private List<Dashboard> normalizeDashboards(Lookup lookup, List<Dashboard> dashboards, Set<String> locations) {
        List<Dashboard> out = new ArrayList<>();
        if (dashboards == null) {
            return out;
        }
        for (int i = 0; i < dashboards.size(); i++) {
            Dashboard d = dashboards.get(i);
            String path = "dashboards[" + i + "]";
            Tool tool = resolveTool(lookup, d.toolId(), d.tool(), path);
            Environment env = resolveEnvironment(lookup, d.environmentId(), d.environment(), path);
            String region = TextSanitizer.clean(d.region());
            checkRegion(env, region, locations, path);
            out.add(new Dashboard(TextSanitizer.clean(d.name()), d.url().trim(), TextSanitizer.clean(d.description()),
                    tool == null ? null : tool.getId(), null, env == null ? null : env.getId(), null, region,
                    TextSanitizer.clean(d.workflow())));
        }
        return out;
    }

    private static Tool resolveTool(Lookup lookup, Long id, String name, String path) {
        Tool byId = id == null ? null : lookup.toolById().apply(id).orElseThrow(
                () -> new BadRequestException(path + ": tool " + id + " is not used by " + lookup.owner()));
        String cleaned = TextSanitizer.clean(name);
        Tool byName = cleaned == null ? null : lookup.toolByName().apply(cleaned).orElseThrow(
                () -> new BadRequestException(path + ": unknown tool '" + cleaned + "'" + Suggestions.hint(cleaned,
                        lookup.allTools().get().stream().map(Tool::getName).toList())));
        if (byId != null && byName != null && !byId.getId().equals(byName.getId())) {
            throw new BadRequestException(path + ": toolId " + id + " and tool '" + cleaned + "' are different tools");
        }
        return byId != null ? byId : byName;
    }

    private static Environment resolveEnvironment(Lookup lookup, Long id, String name, String path) {
        Environment byId = id == null ? null : lookup.envById().apply(id).orElseThrow(
                () -> new BadRequestException(path + ": environment " + id + " is not used by " + lookup.owner()));
        String cleaned = TextSanitizer.clean(name);
        Environment byName = cleaned == null ? null : lookup.envByName().apply(cleaned).orElseThrow(
                () -> new BadRequestException(path + ": unknown environment '" + cleaned + "'" + Suggestions.hint(cleaned,
                        lookup.allEnvs().get().stream().map(Environment::getName).toList())));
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
