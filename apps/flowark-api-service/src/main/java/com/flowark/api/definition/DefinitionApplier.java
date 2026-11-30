package com.flowark.api.definition;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowark.api.service.EnvironmentService;
import com.flowark.api.service.PlatformService;
import com.flowark.api.service.ProductService;
import com.flowark.api.service.SystemService;
import com.flowark.api.service.ToolService;
import com.flowark.api.service.WorkflowService;
import com.flowark.api.support.Suggestions;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.ConflictException;
import com.flowark.api.web.exception.ResourceNotFoundException;
import com.flowark.model.configuration.ConfigurationChange;
import com.flowark.model.configuration.ConfigurationIssue;
import com.flowark.model.configuration.ConfigurationPlan;
import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.Dashboard;
import com.flowark.model.definition.DefinitionItem;
import com.flowark.model.enums.ChangeAction;
import com.flowark.model.enums.CloudProvider;
import com.flowark.model.enums.ConfigurationMode;
import com.flowark.model.enums.ConnectionMode;
import com.flowark.model.enums.DefinitionKind;
import com.flowark.model.enums.DeploymentModel;
import com.flowark.model.enums.EntryType;
import com.flowark.model.enums.HttpMethod;
import com.flowark.model.enums.InvestigationMode;
import com.flowark.model.enums.LinkKind;
import com.flowark.model.enums.PlatformType;
import com.flowark.model.enums.Protocol;
import com.flowark.model.enums.ToolCategory;
import com.flowark.model.environment.EnvironmentDto;
import com.flowark.model.environment.EnvironmentRequest;
import com.flowark.model.platform.Location;
import com.flowark.model.platform.PlatformDto;
import com.flowark.model.platform.PlatformRequest;
import com.flowark.model.product.ProductDto;
import com.flowark.model.product.ProductRequest;
import com.flowark.model.system.SystemDto;
import com.flowark.model.system.SystemRequest;
import com.flowark.model.tool.ToolDto;
import com.flowark.model.tool.ToolEnvironmentDto;
import com.flowark.model.tool.ToolRequest;
import com.flowark.model.workflow.ConnectionRequest;
import com.flowark.model.workflow.CorrelationMapping;
import com.flowark.model.workflow.EntryPoint;
import com.flowark.model.workflow.LogHints;
import com.flowark.model.workflow.RequestSpec;
import com.flowark.model.workflow.ResponseSpec;
import com.flowark.model.workflow.WorkflowDetailDto;
import com.flowark.model.workflow.WorkflowRequest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.LongConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Applies a product definition document through the normal services, so every rule of the individual APIs also
 * holds here. References are resolved by id or by name; what was created, updated or deleted is worked out afterwards
 * by comparing the exported document before and after. The caller owns the transaction (and rolls back a dry run).
 */
@Slf4j
@Component
public class DefinitionApplier {

    private static final TypeReference<List<AttributeEntry>> ATTRIBUTES = new TypeReference<>() { };
    private static final TypeReference<List<Dashboard>> DASHBOARDS = new TypeReference<>() { };
    private static final TypeReference<List<Location>> LOCATIONS = new TypeReference<>() { };
    private static final TypeReference<Map<String, Object>> OBJECT_MAP = new TypeReference<>() { };
    private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() { };
    private static final String NAME = "name";
    private static final String DESCRIPTION = "description";

    private final ObjectMapper mapper;
    private final ProductService products;
    private final EnvironmentService environments;
    private final ToolService tools;
    private final PlatformService platforms;
    private final SystemService systems;
    private final WorkflowService workflows;
    private final DefinitionExporter exporter;

    public DefinitionApplier(ObjectMapper mapper, ProductService products, EnvironmentService environments,
                             ToolService tools, PlatformService platforms, SystemService systems,
                             WorkflowService workflows, DefinitionExporter exporter) {
        this.mapper = mapper;
        this.products = products;
        this.environments = environments;
        this.tools = tools;
        this.platforms = platforms;
        this.systems = systems;
        this.workflows = workflows;
        this.exporter = exporter;
    }

    /** Names and ids of one kind of item, as they are during the run. */
    private static final class Registry {
        private final DefinitionKind kind;
        private final Map<String, Long> byName = new LinkedHashMap<>();
        private final Map<Long, String> nameOf = new LinkedHashMap<>();
        private final Set<Long> kept = new HashSet<>();
        private final Map<Long, String> pointers = new HashMap<>();

        Registry(DefinitionKind kind) {
            this.kind = kind;
        }

