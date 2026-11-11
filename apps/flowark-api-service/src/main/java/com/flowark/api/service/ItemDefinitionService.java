package com.flowark.api.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.json.JsonReadFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowark.api.definition.DefinitionApplier;
import com.flowark.api.definition.DefinitionApplier.ItemOutcome;
import com.flowark.api.definition.DefinitionExporter;
import com.flowark.api.definition.DefinitionSchemaValidator;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.ConflictException;
import com.flowark.api.web.exception.ResourceNotFoundException;
import com.flowark.model.common.FieldErrorDetail;
import com.flowark.model.configuration.ConfigurationIssue;
import com.flowark.model.definition.DefinitionItem;
import com.flowark.model.definition.DefinitionPreview;
import com.flowark.model.definition.DefinitionRequest;
import com.flowark.model.enums.ChangeAction;
import com.flowark.model.enums.ConfigurationMode;
import com.flowark.model.enums.DefinitionKind;
import com.flowark.model.environment.EnvironmentDto;
import com.flowark.model.platform.PlatformDto;
import com.flowark.model.tool.ToolDto;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

/**
 * Platforms, systems and workflows as JSON, one kind at a time: the same objects as in the product definition
 * document (names instead of ids, no generated fields), read, validated and applied as a whole list or one item.
 * Every item is checked against its part of the product definition schema first, then applied through the normal
 * services, so every rule of the individual APIs holds. Validation and dry runs never write.
 */
@Service
@Transactional
public class ItemDefinitionService {

    /** What the list covers; the scope id is an organization for {@link #ORGANIZATION_PLATFORM}, else a product. */
    public enum Kind {
        ORGANIZATION_PLATFORM("platform", DefinitionKind.PLATFORM),
        PRODUCT_PLATFORM("platform", DefinitionKind.PLATFORM),
        SYSTEM("system", DefinitionKind.SYSTEM),
        WORKFLOW("workflow", DefinitionKind.WORKFLOW);

        private final String schemaDef;
        private final DefinitionKind definitionKind;

        Kind(String schemaDef, DefinitionKind definitionKind) {
            this.schemaDef = schemaDef;
            this.definitionKind = definitionKind;
        }
    }

    private static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final Pattern ITEM_POINTER = Pattern.compile("^/(?:platforms|systems|workflows)(?:/(\\d+)(.*))?$");

    private final ObjectMapper mapper = JsonMapper.builder()
            .enable(JsonReadFeature.ALLOW_JAVA_COMMENTS)
            .enable(JsonReadFeature.ALLOW_YAML_COMMENTS)
            .enable(JsonReadFeature.ALLOW_TRAILING_COMMA)
            .build();

    private final ProductService products;
    private final OrganizationService organizations;
    private final PlatformService platforms;
    private final SystemService systems;
    private final WorkflowService workflows;
    private final EnvironmentService environments;
    private final ToolService tools;
    private final DefinitionExporter exporter;
    private final DefinitionApplier applier;
    private final DefinitionSchemaValidator schema;

    public ItemDefinitionService(ProductService products, OrganizationService organizations, PlatformService platforms,
                                 SystemService systems, WorkflowService workflows, EnvironmentService environments,
                                 ToolService tools, DefinitionExporter exporter, DefinitionApplier applier,
                                 DefinitionSchemaValidator schema) {
        this.products = products;
        this.organizations = organizations;
        this.platforms = platforms;
        this.systems = systems;
        this.workflows = workflows;
        this.environments = environments;
        this.tools = tools;
        this.exporter = exporter;
        this.applier = applier;
        this.schema = schema;
    }

    // ---- read ---------------------------------------------------------------------------------------------------

