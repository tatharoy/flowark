package com.flowark.api.service;

import com.flowark.api.catalog.EnvironmentCatalog;
import com.flowark.api.catalog.PlatformCatalog;
import com.flowark.api.catalog.ToolCatalog;
import com.flowark.api.domain.model.Environment;
import com.flowark.api.domain.model.Platform;
import com.flowark.api.domain.model.Product;
import com.flowark.api.domain.model.SystemEntity;
import com.flowark.api.domain.model.Tool;
import com.flowark.api.domain.model.Workflow;
import com.flowark.api.support.LogText;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.mapper.DtoMapper;
import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.AttributeField;
import com.flowark.model.context.ContextField;
import com.flowark.model.enums.AttributeRole;
import com.flowark.model.platform.Location;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Decides which tools cover a system and which attribute fields each tool is searched with.
 *
 * <p>Layers are applied in the order tool, environment, platform, product, system, workflow; a later layer overrides an
 * earlier one by field name. Inside a layer the most specific entry wins: an entry bound to the tool beats one for
 * the tool's type, which beats an untyped one, and a field scoped to environment and region beats one scoped to
 * the environment, which beats an unscoped one. Equally specific entries with different values raise a warning.
 * Tools and environments belong to the organization; the product's own entries for them are applied right after the
 * organization's, in the same layer, so they win by field name.
 */
@Slf4j
@Component
public class ContextResolver {

    /** The layer a field value came from. */
    public enum Layer {
        TOOL, ENVIRONMENT, PLATFORM, PRODUCT, SYSTEM, WORKFLOW;

        String label() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** What an investigation is looking at; platform, system and workflow may be absent. */
    public record Scope(Product product, Environment environment, Platform platform, SystemEntity system,
                        Workflow workflow) {
    }

    /** The region an investigation uses for one platform, and what to tell the user about the choice. */
    public record RegionChoice(String region, List<String> warnings) {
    }

    /** The fields one tool is searched with. */
    public record Resolved(Tool tool, String region, List<ContextField> fields, List<String> warnings) {
    }

    private record Candidate(AttributeField field, int score) {
    }

    private static final int BOUND_TO_TOOL = 3;

    private final AttributeSupport attributes;
    private final DtoMapper mapper;
    private final ToolCatalog tools;
    private final EnvironmentCatalog environments;
    private final PlatformCatalog platforms;

    public ContextResolver(AttributeSupport attributes, DtoMapper mapper, ToolCatalog tools,
                           EnvironmentCatalog environments, PlatformCatalog platforms) {
        this.platforms = platforms;
        this.attributes = attributes;
        this.mapper = mapper;
        this.tools = tools;
        this.environments = environments;
    }

    /** A system is available in an environment when its platform exists there (no list means everywhere). */
    public boolean available(Platform platform, Environment environment) {
        Set<Long> ids = mapper.environmentIds(platform);
        return ids.isEmpty() || ids.contains(environment.getId());
    }

    /**
     * A system is deployed in an environment when its platform exists there and, if the system limits itself to some
     * environments, when it is one of them.
     */
    public boolean deployed(SystemEntity system, Platform platform, Environment environment) {
        if (platform != null && !available(platform, environment)) {
            return false;
        }
        List<Long> own = mapper.ids(system.getEnvironments());
        return own.isEmpty() || own.contains(environment.getId());
    }

    /**
     * Chooses the region for a multi-region environment: the requested one (which must be a location of the
     * platform) or the platform's default location. Other environments have no region.
     *
     * @throws BadRequestException when the requested region is not a location of the platform
     */
    public RegionChoice region(Environment environment, Platform platform, String requested) {
        List<String> warnings = new ArrayList<>();
        String wanted = requested == null || requested.isBlank() ? null : requested.trim();
        if (!environment.isMultiRegion()) {
            if (wanted != null) {
                warnings.add("Environment " + environment.getName() + " is not multi-region, so region '" + wanted
                        + "' was ignored");
            }
            return new RegionChoice(null, warnings);
        }
        if (platform == null) {
            return new RegionChoice(wanted, warnings);
        }
        List<Location> locations = mapper.toDto(platform).locations();
        if (locations.isEmpty()) {
            return new RegionChoice(null, warnings);
        }
        if (wanted != null) {
            Location match = locations.stream().filter(l -> l.name().equalsIgnoreCase(wanted)).findFirst()
                    .orElseThrow(() -> new BadRequestException("Region '" + wanted + "' is not a location of platform "
                            + platform.getName() + " (" + names(locations) + ")"));
            log.debug("region {} chosen on platform {} as requested", LogText.safe(match.name()), platform.getId());
            return new RegionChoice(match.name(), warnings);
        }
        Optional<Location> fallback = locations.stream().filter(Location::defaultLocation).findFirst();
        if (fallback.isPresent()) {
            log.debug("region {} chosen on platform {}: none requested, default location used",
                    LogText.safe(fallback.get().name()), platform.getId());
            return new RegionChoice(fallback.get().name(), warnings);
        }
        log.debug("no region chosen on platform {}: none requested and no default location", platform.getId());
        warnings.add("No region was requested and platform " + platform.getName() + " has no default location, so "
                + "only fields without a region are used");
        return new RegionChoice(null, warnings);
    }