        void register(Long id, String name) {
            String old = nameOf.put(id, name);
            if (old != null) {
                byName.remove(old.toLowerCase(Locale.ROOT));
            }
            byName.put(name.toLowerCase(Locale.ROOT), id);
        }

        void keep(Long id, String pointer) {
            kept.add(id);
            pointers.put(id, pointer);
        }

        String label() {
            return kind.value();
        }

        /** The item a document entry stands for, or null when it does not exist yet. */
        Long match(JsonNode node, String pointer) {
            JsonNode idNode = node.get("id");
            if (idNode != null) {
                long id = idNode.asLong();
                if (!nameOf.containsKey(id)) {
                    throw new BadRequestException(pointer + ": " + label() + " id " + id
                            + " does not exist in this product");
                }
                return id;
            }
            return byName.get(node.get(NAME).asText().trim().toLowerCase(Locale.ROOT));
        }

        /** Resolves a reference given as an id and/or a name; null when neither is given. */
        Long ref(JsonNode idNode, JsonNode nameNode, String pointer) {
            Long byId = null;
            if (idNode != null && !idNode.isNull()) {
                byId = idNode.asLong();
                if (!nameOf.containsKey(byId)) {
                    throw new BadRequestException(pointer + ": unknown " + label() + " id " + byId);
                }
            }
            Long named = null;
            if (nameNode != null && !nameNode.isNull()) {
                named = byName.get(nameNode.asText().trim().toLowerCase(Locale.ROOT));
                if (named == null) {
                    throw new BadRequestException(pointer + ": unknown " + label() + " '" + nameNode.asText() + "'"
                            + Suggestions.hint(nameNode.asText(), nameOf.values()));
                }
            }
            if (byId != null && named != null && !byId.equals(named)) {
                throw new BadRequestException(pointer + ": the id and the name point to different " + label() + "s");
            }
            return byId != null ? byId : named;
        }

        /** Resolves a reference written either as a number (id) or as text (name). */
        Long ref(JsonNode value, String pointer) {
            return value.isNumber() ? ref(value, null, pointer) : ref(null, value, pointer);
        }
    }

    private static final class Run {
        private final Long productId;
        private final List<ConfigurationIssue> errors = new ArrayList<>();
        private final List<String> warnings = new ArrayList<>();
        private final Registry environments = new Registry(DefinitionKind.ENVIRONMENT);
        private final Registry tools = new Registry(DefinitionKind.TOOL);
        private final Registry platforms = new Registry(DefinitionKind.PLATFORM);
        private final Registry systems = new Registry(DefinitionKind.SYSTEM);
        private final Registry workflows = new Registry(DefinitionKind.WORKFLOW);

        Run(Long productId) {
            this.productId = productId;
        }
    }

    public ConfigurationPlan apply(Long productId, JsonNode document, ConfigurationMode mode, boolean prune,
                                   boolean dryRun) {
        ObjectNode before = exporter.export(productId);
        Run run = new Run(productId);
        before.path("environments").forEach(e -> run.environments.register(e.get("id").asLong(), e.get(NAME).asText()));
        before.path("tools").forEach(e -> run.tools.register(e.get("id").asLong(), e.get(NAME).asText()));
        before.path("platforms").forEach(e -> run.platforms.register(e.get("id").asLong(), e.get(NAME).asText()));
        before.path("systems").forEach(e -> run.systems.register(e.get("id").asLong(), e.get(NAME).asText()));
        before.path("workflows").forEach(e -> run.workflows.register(e.get("id").asLong(), e.get(NAME).asText()));

        if (document.has("id") && document.get("id").asLong() != productId) {
            run.errors.add(new ConfigurationIssue("/id", "The document is for product " + document.get("id").asLong()
                    + " but it is being applied to product " + productId, null));
            return plan(run, mode, dryRun, List.of());
        }
        environments(run, document.path("environments"));
        tools(run, document.path("tools"));
        attributesOfEnvironmentsAndTools(run, document);
        platforms(run, document.path("platforms"));
        systems(run, document.path("systems"));
        workflows(run, document.path("workflows"));
        product(run, document, before);
        if (mode == ConfigurationMode.SYNC && prune) {
            log.debug("definition for product {}: pruning what the document leaves out", productId);
            prune(run);
        }
        if (!run.errors.isEmpty()) {
            log.debug("definition for product {} has {} error(s): {} dry run, changes are rolled back", productId,
                    run.errors.size(), dryRun ? "a" : "not a");
            return plan(run, mode, dryRun, List.of());
        }
        ObjectNode after = exporter.export(productId);
        warnings(run, after);
        List<ConfigurationChange> changes = changes(run, before, after);
        log.debug("definition for product {} (mode {}, prune {}): {} change(s), {} warning(s){}", productId, mode, prune,
                changes.size(), run.warnings.size(), dryRun ? ", dry run: rolled back by the caller" : "");
        return plan(run, mode, dryRun, changes);
    }