    /** Every item of the kind as a JSON list (the product's private platforms only, for {@link Kind#PRODUCT_PLATFORM}). */
    @Transactional(readOnly = true)
    public ArrayNode all(Kind kind, Long scopeId) {
        Names names = names(kind, scopeId);
        ArrayNode out = mapper.createArrayNode();
        for (ObjectNode node : nodes(kind, scopeId)) {
            out.add(named(node, names));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public ObjectNode one(Kind kind, Long scopeId, Long id) {
        Names names = names(kind, scopeId);
        return nodes(kind, scopeId).stream().filter(n -> n.get("id").asLong() == id).findFirst()
                .map(n -> named(n, names)).orElseThrow(() -> ResourceNotFoundException.of(label(kind), id));
    }

    private static String label(Kind kind) {
        return kind.schemaDef.substring(0, 1).toUpperCase() + kind.schemaDef.substring(1);
    }

    private List<ObjectNode> nodes(Kind kind, Long scopeId) {
        return switch (kind) {
            case ORGANIZATION_PLATFORM -> platforms.listInOrganization(scopeId).stream().map(exporter::platform).toList();
            case PRODUCT_PLATFORM -> platforms.list(scopeId).stream().filter(p -> scopeId.equals(p.ownerProductId()))
                    .map(exporter::platform).toList();
            case SYSTEM -> {
                products.require(scopeId);
                yield systems.listAll(scopeId).stream().map(exporter::system).toList();
            }
            default -> {
                products.require(scopeId);
                yield workflows.listAll(scopeId).stream().map(exporter::workflow).toList();
            }
        };
    }

    // ---- validate and apply -------------------------------------------------------------------------------------

    /**
     * Checks a document and reports what applying it would do. Writes nothing.
     *
     * @param itemId the item an edit replaces (the document is then one object), or null for a whole list
     */
    public DefinitionPreview validate(Kind kind, Long scopeId, Long itemId, DefinitionRequest request) {
        return run(kind, scopeId, itemId, request, true);
    }

    /**
     * Applies a document in one transaction, or reports what it would do for a dry run. An invalid document, systems
     * a workflow still lacks (without createMissingSystems) or a sync that would delete without prune are refused and
     * nothing changes.
     */
    public DefinitionPreview apply(Kind kind, Long scopeId, Long itemId, DefinitionRequest request) {
        return run(kind, scopeId, itemId, request, false);
    }

    private DefinitionPreview run(Kind kind, Long scopeId, Long itemId, DefinitionRequest request, boolean validateOnly) {
        requireScope(kind, scopeId);
        if (itemId != null) {
            one(kind, scopeId, itemId);
        }
        ConfigurationMode mode = itemId != null || request.mode() == null ? ConfigurationMode.MERGE : request.mode();
        boolean dryRun = validateOnly || Boolean.TRUE.equals(request.dryRun());
        boolean createMissing = Boolean.TRUE.equals(request.createMissingSystems());
        if (request.content().getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new BadRequestException("The document is larger than 5 MB");
        }
        JsonNode parsed;
        try {
            parsed = mapper.readTree(request.content());
        } catch (JsonProcessingException e) {
            return refuse(kind, mode, dryRun, List.of("The document is not valid JSON: " + e.getOriginalMessage()), dryRun);
        }
        List<String> problems = new ArrayList<>();
        ArrayNode items = items(parsed, itemId, mode, problems);
        if (problems.isEmpty()) {
            for (int i = 0; i < items.size(); i++) {
                for (ConfigurationIssue issue : schema.validateItem(kind.schemaDef, items.get(i))) {
                    problems.add("[" + i + "]" + dotted(issue.pointer()) + ": " + issue.message());
                }
            }
        }
        if (!problems.isEmpty()) {
            return refuse(kind, mode, dryRun, problems, dryRun);
        }
        if (itemId != null) {
            ((ObjectNode) items.get(0)).put("id", itemId);
        }
        ItemOutcome outcome = outcome(kind, scopeId, items, mode, createMissing, request.platformId());
        List<String> errors = outcome.errors().stream().map(ItemDefinitionService::describe).toList();
        List<String> missing = outcome.missingSystems();
        boolean missingStays = !missing.isEmpty() && !createMissing;
        boolean deletes = outcome.items().stream().anyMatch(i -> i.action() == ChangeAction.DELETE);
        if (dryRun || !errors.isEmpty() || missingStays) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        }
        if (!dryRun) {
            if (!errors.isEmpty()) {
                throw new BadRequestException("The definition is invalid; nothing was changed", outcome.errors().stream()
                        .map(e -> new FieldErrorDetail(e.pointer(), describe(e))).toList());
            }
            if (missingStays) {
                throw new ConflictException("The workflow(s) name systems that do not exist yet: "
                        + String.join(", ", missing) + ". Send createMissingSystems with a platformId to create them.",
                        missing);
            }
            if (deletes && !Boolean.TRUE.equals(request.prune())) {
                throw new BadRequestException("Sync would delete " + outcome.items().stream()
                        .filter(i -> i.action() == ChangeAction.DELETE).map(DefinitionItem::name).toList()
                        + " because the document does not list them: confirm with prune=true");
            }
        }
        boolean applied = !dryRun && errors.isEmpty() && !missingStays;
        boolean reportedDryRun = Boolean.TRUE.equals(request.dryRun()) && !validateOnly;
        return new DefinitionPreview(errors.isEmpty(), errors, outcome.items(), missing, mode, reportedDryRun,
                applied);
    }

    private ItemOutcome outcome(Kind kind, Long scopeId, ArrayNode items, ConfigurationMode mode, boolean createMissing,
                                Long platformId) {
        if (kind == Kind.ORGANIZATION_PLATFORM) {
            return applier.applyOrganizationPlatforms(scopeId, items, mode);
        }
        return applier.applyItems(scopeId, kind.definitionKind, items, mode, createMissing, platformId);
    }

    private void requireScope(Kind kind, Long scopeId) {
        if (kind == Kind.ORGANIZATION_PLATFORM) {
            organizations.require(scopeId);
        } else {
            products.require(scopeId);
        }
    }

    private static DefinitionPreview refuse(Kind kind, ConfigurationMode mode, boolean dryRun, List<String> errors,
                                            boolean report) {
        if (!report) {
            throw new BadRequestException("The definition is invalid; nothing was changed",
                    errors.stream().map(e -> new FieldErrorDetail(kind.schemaDef, e)).toList());
        }
        return new DefinitionPreview(false, errors, List.of(), List.of(), mode, dryRun, false);
    }

    /** One object or a list of objects; an edit takes exactly one. */
    private ArrayNode items(JsonNode parsed, Long itemId, ConfigurationMode mode, List<String> problems) {
        ArrayNode items = mapper.createArrayNode();
        if (parsed.isArray()) {
            items.addAll((ArrayNode) parsed);
        } else if (parsed.isObject()) {
            items.add(parsed);
        } else {
            problems.add("The document must be one object or a list of objects");
            return items;
        }
        for (int i = 0; i < items.size(); i++) {
            if (!items.get(i).isObject()) {
                problems.add("[" + i + "]: must be an object");
            }
        }
        if (itemId != null && items.size() != 1) {
            problems.add("Editing one item takes exactly one object");
        } else if (items.isEmpty() && mode != ConfigurationMode.SYNC) {
            problems.add("The list is empty: add at least one object");
        }
        return items;
    }

    private static String dotted(String pointer) {
        if (pointer == null || pointer.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (String part : pointer.substring(1).split("/")) {
            out.append(part.chars().allMatch(Character::isDigit) ? "[" + part + "]" : "." + part);
        }
        return out.toString();
    }

    /** {@code /systems/0/platform} becomes {@code [0].platform}; a suggestion is appended. */
    private static String describe(ConfigurationIssue issue) {
        String pointer = issue.pointer() == null ? "" : issue.pointer();
        Matcher m = ITEM_POINTER.matcher(pointer);
        String where = dotted(pointer);
        if (m.matches()) {
            where = m.group(1) == null ? "" : "[" + m.group(1) + "]" + dotted(m.group(2));
        }
        String text = issue.suggestion() == null ? issue.message() : issue.message() + " " + issue.suggestion();
        return where.isEmpty() ? text : where + ": " + text;
    }

    // ---- ids to names -------------------------------------------------------------------------------------------

    private record Names(Map<Long, String> environments, Map<Long, String> tools, Map<Long, String> platforms,
                         Map<Long, String> systems) {
    }

    private Names names(Kind kind, Long scopeId) {
        Map<Long, String> envs = new HashMap<>();
        Map<Long, String> toolNames = new HashMap<>();
        Map<Long, String> platformNames = new HashMap<>();
        Map<Long, String> systemNames = new HashMap<>();
        if (kind == Kind.ORGANIZATION_PLATFORM) {
            organizations.require(scopeId);
            environments.listInOrganization(scopeId).forEach((EnvironmentDto e) -> envs.put(e.id(), e.name()));
            tools.listInOrganization(scopeId).forEach((ToolDto t) -> toolNames.put(t.id(), t.name()));
        } else {
            products.require(scopeId);
            environments.list(scopeId).forEach(e -> envs.put(e.id(), e.name()));
            tools.list(scopeId).forEach(t -> toolNames.put(t.id(), t.name()));
            platforms.list(scopeId).forEach((PlatformDto p) -> platformNames.put(p.id(), p.name()));
            systems.listAll(scopeId).forEach(s -> systemNames.put(s.id(), s.name()));
        }
        return new Names(envs, toolNames, platformNames, systemNames);
    }

    private static final Set<String> OPAQUE = Set.of("metadata", "request", "response", "correlationMapping", "logHints");

    /** The item without its id and with every reference written as a name. */
    private ObjectNode named(ObjectNode node, Names names) {
        ObjectNode out = mapper.createObjectNode();
        node.fields().forEachRemaining(e -> {
            if (!"id".equals(e.getKey())) {
                put(out, e.getKey(), e.getValue(), names);
            }
        });
        return out;
    }

    private void put(ObjectNode out, String key, JsonNode value, Names names) {
        switch (key) {
            case "platformId" -> out.put("platform", name(names.platforms, value));
            case "toolId" -> out.put("tool", name(names.tools, value));
            case "environmentId" -> out.put("environment", name(names.environments, value));
            case "environments" -> out.set(key, nameList(names.environments, value));
            case "excludedTools" -> out.set(key, nameList(names.tools, value));
            case "systems", "from", "to", "system" -> out.set(key, value.isNumber()
                    ? mapper.getNodeFactory().textNode(name(names.systems, value)) : walk(value, names, key));
            default -> out.set(key, OPAQUE.contains(key) ? value : walk(value, names, key));
        }
    }

    private JsonNode walk(JsonNode value, Names names, String key) {
        if (value.isObject()) {
            return named((ObjectNode) value, names);
        }
        if (value.isArray()) {
            ArrayNode out = mapper.createArrayNode();
            value.forEach(v -> out.add(v.isNumber() && "systems".equals(key)
                    ? mapper.getNodeFactory().textNode(name(names.systems, v)) : walk(v, names, key)));
            return out;
        }
        return value;
    }

    private ArrayNode nameList(Map<Long, String> byId, JsonNode ids) {
        ArrayNode out = mapper.createArrayNode();
        ids.forEach(id -> out.add(name(byId, id)));
        return out;
    }

    private static String name(Map<Long, String> byId, JsonNode id) {
        return byId.getOrDefault(id.asLong(), String.valueOf(id.asLong()));
    }
}