    private static String names(List<Location> locations) {
        return locations.isEmpty() ? "none defined" : String.join(", ", locations.stream().map(Location::name).toList());
    }

    /**
     * Tools named by the system's and its platform's attributes, else the product's default tool (application
     * systems only), minus the tools the system excludes. External (third-party) systems are never searched unless a
     * tool is named for them.
     */
    public List<Long> coveringToolIds(Product product, SystemEntity system, Platform platform) {
        List<Long> excluded = mapper.ids(system.getExcludedToolIds());
        Set<Long> ids = new LinkedHashSet<>();
        attributes.read(system.getAttributes()).stream().map(AttributeEntry::toolId).filter(Objects::nonNull)
                .forEach(ids::add);
        if (platform != null) {
            attributes.read(platform.getAttributes()).stream().map(AttributeEntry::toolId).filter(Objects::nonNull)
                    .forEach(ids::add);
        }
        boolean external = "external".equals(String.valueOf(mapper.metadata(system.getMetadata()).get("boundary")));
        boolean application = "application".equals(system.getType());
        if (ids.isEmpty() && !external && application && product.getDefaultToolId() != null) {
            ids.add(product.getDefaultToolId());
        }
        ids.removeAll(excluded);
        log.debug("system {} is covered by tools {} (external {}, {} excluded)", system.getId(), ids, external,
                excluded.size());
        return new ArrayList<>(ids);
    }

    /** Merges the layers into the fields the tool is searched with. */
    public Resolved resolve(Tool tool, Scope scope, String region, List<String> inheritedWarnings) {
        Map<String, ContextField> merged = new LinkedHashMap<>();
        Map<String, Integer> rank = new HashMap<>();
        List<String> warnings = new ArrayList<>(inheritedWarnings);
        Long productId = scope.product().getId();
        String own = " (" + scope.product().getName() + ")";
        layer(Layer.TOOL, tool.getAttributes(), tool.getName(), tool, scope, region, merged, rank, warnings);
        layer(Layer.TOOL, tools.overrides(productId, tool.getId()), tool.getName() + own, tool, scope, region, merged,
                rank, warnings);
        layer(Layer.ENVIRONMENT, scope.environment().getAttributes(), scope.environment().getName(), tool, scope, region,
                merged, rank, warnings);
        layer(Layer.ENVIRONMENT, environments.overrides(productId, scope.environment().getId()),
                scope.environment().getName() + own, tool, scope, region, merged, rank, warnings);
        if (scope.platform() != null) {
            layer(Layer.PLATFORM, scope.platform().getAttributes(), scope.platform().getName(), tool, scope, region,
                    merged, rank, warnings);
            layer(Layer.PLATFORM, platforms.overrides(productId, scope.platform().getId()),
                    scope.platform().getName() + own, tool, scope, region, merged, rank, warnings);
        }
        layer(Layer.PRODUCT, scope.product().getAttributes(), scope.product().getName(), tool, scope, region, merged,
                rank, warnings);
        if (scope.system() != null) {
            layer(Layer.SYSTEM, scope.system().getAttributes(), scope.system().getName(), tool, scope, region, merged,
                    rank, warnings);
            legacyMetadata(scope.system(), tool, merged, rank);
        }
        if (scope.workflow() != null) {
            layer(Layer.WORKFLOW, scope.workflow().getAttributes(), scope.workflow().getName(), tool, scope, region,
                    merged, rank, warnings);
        }
        replaceByRole(merged, rank);
        log.debug("resolved tool {} for product {} in environment {} (region {}, platform {}, system {}, workflow {}): "
                + "fields {}, {} warning(s)", tool.getId(), productId, scope.environment().getId(), region,
                scope.platform() == null ? null : scope.platform().getId(),
                scope.system() == null ? null : scope.system().getId(),
                scope.workflow() == null ? null : scope.workflow().getId(), merged.keySet(), warnings.size());
        return new Resolved(tool, region, new ArrayList<>(merged.values()), warnings);
    }