    private ConfigurationPlan plan(Run run, ConfigurationMode mode, boolean dryRun, List<ConfigurationChange> changes) {
        boolean valid = run.errors.isEmpty();
        return new ConfigurationPlan(valid, mode, dryRun, valid && !dryRun, changes, run.errors, run.warnings);
    }

    // ---- one kind of item (platforms, systems or workflows) ---------------------------------------------------------

    /** What applying items of one kind did, or would do: problems, systems still missing, and one line per item. */
    public record ItemOutcome(List<ConfigurationIssue> errors, List<String> missingSystems, List<DefinitionItem> items) {
    }

    /**
     * Applies a list of platforms (private to the product), systems or workflows through the normal services. The
     * caller owns the transaction and rolls back a dry run. In sync mode the items of this kind the list leaves out are
     * deleted, subject to the services' own guards (a system in a workflow, a platform that runs systems...). A
     * workflow naming systems that do not exist yet is not applied unless {@code createMissing}; the systems are then
     * created on {@code missingPlatformId} and flagged for review.
     */
    public ItemOutcome applyItems(Long productId, DefinitionKind kind, JsonNode items, ConfigurationMode mode,
                                  boolean createMissing, Long missingPlatformId) {
        ObjectNode before = exporter.export(productId);
        Run run = new Run(productId);
        before.path("environments").forEach(e -> run.environments.register(e.get("id").asLong(), e.get(NAME).asText()));
        before.path("tools").forEach(e -> run.tools.register(e.get("id").asLong(), e.get(NAME).asText()));
        before.path("platforms").forEach(e -> run.platforms.register(e.get("id").asLong(), e.get(NAME).asText()));
        before.path("systems").forEach(e -> run.systems.register(e.get("id").asLong(), e.get(NAME).asText()));
        before.path("workflows").forEach(e -> run.workflows.register(e.get("id").asLong(), e.get(NAME).asText()));
        Set<Long> scope = new HashSet<>();
        String section = kind == DefinitionKind.PLATFORM ? "platforms"
                : kind == DefinitionKind.SYSTEM ? "systems" : "workflows";
        Set<String> sharedNames = new HashSet<>();
        if (kind == DefinitionKind.PLATFORM) {
            platforms.list(productId).stream().filter(p -> productId.equals(p.ownerProductId()))
                    .forEach(p -> scope.add(p.id()));
            platforms.listInOrganization(products.organizationOf(productId))
                    .forEach(p -> sharedNames.add(p.name().toLowerCase(Locale.ROOT)));
        } else {
            before.path(section).forEach(n -> scope.add(n.get("id").asLong()));
        }
        List<String> missing = List.of();
        if (kind == DefinitionKind.WORKFLOW) {
            missing = missingSystems(run, items);
            if (!missing.isEmpty() && !createMissing) {
                log.debug("workflows for product {} name {} unknown system(s); nothing applied", productId,
                        missing.size());
                return new ItemOutcome(List.of(), missing, List.of());
            }
            createMissingSystems(run, missing, missingPlatformId);
        }
        Registry registry = switch (kind) {
            case PLATFORM -> {
                platforms(run, items, sharedNames);
                yield run.platforms;
            }
            case SYSTEM -> {
                systems(run, items);
                yield run.systems;
            }
            default -> {
                workflows(run, items);
                yield run.workflows;
            }
        };
        if (mode == ConfigurationMode.SYNC) {
            registry.nameOf.keySet().stream().filter(id -> !scope.contains(id)).forEach(registry.kept::add);
            switch (kind) {
                case PLATFORM -> pruneKind(run, registry, "/platforms", id -> platforms.delete(productId, id));
                case SYSTEM -> pruneKind(run, registry, "/systems", id -> systems.delete(productId, id));
                default -> pruneKind(run, registry, "/workflows", id -> workflows.delete(productId, id));
            }
        }
        if (!run.errors.isEmpty()) {
            log.debug("applying {} item(s) of kind {} to product {} failed with {} error(s)", items.size(), kind,
                    productId, run.errors.size());
            return new ItemOutcome(run.errors, missing, List.of());
        }
        ObjectNode after = exporter.export(productId);
        List<DefinitionItem> applied = itemChanges(items, registry, before.path(section), after.path(section), scope);
        log.debug("applied {} item(s) of kind {} to product {} (mode {}): {} outcome(s), {} missing system(s)",
                items.size(), kind, productId, mode, applied.size(), missing.size());
        return new ItemOutcome(List.of(), missing, applied);
    }

    /**
     * Applies a list of organization platforms (shared ones) by name, or by {@code id} for an edit. Environments in the
     * list are organization environments. In sync mode the shared platforms the list leaves out are deleted unless a
     * product or a system still uses them.
     */
    public ItemOutcome applyOrganizationPlatforms(Long organizationId, JsonNode items, ConfigurationMode mode) {
        Run run = new Run(null);
        environments.listInOrganization(organizationId).forEach(e -> run.environments.register(e.id(), e.name()));
        platforms.listInOrganization(organizationId).forEach(p -> run.platforms.register(p.id(), p.name()));
        Map<Long, JsonNode> before = new LinkedHashMap<>();
        platforms.listInOrganization(organizationId).forEach(p -> before.put(p.id(), exporter.platform(p)));
        for (int i = 0; i < items.size(); i++) {
            JsonNode node = items.get(i);
            String pointer = "/platforms/" + i;
            guard(run, pointer, () -> {
                Long id = run.platforms.match(node, pointer);
                PlatformRequest request = platformRequest(node, pointer, (v, at) -> run.environments.ref(v, at));
                PlatformDto dto = id == null ? platforms.createInOrganization(organizationId, request)
                        : platforms.updateInOrganization(organizationId, id, request);
                run.platforms.register(dto.id(), dto.name());
                run.platforms.keep(dto.id(), pointer);
            });
        }
        if (mode == ConfigurationMode.SYNC) {
            pruneKind(run, run.platforms, "/platforms", id -> platforms.deleteInOrganization(organizationId, id));
        }
        if (!run.errors.isEmpty()) {
            return new ItemOutcome(run.errors, List.of(), List.of());
        }
        ArrayNode after = mapper.createArrayNode();
        platforms.listInOrganization(organizationId).forEach(p -> after.add(exporter.platform(p)));
        ArrayNode was = mapper.createArrayNode();
        before.values().forEach(was::add);
        return new ItemOutcome(List.of(), List.of(), itemChanges(items, run.platforms, was, after, before.keySet()));
    }

    /** Names a workflow lists (systems, entry point, connection ends) that are not in the inventory, in order. */
    private List<String> missingSystems(Run run, JsonNode workflowItems) {
        Set<String> missing = new LinkedHashSet<>();
        for (JsonNode workflow : workflowItems) {
            List<JsonNode> refs = new ArrayList<>();
            workflow.path("systems").forEach(refs::add);
            refs.add(workflow.path("entryPoint").path("system"));
            workflow.path("connections").forEach(c -> {
                refs.add(c.path("from"));
                refs.add(c.path("to"));
            });
            for (JsonNode ref : refs) {
                if (ref.isTextual() && !run.systems.byName.containsKey(ref.asText().trim().toLowerCase(Locale.ROOT))) {
                    missing.add(ref.asText().trim());
                }
            }
        }
        return new ArrayList<>(missing);
    }

    private void createMissingSystems(Run run, List<String> names, Long platformId) {
        for (String name : names) {
            guard(run, "/systems", () -> {
                if (platformId == null) {
                    throw new BadRequestException("Choose a platform (platformId) for the systems that do not exist yet");
                }
                SystemDto dto = systems.create(run.productId, new SystemRequest(name, null, platformId, "application",
                        List.of(), List.of(), Map.of("needsReview", true), List.of(), List.of()));
                run.systems.register(dto.id(), dto.name());
            });
        }
    }

    /** One line per listed item (create, update or unchanged, with the changed fields) and one per deleted item. */
    private List<DefinitionItem> itemChanges(JsonNode listed, Registry registry, JsonNode before, JsonNode after,
                                             Set<Long> scope) {
        Map<Long, JsonNode> was = new LinkedHashMap<>();
        before.forEach(n -> was.put(n.get("id").asLong(), n));
        Map<Long, JsonNode> now = new LinkedHashMap<>();
        after.forEach(n -> now.put(n.get("id").asLong(), n));
        List<DefinitionItem> out = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (JsonNode item : listed) {
            Long id = registry.byName.get(text(item, NAME).trim().toLowerCase(Locale.ROOT));
            if (id == null || !now.containsKey(id) || !seen.add(id)) {
                continue;
            }
            JsonNode previous = was.get(id);
            JsonNode current = now.get(id);
            if (previous == null) {
                out.add(new DefinitionItem(text(current, NAME), ChangeAction.CREATE, List.of()));
            } else if (previous.equals(current)) {
                out.add(new DefinitionItem(text(current, NAME), ChangeAction.UNCHANGED, List.of()));
            } else {
                out.add(new DefinitionItem(text(current, NAME), ChangeAction.UPDATE, changedFields(previous, current)));
            }
        }
        was.forEach((id, node) -> {
            if (scope.contains(id) && !now.containsKey(id)) {
                out.add(new DefinitionItem(text(node, NAME), ChangeAction.DELETE, List.of("not in the document")));
            }
        });
        return out;
    }