    /** The old system metadata (identifierField, logIndex) still counts: it is shown and used as attributes. */
    private void legacyMetadata(SystemEntity system, Tool tool, Map<String, ContextField> merged,
                                Map<String, Integer> rank) {
        Map<String, Object> metadata = mapper.metadata(system.getMetadata());
        String owner = system.getName() + " (metadata)";
        Object identifier = metadata.get("identifierField");
        if (identifier != null && !identifier.toString().isBlank()
                && merged.values().stream().noneMatch(f -> f.role() == AttributeRole.CORRELATION_ID)) {
            merged.put(identifier.toString(), new ContextField(identifier.toString(), "{identifier}", tool.getCategory(),
                    Layer.SYSTEM.label(), null, true, AttributeRole.CORRELATION_ID, owner));
            rank.put(identifier.toString(), Layer.SYSTEM.ordinal());
        }
        Object index = metadata.get("logIndex");
        if (index != null && !index.toString().isBlank() && !merged.containsKey("index")) {
            merged.put("index", new ContextField("index", index.toString(), tool.getCategory(), Layer.SYSTEM.label(), null,
                    true, AttributeRole.INDEX, owner));
            rank.put("index", Layer.SYSTEM.ordinal());
        }
    }

    /** A field bound to the tool replaces a generic field with the same identifier role; otherwise the later layer wins. */
    private static void replaceByRole(Map<String, ContextField> merged, Map<String, Integer> rank) {
        for (AttributeRole role : List.of(AttributeRole.CORRELATION_ID, AttributeRole.OBJECT_ID)) {
            List<String> names = merged.values().stream().filter(f -> f.role() == role).map(ContextField::fieldName).toList();
            if (names.size() > 1) {
                String keep = names.stream().max(java.util.Comparator.comparingInt(n -> rank.getOrDefault(n, 0))).orElseThrow();
                names.stream().filter(n -> !n.equals(keep)).forEach(merged::remove);
            }
        }
    }

    private void layer(Layer layer, String stored, String owner, Tool tool, Scope scope, String region,
                       Map<String, ContextField> merged, Map<String, Integer> rank, List<String> warnings) {
        Map<String, List<Candidate>> byName = new LinkedHashMap<>();
        for (AttributeEntry entry : attributes.read(stored)) {
            int kind = kind(entry, tool);
            if (kind == 0 || entry.fields() == null) {
                continue;
            }
            for (AttributeField field : entry.fields()) {
                if (!applies(field, scope.environment(), region)) {
                    continue;
                }
                int score = kind * 10 + (field.environmentId() != null ? 2 : 0) + (field.region() != null ? 1 : 0);
                byName.computeIfAbsent(field.name(), k -> new ArrayList<>()).add(new Candidate(field, score));
            }
        }
        byName.forEach((name, candidates) -> {
            int best = candidates.stream().mapToInt(Candidate::score).max().orElse(0);
            List<Candidate> top = candidates.stream().filter(c -> c.score() == best).toList();
            Set<String> values = new LinkedHashSet<>();
            top.forEach(c -> values.add(c.field().value()));
            if (values.size() > 1) {
                warnings.add("Conflicting values for '" + name + "' in the " + layer.label() + " layer ("
                        + String.join(", ", values) + "); using " + top.get(0).field().value());
            }
            AttributeField chosen = top.get(0).field();
            log.debug("{} layer sets field {} for tool {} (score {}, {} candidate(s), from {})", layer.label(), name,
                    tool.getId(), best, candidates.size(), LogText.safe(owner));
            merged.put(name, new ContextField(name, chosen.value(), tool.getCategory(), layer.label(),
                    chosen.region(), true, chosen.role(), owner));
            rank.put(name, (best / 10 == BOUND_TO_TOOL ? 100 : 0) + layer.ordinal());
        });
    }

    /** 3 = bound to the tool, 2 = for the tool's type, 1 = untyped base, 0 = not for this tool. */
    private static int kind(AttributeEntry entry, Tool tool) {
        if (entry.toolId() != null) {
            return entry.toolId().equals(tool.getId()) ? 3 : 0;
        }
        if (entry.type() == null) {
            return 1;
        }
        return entry.type() == tool.getCategory() ? 2 : 0;
    }

    private static boolean applies(AttributeField field, Environment environment, String region) {
        boolean environmentOk = field.environmentId() == null || field.environmentId().equals(environment.getId());
        boolean regionOk = field.region() == null || region != null && field.region().equalsIgnoreCase(region);
        return environmentOk && regionOk;
    }
}