    private static List<String> changedFields(JsonNode before, JsonNode after) {
        Set<String> names = new LinkedHashSet<>();
        before.fieldNames().forEachRemaining(names::add);
        after.fieldNames().forEachRemaining(names::add);
        names.remove("id");
        return names.stream().filter(n -> !java.util.Objects.equals(before.get(n), after.get(n))).toList();
    }

    // ---- guarded steps ------------------------------------------------------------------------------------------

    private static final Pattern LOCATED = Pattern.compile(
            "^(/[^\\s:]*|[A-Za-z]+(?:\\[\\d+])?(?:\\.[A-Za-z]+(?:\\[\\d+])?)*): (.*)$", Pattern.DOTALL);

    private void guard(Run run, String pointer, Runnable step) {
        try {
            step.run();
        } catch (BadRequestException | ConflictException | ResourceNotFoundException | IllegalArgumentException e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            String where = pointer;
            Matcher located = LOCATED.matcher(message);
            if (located.matches()) {
                String path = located.group(1);
                where = path.startsWith("/") ? path : pointer + "/" + path.replace("[", "/").replace("]", "")
                        .replace('.', '/');
                message = located.group(2);
            }
            int hint = message.indexOf(Suggestions.MARKER);
            if (hint >= 0) {
                run.errors.add(new ConfigurationIssue(where, message.substring(0, hint).trim(),
                        message.substring(hint).trim()));
            } else {
                run.errors.add(new ConfigurationIssue(where, message, null));
            }
        }
    }

    private <T> T convert(JsonNode node, Class<T> type) {
        return node == null || node.isNull() ? null : mapper.convertValue(node, type);
    }

    private <T> T convert(JsonNode node, TypeReference<T> type) {
        return node == null || node.isNull() ? null : mapper.convertValue(node, type);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private List<AttributeEntry> attributes(JsonNode node) {
        List<AttributeEntry> entries = convert(node.get("attributes"), ATTRIBUTES);
        return entries == null ? List.of() : entries;
    }

    private List<Dashboard> dashboards(JsonNode node) {
        List<Dashboard> dashboards = convert(node.get("dashboards"), DASHBOARDS);
        return dashboards == null ? List.of() : dashboards;
    }

    private Map<String, Object> metadata(JsonNode node) {
        Map<String, Object> metadata = convert(node.get("metadata"), OBJECT_MAP);
        return metadata == null ? Map.of() : metadata;
    }

    // ---- environments and tools ---------------------------------------------------------------------------------

    private void environments(Run run, JsonNode items) {
        for (int i = 0; i < items.size(); i++) {
            JsonNode node = items.get(i);
            String pointer = "/environments/" + i;
            guard(run, pointer, () -> {
                Long id = run.environments.match(node, pointer);
                EnvironmentRequest request = environmentRequest(node, List.of());
                EnvironmentDto dto = id == null ? environments.create(run.productId, request)
                        : environments.update(run.productId, id, request);
                run.environments.register(dto.id(), dto.name());
                run.environments.keep(dto.id(), pointer);
            });
        }
    }

    private EnvironmentRequest environmentRequest(JsonNode node, List<AttributeEntry> attributes) {
        return new EnvironmentRequest(text(node, NAME), text(node, "label"), node.path("multiRegion").asBoolean(false),
                attributes, metadata(node));
    }

    private void tools(Run run, JsonNode items) {
        for (int i = 0; i < items.size(); i++) {
            JsonNode node = items.get(i);
            String pointer = "/tools/" + i;
            guard(run, pointer, () -> {
                Long id = run.tools.match(node, pointer);
                ToolRequest request = toolRequest(run, node, pointer, List.of());
                ToolDto dto = id == null ? tools.create(run.productId, request) : tools.update(run.productId, id, request);
                run.tools.register(dto.id(), dto.name());
                run.tools.keep(dto.id(), pointer);
            });
        }
    }

    private ToolRequest toolRequest(Run run, JsonNode node, String pointer, List<AttributeEntry> attributes) {
        List<ToolEnvironmentDto> urls = new ArrayList<>();
        JsonNode urlNodes = node.path("urls");
        for (int u = 0; u < urlNodes.size(); u++) {
            JsonNode url = urlNodes.get(u);
            Long environmentId = run.environments.ref(url.get("environmentId"), url.get("environment"),
                    pointer + "/urls/" + u);
            urls.add(new ToolEnvironmentDto(environmentId, url.get("baseUrl").asText()));
        }
        Map<String, String> variables = convert(node.get("variables"), STRING_MAP);
        return new ToolRequest(text(node, NAME), convert(node.get("category"), ToolCategory.class), text(node, "vendor"),
                text(node, "icon"), text(node, "searchUrlTemplate"), variables, attributes, metadata(node), urls,
                text(node, "baseUrl"), linkKinds(node.get("links")));
    }

    private List<LinkKind> linkKinds(JsonNode node) {
        List<LinkKind> out = new ArrayList<>();
        if (node != null && node.isArray()) {
            node.forEach(n -> out.add(convert(n, LinkKind.class)));
        }
        return out;
    }

    /** Attributes name tools and environments, so they are set once everything they can point at exists. */
    private void attributesOfEnvironmentsAndTools(Run run, JsonNode document) {
        JsonNode envNodes = document.path("environments");
        for (int i = 0; i < envNodes.size(); i++) {
            JsonNode node = envNodes.get(i);
            if (node.has("attributes") && run.environments.pointers.containsValue("/environments/" + i)) {
                guard(run, "/environments/" + i, () -> environments.update(run.productId,
                        run.environments.byName.get(text(node, NAME).trim().toLowerCase(Locale.ROOT)),
                        environmentRequest(node, attributes(node))));
            }
        }
        JsonNode toolNodes = document.path("tools");
        for (int i = 0; i < toolNodes.size(); i++) {
            JsonNode node = toolNodes.get(i);
            String pointer = "/tools/" + i;
            if (node.has("attributes") && run.tools.pointers.containsValue(pointer)) {
                guard(run, pointer, () -> tools.update(run.productId,
                        run.tools.byName.get(text(node, NAME).trim().toLowerCase(Locale.ROOT)),
                        toolRequest(run, node, pointer, attributes(node))));
            }
        }
    }

    // ---- platforms and systems ----------------------------------------------------------------------------------

    private void platforms(Run run, JsonNode items) {
        platforms(run, items, Set.of());
    }

    /** @param sharedNames lower-case names of organization platforms; a product definition cannot change those here */
    private void platforms(Run run, JsonNode items, Set<String> sharedNames) {
        for (int i = 0; i < items.size(); i++) {
            JsonNode node = items.get(i);
            String pointer = "/platforms/" + i;
            guard(run, pointer, () -> {
                if (sharedNames.contains(text(node, NAME).trim().toLowerCase(Locale.ROOT))) {
                    throw new BadRequestException("'" + text(node, NAME).trim() + "' is an organization platform: it "
                            + "can only be changed in Organizations, Platforms. Use another name for a private "
                            + "platform.");
                }
                Long id = run.platforms.match(node, pointer);
                PlatformRequest request = platformRequest(node, pointer,
                        (v, at) -> run.environments.ref(v, at));
                PlatformDto dto = id == null ? platforms.create(run.productId, request)
                        : platforms.update(run.productId, id, request);
                run.platforms.register(dto.id(), dto.name());
                run.platforms.keep(dto.id(), pointer);
            });
        }
    }

    private PlatformRequest platformRequest(JsonNode node, String pointer, BiFunction<JsonNode, String, Long> envRef) {
        Set<Long> envIds = new LinkedHashSet<>();
        JsonNode envNodes = node.path("environments");
        for (int e = 0; e < envNodes.size(); e++) {
            envIds.add(envRef.apply(envNodes.get(e), pointer + "/environments/" + e));
        }
        List<Location> locations = convert(node.get("locations"), LOCATIONS);
        return new PlatformRequest(text(node, NAME), text(node, DESCRIPTION),
                convert(node.get("deploymentModel"), DeploymentModel.class),
                convert(node.get("provider"), CloudProvider.class), locations == null ? List.of() : locations,
                convert(node.get("type"), PlatformType.class), envIds, attributes(node), dashboards(node),
                metadata(node));
    }

    private void systems(Run run, JsonNode items) {
        for (int i = 0; i < items.size(); i++) {
            JsonNode node = items.get(i);
            String pointer = "/systems/" + i;
            guard(run, pointer, () -> {
                Long id = run.systems.match(node, pointer);
                Long platformId = run.platforms.ref(node.get("platformId"), node.get("platform"), pointer + "/platform");
                SystemRequest request = new SystemRequest(text(node, NAME), text(node, DESCRIPTION), platformId,
                        text(node, "type"), attributes(node), dashboards(node), metadata(node),
                        refs(run.environments, node.get("environments"), pointer + "/environments"),
                        refs(run.tools, node.get("excludedTools"), pointer + "/excludedTools"));
                SystemDto dto = id == null ? systems.create(run.productId, request)
                        : systems.update(run.productId, id, request);
                run.systems.register(dto.id(), dto.name());
                run.systems.keep(dto.id(), pointer);
            });
        }
    }

    // ---- workflows ----------------------------------------------------------------------------------------------

    private void workflows(Run run, JsonNode items) {
        for (int i = 0; i < items.size(); i++) {
            JsonNode node = items.get(i);
            String pointer = "/workflows/" + i;
            guard(run, pointer, () -> {
                Long id = run.workflows.match(node, pointer);
                WorkflowRequest request = workflowRequest(run, node, pointer);
                WorkflowDetailDto dto = id == null ? workflows.create(run.productId, request)
                        : workflows.update(run.productId, id, request);
                run.workflows.register(dto.id(), dto.name());
                run.workflows.keep(dto.id(), pointer);
            });
        }
    }

    private WorkflowRequest workflowRequest(Run run, JsonNode node, String pointer) {
        JsonNode entry = node.get("entryPoint");
        EntryPoint entryPoint = new EntryPoint(run.systems.ref(entry.get("system"), pointer + "/entryPoint/system"),
                convert(entry.get("method"), HttpMethod.class), entry.path("endpoint").asText(),
                convert(entry.get("type"), EntryType.class));
        List<Long> systemIds = new ArrayList<>();
        JsonNode systemNodes = node.path("systems");
        for (int s = 0; s < systemNodes.size(); s++) {
            systemIds.add(run.systems.ref(systemNodes.get(s), pointer + "/systems/" + s));
        }
        List<ConnectionRequest> connections = new ArrayList<>();
        JsonNode connectionNodes = node.path("connections");
        for (int c = 0; c < connectionNodes.size(); c++) {
            connections.add(connection(run, connectionNodes.get(c), pointer + "/connections/" + c));
        }
        Set<String> tags = new LinkedHashSet<>();
        node.path("tags").forEach(t -> tags.add(t.asText()));
        return new WorkflowRequest(text(node, NAME), text(node, DESCRIPTION), entryPoint,
                node.path("favorite").asBoolean(false), tags, systemIds, connections, null, attributes(node),
                dashboards(node), metadata(node));
    }

    private ConnectionRequest connection(Run run, JsonNode c, String pointer) {
        ConnectionMode mode = c.has("mode") ? convert(c.get("mode"), ConnectionMode.class) : ConnectionMode.SYNC;
        return new ConnectionRequest(run.systems.ref(c.get("from"), pointer + "/from"),
                run.systems.ref(c.get("to"), pointer + "/to"), convert(c.get("protocol"), Protocol.class), mode,
                text(c, "label"), convert(c.get("request"), RequestSpec.class),
                convert(c.get("response"), ResponseSpec.class),
                convert(c.get("correlationMapping"), CorrelationMapping.class), convert(c.get("logHints"), LogHints.class),
                refs(run.environments, c.get("environments"), pointer + "/environments"));
    }

    /** A list of references (ids or names) to ids; empty when the node is absent. */
    private List<Long> refs(Registry refs, JsonNode node, String pointer) {
        List<Long> out = new ArrayList<>();
        if (node != null && node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                out.add(refs.ref(node.get(i), pointer + "/" + i));
            }
        }
        return out;
    }

    // ---- product ------------------------------------------------------------------------------------------------

    private void product(Run run, JsonNode document, ObjectNode before) {
        guard(run, "/product", () -> {
            ProductDto current = products.get(run.productId);
            Long defaultTool = run.tools.ref(document.get("defaultToolId"), document.get("defaultTool"),
                    "/defaultTool");
            InvestigationMode mode = document.has("investigationModeDefault")
                    ? convert(document.get("investigationModeDefault"), InvestigationMode.class)
                    : current.investigationModeDefault();
            ProductRequest request = new ProductRequest(text(document, "product"), text(document, DESCRIPTION),
                    current.defaultEnvironmentId(), defaultTool != null ? defaultTool : current.defaultToolId(), mode,
                    attributes(document), dashboards(document), metadata(document));
            ProductDto updated = products.update(run.productId, request);
            if (!updated.name().equals(before.path("product").asText())) {
                run.warnings.add("The product was renamed from '" + before.path("product").asText() + "' to '"
                        + updated.name() + "'");
            }
        });
    }

    // ---- sync: delete what the document does not list ---------------------------------------------------------

    private void prune(Run run) {
        pruneKind(run, run.workflows, "/workflows", id -> workflows.delete(run.productId, id));
        pruneKind(run, run.systems, "/systems", id -> systems.delete(run.productId, id));
        pruneKind(run, run.platforms, "/platforms", id -> platforms.delete(run.productId, id));
        pruneKind(run, run.tools, "/tools", id -> tools.delete(run.productId, id));
        pruneKind(run, run.environments, "/environments", id -> environments.delete(run.productId, id));
    }

    private void pruneKind(Run run, Registry registry, String pointer, LongConsumer delete) {
        for (Long id : new ArrayList<>(registry.nameOf.keySet())) {
            if (!registry.kept.contains(id)) {
                String name = registry.nameOf.get(id);
                guard(run, pointer, () -> delete.accept(id));
                registry.byName.remove(name.toLowerCase(Locale.ROOT));
            }
        }
    }

    // ---- plan and warnings --------------------------------------------------------------------------------------

    private List<ConfigurationChange> changes(Run run, ObjectNode before, ObjectNode after) {
        List<ConfigurationChange> out = new ArrayList<>();
        out.add(productChange(before, after));
        addChanges(out, DefinitionKind.ENVIRONMENT, run.environments, before.path("environments"),
                after.path("environments"));
        addChanges(out, DefinitionKind.TOOL, run.tools, before.path("tools"), after.path("tools"));
        addChanges(out, DefinitionKind.PLATFORM, run.platforms, before.path("platforms"), after.path("platforms"));
        addChanges(out, DefinitionKind.SYSTEM, run.systems, before.path("systems"), after.path("systems"));
        addChanges(out, DefinitionKind.WORKFLOW, run.workflows, before.path("workflows"), after.path("workflows"));
        return out;
    }

    private ConfigurationChange productChange(ObjectNode before, ObjectNode after) {
        ObjectNode a = before.deepCopy();
        ObjectNode b = after.deepCopy();
        List.of("environments", "tools", "platforms", "systems", "workflows").forEach(k -> {
            a.remove(k);
            b.remove(k);
        });
        return new ConfigurationChange(DefinitionKind.PRODUCT, after.path("product").asText(),
                a.equals(b) ? ChangeAction.UNCHANGED : ChangeAction.UPDATE, "");
    }

    private void addChanges(List<ConfigurationChange> out, DefinitionKind kind, Registry registry, JsonNode before,
                            JsonNode after) {
        Map<Long, JsonNode> was = new LinkedHashMap<>();
        before.forEach(n -> was.put(n.get("id").asLong(), n));
        Set<Long> present = new HashSet<>();
        for (JsonNode now : after) {
            long id = now.get("id").asLong();
            present.add(id);
            String pointer = registry.pointers.get(id);
            JsonNode previous = was.get(id);
            if (pointer == null && previous != null && previous.equals(now)) {
                continue;
            }
            ChangeAction action = previous == null ? ChangeAction.CREATE
                    : previous.equals(now) ? ChangeAction.UNCHANGED : ChangeAction.UPDATE;
            out.add(new ConfigurationChange(kind, now.get(NAME).asText(), action, pointer));
        }
        was.forEach((id, node) -> {
            if (!present.contains(id)) {
                out.add(new ConfigurationChange(kind, node.get(NAME).asText(), ChangeAction.DELETE, null));
            }
        });
    }

    private void warnings(Run run, ObjectNode after) {
        boolean defaultTool = after.has("defaultToolId");
        Map<Long, JsonNode> platformById = new HashMap<>();
        after.path("platforms").forEach(p -> platformById.put(p.get("id").asLong(), p));
        for (JsonNode system : after.path("systems")) {
            boolean external = "external".equals(system.path("metadata").path("boundary").asText());
            if (!defaultTool && !external && !namesATool(system)
                    && !namesATool(platformById.getOrDefault(system.get("platformId").asLong(), system))) {
                run.warnings.add("System '" + system.get(NAME).asText()
                        + "' names no tool and the product has no default tool, so it cannot be linked");
            }
        }
    }

    private static boolean namesATool(JsonNode owner) {
        for (JsonNode entry : owner.path("attributes")) {
            if (entry.has("toolId")) {
                return true;
            }
        }
        return false;
    }
}
