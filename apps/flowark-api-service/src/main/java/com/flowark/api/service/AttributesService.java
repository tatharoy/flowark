package com.flowark.api.service;

import com.flowark.api.catalog.EnvironmentCatalog;
import com.flowark.api.catalog.PlatformCatalog;
import com.flowark.api.domain.model.Environment;
import com.flowark.api.domain.model.Platform;
import com.flowark.api.domain.model.Product;
import com.flowark.api.domain.model.SystemEntity;
import com.flowark.api.domain.model.Tool;
import com.flowark.api.domain.model.ToolEnvironment;
import com.flowark.api.domain.model.Workflow;
import com.flowark.api.domain.repository.SystemRepository;
import com.flowark.api.catalog.ToolCatalog;
import com.flowark.api.domain.repository.WorkflowRepository;
import com.flowark.api.service.ContextResolver.RegionChoice;
import com.flowark.api.service.ContextResolver.Resolved;
import com.flowark.api.service.ContextResolver.Scope;
import com.flowark.api.support.JsonSupport;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.ResourceNotFoundException;
import com.flowark.api.web.mapper.DtoMapper;
import com.flowark.linking.BuildRequest;
import com.flowark.linking.Built;
import com.flowark.linking.Identifier;
import com.flowark.linking.LinkBuilder;
import com.flowark.linking.ResolvedField;
import com.flowark.model.attributes.AttributeChange;
import com.flowark.model.attributes.AttributeChangeError;
import com.flowark.model.attributes.AttributeChangeItem;
import com.flowark.model.attributes.AttributeChangePlan;
import com.flowark.model.attributes.AttributeChangeSet;
import com.flowark.model.attributes.AttributeRow;
import com.flowark.model.attributes.DetectedField;
import com.flowark.model.attributes.EffectiveRow;
import com.flowark.model.attributes.LayerOwner;
import com.flowark.model.attributes.LogSampleRequest;
import com.flowark.model.attributes.LogSampleResult;
import com.flowark.model.attributes.SystemAttributeView;
import com.flowark.model.attributes.ToolQuery;
import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.AttributeField;
import com.flowark.model.context.ContextField;
import com.flowark.model.enums.AttributeRole;
import com.flowark.model.enums.LinkKind;
import com.flowark.model.enums.ToolCategory;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The Attributes and Tools screen: every stored attribute that reaches a system, the merged result with the layer that
 * won, the final query per tool, learning fields from a pasted sample, and changing fields on any object in one step.
 * Read-only towards the tools: no tool is ever called.
 */
@Service
public class AttributesService {

    private static final Pattern FIELD_NAME = Pattern.compile("@?[A-Za-z_][A-Za-z0-9_.-]{0,127}");
    private static final List<String> OWNER_TYPES = List.of("product", "environment", "platform", "system", "workflow",
            "tool", "product_environment", "product_tool", "product_platform");
    private static final List<String> LAYERS = List.of("tool", "environment", "platform", "product", "system", "workflow");

    private final ProductService products;
    private final EnvironmentCatalog environments;
    private final PlatformCatalog platforms;
    private final SystemRepository systems;
    private final WorkflowRepository workflows;
    private final ToolCatalog tools;
    private final EnvironmentService environmentService;
    private final ToolService toolService;
    private final PlatformService platformService;
    private final ContextResolver resolver;
    private final AttributeSupport attributes;
    private final AttributeDetector detector;
    private final InvestigationService investigations;
    private final LinkBuilder builder;
    private final DtoMapper mapper;
    private final JsonSupport json;

    public AttributesService(ProductService products, EnvironmentCatalog environments, PlatformCatalog platforms,
                             SystemRepository systems, WorkflowRepository workflows, ToolCatalog tools,
                             ContextResolver resolver, AttributeSupport attributes, AttributeDetector detector,
                             InvestigationService investigations, LinkBuilder builder, DtoMapper mapper, JsonSupport json,
                             EnvironmentService environmentService, ToolService toolService,
                             PlatformService platformService) {
        this.platformService = platformService;
        this.environmentService = environmentService;
        this.toolService = toolService;
        this.products = products;
        this.environments = environments;
        this.platforms = platforms;
        this.systems = systems;
        this.workflows = workflows;
        this.tools = tools;
        this.resolver = resolver;
        this.attributes = attributes;
        this.detector = detector;
        this.investigations = investigations;
        this.builder = builder;
        this.mapper = mapper;
        this.json = json;
    }

    // ------------------------------------------------------------------------------------------------ views

    /** The name of a system of the product; 404 when it is not one. */
    @Transactional(readOnly = true)
    public String systemName(Long productId, Long systemId) {
        products.require(productId);
        return systems.findByIdAndProductId(systemId, productId)
                .orElseThrow(() -> ResourceNotFoundException.of("System", systemId)).getName();
    }

    /** Everything that reaches one system in an environment. */
    @Transactional(readOnly = true)
    public SystemAttributeView systemView(Long productId, Long systemId, Long environmentId, String region, Long toolId,
                                          Long workflowId, AttributeRole identifierRole, String identifier) {
        Product product = products.require(productId);
        Environment env = environments.require(productId, environmentId);
        SystemEntity system = systems.findByIdAndProductId(systemId, productId)
                .orElseThrow(() -> ResourceNotFoundException.of("System", systemId));
        Workflow workflow = workflowId == null ? null : workflows.findByIdAndProductId(workflowId, productId)
                .orElseThrow(() -> ResourceNotFoundException.of("Workflow", workflowId));
        Platform platform = platforms.find(productId, system.getPlatformId()).orElse(null);
        if (platform == null || !resolver.deployed(system, platform, env)) {
            throw new BadRequestException("System '" + system.getName() + "' is not available in environment "
                    + env.getName());
        }
        RegionChoice choice = resolver.region(env, platform, region);
        List<Tool> covering = resolver.coveringToolIds(product, system, platform).stream()
                .map(id -> tools.find(productId, id).orElse(null)).filter(t -> t != null).toList();
        Tool chosen = toolId == null ? null : tools.find(productId, toolId)
                .orElseThrow(() -> ResourceNotFoundException.of("Tool", toolId));
        List<Tool> selected = chosen != null ? List.of(chosen) : covering;
        Scope scope = new Scope(product, env, platform, system, workflow);
        return view(product, scope, choice, selected, covering, identifierRole, identifier);
    }

    /** What is common to every system: tool, environment, platform and product values, without a system. */
    @Transactional(readOnly = true)
    public SystemAttributeView productView(Long productId, Long toolId, Long environmentId, String region) {
        Product product = products.require(productId);
        Environment env = environments.require(productId, environmentId);
        Tool chosen = toolId == null ? null : tools.find(productId, toolId)
                .orElseThrow(() -> ResourceNotFoundException.of("Tool", toolId));
        List<Tool> all = tools.list(productId);
        RegionChoice choice = resolver.region(env, null, region);
        return view(product, new Scope(product, env, null, null, null), choice, chosen != null ? List.of(chosen) : all, all,
                null, null);
    }

    private SystemAttributeView view(Product product, Scope scope, RegionChoice choice, List<Tool> selected,
                                     List<Tool> covering, AttributeRole identifierRole, String identifier) {
        Environment env = scope.environment();
        List<LayerOwner> layers = layerOwners(scope, selected);
        List<AttributeRow> rows = new ArrayList<>();
        for (Tool tool : selected) {
            collect(rows, "tool", tool.getId(), tool.getName(), tool.getAttributes());
            collect(rows, "tool", "product_tool", tool.getId(), ownName(tool.getName(), product),
                    tools.overrides(product.getId(), tool.getId()));
        }
        collect(rows, "environment", env.getId(), env.getName(), env.getAttributes());
        collect(rows, "environment", "product_environment", env.getId(), ownName(env.getName(), product),
                environments.overrides(product.getId(), env.getId()));
        if (scope.platform() != null) {
            collect(rows, "platform", scope.platform().getId(), scope.platform().getName(),
                    scope.platform().getAttributes());
            collect(rows, "platform", "product_platform", scope.platform().getId(),
                    ownName(scope.platform().getName(), product),
                    platforms.overrides(product.getId(), scope.platform().getId()));
        } else {
            for (Platform p : platforms.list(product.getId())) {
                collect(rows, "platform", p.getId(), p.getName(), p.getAttributes());
            }
        }
        collect(rows, "product", product.getId(), product.getName(), product.getAttributes());
        if (scope.system() != null) {
            collect(rows, "system", scope.system().getId(), scope.system().getName(), scope.system().getAttributes());
        }
        if (scope.workflow() != null) {
            collect(rows, "workflow", scope.workflow().getId(), scope.workflow().getName(),
                    scope.workflow().getAttributes());
        }
        Tool basis = selected.isEmpty() ? null : selected.get(0);
        List<EffectiveRow> effective = new ArrayList<>();
        List<ToolQuery> queries = new ArrayList<>();
        List<String> warnings = new ArrayList<>(choice.warnings());
        Identifier id = identifier == null || identifier.isBlank() ? null : new Identifier(identifierRole, identifier.trim());
        for (Tool tool : selected) {
            Resolved resolved = resolver.resolve(tool, scope, choice.region(), choice.warnings());
            queries.addAll(queriesOf(tool, scope, choice, resolved, id));
            if (tool == basis) {
                effective = effectiveOf(resolved, rows, usedBy(tool, scope, choice, resolved));
                warnings = new ArrayList<>(resolved.warnings());
            }
        }
        rows = statuses(rows, effective, env.getId(), selected);
        List<String> hidden = covering.stream().filter(t -> investigations.kindsOf(t).size() > 0
                && addressOf(t, env).isEmpty()).map(Tool::getName).toList();
        return new SystemAttributeView(scope.system() == null ? null : scope.system().getId(),
                scope.system() == null ? null : scope.system().getName(), env.getId(), choice.region(), layers, rows,
                effective, queries, hidden, warnings);
    }

    private List<LayerOwner> layerOwners(Scope scope, List<Tool> selected) {
        List<LayerOwner> out = new ArrayList<>();
        if (selected.size() == 1) {
            out.add(new LayerOwner("tool", selected.get(0).getId(), selected.get(0).getName()));
        }
        out.add(new LayerOwner("environment", scope.environment().getId(), scope.environment().getName()));
        if (scope.platform() != null) {
            out.add(new LayerOwner("platform", scope.platform().getId(), scope.platform().getName()));
        }
        out.add(new LayerOwner("product", scope.product().getId(), scope.product().getName()));
        if (scope.system() != null) {
            out.add(new LayerOwner("system", scope.system().getId(), scope.system().getName()));
        }
        if (scope.workflow() != null) {
            out.add(new LayerOwner("workflow", scope.workflow().getId(), scope.workflow().getName()));
        }
        return out;
    }

    /** How the product's own entries on an organization environment or tool are named on screen. */
    static String ownName(String item, Product product) {
        return item + " (" + product.getName() + ")";
    }

    private void collect(List<AttributeRow> rows, String layer, Long ownerId, String ownerName, String stored) {
        collect(rows, layer, layer, ownerId, ownerName, stored);
    }

    private void collect(List<AttributeRow> rows, String layer, String ownerType, Long ownerId, String ownerName,
                         String stored) {
        for (AttributeEntry entry : attributes.read(stored)) {
            if (entry.fields() == null) {
                continue;
            }
            String binding = entry.toolId() != null ? "tool" : entry.type() != null ? "type" : "any";
            for (AttributeField f : entry.fields()) {
                rows.add(new AttributeRow(layer, ownerType, ownerId, ownerName, binding, entry.toolId(), entry.type(), f.name(),
                        f.value(), f.role(), f.environmentId(), f.region(), "used"));
            }
        }
    }

    private List<AttributeRow> statuses(List<AttributeRow> rows, List<EffectiveRow> effective, Long environmentId,
                                        List<Tool> selected) {
        List<AttributeRow> out = new ArrayList<>();
        for (AttributeRow r : rows) {
            String status;
            if (r.environmentId() != null && !r.environmentId().equals(environmentId)) {
                status = "other_environment";
            } else if (!appliesToSelected(r, selected)) {
                status = "other_environment".equals(r.status()) ? r.status() : "overridden";
            } else {
                status = effective.stream().anyMatch(e -> e.name().equals(r.name()) && e.value().equals(r.value())
                        && e.layer().equals(r.layer())) ? "used" : "overridden";
            }
            out.add(new AttributeRow(r.layer(), r.ownerType(), r.ownerId(), r.ownerName(), r.binding(), r.toolId(),
                    r.type(), r.name(), r.value(), r.role(), r.environmentId(), r.region(), status));
        }
        return out;
    }

    private static boolean appliesToSelected(AttributeRow r, List<Tool> selected) {
        if (selected.isEmpty() || "any".equals(r.binding())) {
            return true;
        }
        return selected.stream().anyMatch(t -> "tool".equals(r.binding()) ? t.getId().equals(r.toolId())
                : t.getCategory() == r.type());
    }

    private List<EffectiveRow> effectiveOf(Resolved resolved, List<AttributeRow> rows, List<ResolvedField> used) {
        List<EffectiveRow> out = new ArrayList<>();
        for (ContextField f : resolved.fields()) {
            List<String> overridden = rows.stream().filter(r -> r.name().equals(f.fieldName())
                    && !r.layer().equals(f.source()) && LAYERS.indexOf(r.layer()) < LAYERS.indexOf(f.source()))
                    .map(AttributeRow::layer).distinct().toList();
            out.add(new EffectiveRow(f.fieldName(), f.value(), f.role(), f.source(), f.owner(), overridden,
                    used.stream().anyMatch(u -> u.name().equals(f.fieldName()) && u.value().equals(f.value()))));
        }
        return out;
    }

    /** The fields that entered the tool log search, to mark them in the merged list. */
    private List<ResolvedField> usedBy(Tool tool, Scope scope, RegionChoice choice, Resolved resolved) {
        Optional<String> address = addressOf(tool, scope.environment());
        if (address.isEmpty() || !investigations.kindsOf(tool).contains(LinkKind.LOG_SEARCH)) {
            return List.of();
        }
        List<ResolvedField> fields = resolved.fields().stream().map(f -> new ResolvedField(f.fieldName(), f.value(), f.role(),
                f.source(), f.owner())).toList();
        return builder.build(BuildRequest.builder(LinkKind.LOG_SEARCH).vendor(tool.getVendor())
                .toolPattern(tool.getSearchUrlTemplate()).address(address.get()).fields(fields)
                .region(choice.region()).environment(scope.environment().getName()).build()).used();
    }

    private List<ToolQuery> queriesOf(Tool tool, Scope scope, RegionChoice choice, Resolved resolved, Identifier id) {
        List<ToolQuery> out = new ArrayList<>();
        Optional<String> address = addressOf(tool, scope.environment());
        Instant to = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        List<ResolvedField> fields = resolved.fields().stream().map(f -> new ResolvedField(f.fieldName(), f.value(), f.role(),
                f.source(), f.owner())).toList();
        Map<String, String> variables = json.read(tool.getVariables(), new com.fasterxml.jackson.core.type.TypeReference<
                Map<String, String>>() { });
        for (LinkKind kind : investigations.kindsOf(tool)) {
            Built built = builder.build(BuildRequest.builder(kind).vendor(tool.getVendor())
                    .toolPattern(kind == LinkKind.LOG_SEARCH ? tool.getSearchUrlTemplate() : null)
                    .address(address.orElse(null)).fields(fields).identifier(id).window(to.minusSeconds(3600), to)
                    .region(choice.region()).environment(scope.environment().getName())
                    .systemName(scope.system() == null ? null : scope.system().getName()).variables(variables).build());
            out.add(new ToolQuery(tool.getId(), tool.getName(), kind, built.query(), built.url(), built.missing(),
                    built.detail(), built.unresolved().isEmpty() ? List.of()
                    : List.of("Unresolved placeholders: " + String.join(", ", built.unresolved()))));
        }
        return out;
    }

    private static Optional<String> addressOf(Tool tool, Environment env) {
        Optional<String> specific = tool.getEnvironments().stream()
                .filter(te -> te.getEnvironmentId().equals(env.getId())).map(ToolEnvironment::getBaseUrl).findFirst();
        return specific.isPresent() ? specific : Optional.ofNullable(tool.getBaseUrl());
    }

    // ------------------------------------------------------------------------------------------------ detection

    /** Reads a sample and proposes where each field should be saved. Nothing is stored. */
    @Transactional(readOnly = true)
    public LogSampleResult detect(Long productId, LogSampleRequest request) {
        Product product = products.require(productId);
        if (request.sample() == null || request.sample().isBlank()) {
            throw new BadRequestException("The sample must not be empty");
        }
        if (request.sample().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > AttributeDetector.MAX_BYTES) {
            throw new BadRequestException("The sample is larger than 64 KB");
        }
        LogSampleResult raw = detector.detect(request.sample());
        SystemEntity system = request.systemId() == null ? null : systems.findByIdAndProductId(request.systemId(), productId)
                .orElseThrow(() -> ResourceNotFoundException.of("System", request.systemId()));
        Workflow workflow = request.workflowId() == null ? null : workflows.findByIdAndProductId(request.workflowId(),
                productId).orElseThrow(() -> ResourceNotFoundException.of("Workflow", request.workflowId()));
        Environment env = request.environmentId() == null ? null : environments.require(productId, request.environmentId());
        Platform platform = system == null ? null : platforms.find(productId, system.getPlatformId()).orElse(null);
        List<Owner> stored = allOwners(product);
        List<DetectedField> out = new ArrayList<>();
        for (DetectedField f : raw.fields()) {
            out.add("ignored".equals(f.confidence()) ? f : place(f, request, product, system, platform, workflow, env, stored));
        }
        return new LogSampleResult(raw.format(), out, raw.warnings());
    }

    private DetectedField place(DetectedField f, LogSampleRequest request, Product product, SystemEntity system,
                                Platform platform, Workflow workflow, Environment env, List<Owner> stored) {
        String binding = request.toolId() != null ? "tool" : "any";
        for (Owner owner : stored) {
            for (AttributeEntry entry : owner.entries) {
                if (entry.fields() != null && entry.fields().stream().anyMatch(x -> x.name().equals(f.name())
                        && (x.value().equals(f.value()) || "{identifier}".equals(x.value())
                        && f.valueToSave().equals("{identifier}")))) {
                    AttributeField found = entry.fields().stream().filter(x -> x.name().equals(f.name())).findFirst()
                            .orElseThrow();
                    return new DetectedField(f.name(), f.value(), found.role() != null ? found.role() : f.role(), "auto",
                            "Already saved on " + owner.type + " " + owner.name, f.valueToSave(), owner.type, owner.id,
                            owner.name, entry.toolId() != null ? "tool" : entry.type() != null ? "type" : "any",
                            found.environmentId());
                }
            }
        }
        AttributeRole role = f.role();
        String type;
        Long id;
        String name;
        String confidence = f.confidence();
        String reason = f.reason();
        Long envScope = null;
        if (role == AttributeRole.CORRELATION_ID) {
            type = "product";
            id = product.getId();
            name = product.getName();
        } else if (role == AttributeRole.OBJECT_ID) {
            type = workflow != null ? "workflow" : "product";
            id = workflow != null ? workflow.getId() : product.getId();
            name = workflow != null ? workflow.getName() : product.getName();
            if (workflow == null) {
                confidence = "confirm";
                reason = "No workflow was chosen, so the object id is saved on the product";
            }
        } else if (role == AttributeRole.ENVIRONMENT_TAG) {
            Environment match = env != null ? env : environments.list(product.getId()).stream()
                    .filter(e -> e.getName().equalsIgnoreCase(f.value())
                            || e.getLabel() != null && e.getLabel().equalsIgnoreCase(f.value())).findFirst().orElse(null);
            type = match != null ? "environment" : "product";
            id = match != null ? match.getId() : product.getId();
            name = match != null ? match.getName() : product.getName();
            if (match == null) {
                confidence = "confirm";
                reason = "The value does not match an environment";
            } else {
                envScope = match.getId();
            }
        } else if (role == AttributeRole.CLUSTER || role == AttributeRole.NAMESPACE || role == AttributeRole.ACCOUNT
                || role == AttributeRole.REGION) {
            type = platform != null ? "platform" : "product";
            id = platform != null ? platform.getId() : product.getId();
            name = platform != null ? platform.getName() : product.getName();
            if (platform == null) {
                confidence = "confirm";
                reason = "No system was chosen, so there is no platform to save it on";
            }
        } else {
            type = system != null ? "system" : "product";
            id = system != null ? system.getId() : product.getId();
            name = system != null ? system.getName() : product.getName();
            if (system == null && !"confirm".equals(confidence)) {
                confidence = "confirm";
                reason = "No system was chosen, so it is saved on the product";
            }
        }
        return new DetectedField(f.name(), f.value(), role, confidence, reason, f.valueToSave(), type, id, name, binding,
                envScope);
    }

    // ------------------------------------------------------------------------------------------------ changes

    /** One object that can hold attribute entries, with a way to write them back. */
    private static final class Owner {
        private final String type;
        private final Long id;
        private final String name;
        private List<AttributeEntry> entries;
        private final Consumer<String> store;

        private Owner(String type, Long id, String name, List<AttributeEntry> entries, Consumer<String> store) {
            this.type = type;
            this.id = id;
            this.name = name;
            this.entries = entries;
            this.store = store;
        }
    }

    private List<Owner> allOwners(Product product) {
        List<Owner> out = new ArrayList<>();
        out.add(owner("product", product.getId(), product.getName(), product.getAttributes(), product::setAttributes));
        environments.list(product.getId()).forEach(e -> out.add(owner("environment", e.getId(), e.getName(),
                e.getAttributes(), e::setAttributes)));
        platforms.list(product.getId()).forEach(p -> out.add(owner("platform", p.getId(), p.getName(), p.getAttributes(),
                p::setAttributes)));
        systems.findByProductId(product.getId()).forEach(s -> out.add(owner("system", s.getId(), s.getName(),
                s.getAttributes(), s::setAttributes)));
        workflows.findByProductId(product.getId()).forEach(w -> out.add(owner("workflow", w.getId(), w.getName(),
                w.getAttributes(), w::setAttributes)));
        tools.list(product.getId()).forEach(t -> out.add(owner("tool", t.getId(), t.getName(),
                t.getAttributes(), t::setAttributes)));
        environments.list(product.getId()).forEach(e -> out.add(owner("product_environment", e.getId(),
                ownName(e.getName(), product), environments.overrides(product.getId(), e.getId()),
                stored -> environmentService.storeOverrides(product.getId(), e.getId(), stored))));
        platforms.list(product.getId()).stream().filter(p -> p.getOwnerProductId() == null)
                .forEach(p -> out.add(owner("product_platform", p.getId(), ownName(p.getName(), product),
                        platforms.overrides(product.getId(), p.getId()),
                        stored -> platformService.storeOverrides(product.getId(), p.getId(), stored))));
        tools.list(product.getId()).forEach(t -> out.add(owner("product_tool", t.getId(), ownName(t.getName(), product),
                tools.overrides(product.getId(), t.getId()),
                stored -> toolService.storeOverrides(product.getId(), t.getId(), stored))));
        return out;
    }

    private Owner owner(String type, Long id, String name, String stored, Consumer<String> store) {
        return new Owner(type, id, name, new ArrayList<>(attributes.read(stored)), store);
    }

    /** Checks and, unless dryRun, applies the changes together. Nothing is written when any change is invalid. */
    @Transactional
    public AttributeChangePlan changes(Long productId, AttributeChangeSet set, boolean dryRun) {
        Product product = products.require(productId);
        Map<String, Owner> owners = new LinkedHashMap<>();
        allOwners(product).forEach(o -> owners.put(o.type + ":" + o.id, o));
        Set<Long> toolIds = new java.util.HashSet<>();
        tools.list(productId).forEach(t -> toolIds.add(t.getId()));
        Set<Long> environmentIds = new java.util.HashSet<>();
        environments.list(productId).forEach(e -> environmentIds.add(e.getId()));
        List<AttributeChangeItem> items = new ArrayList<>();
        List<AttributeChangeError> errors = new ArrayList<>();
        List<AttributeChange> list = set.changes() == null ? List.of() : set.changes();
        Map<String, Owner> touched = new LinkedHashMap<>();
        for (int i = 0; i < list.size(); i++) {
            AttributeChange c = list.get(i);
            String path = "/changes/" + i;
            String problem = check(c, owners, toolIds, environmentIds);
            if (problem != null) {
                errors.add(new AttributeChangeError(path, problem));
                continue;
            }
            Owner owner = owners.get(c.ownerType() + ":" + c.ownerId());
            String outcome = apply(owner, c);
            touched.put(c.ownerType() + ":" + c.ownerId(), owner);
            items.add(new AttributeChangeItem(c, outcome, owner.name));
        }
        boolean valid = errors.isEmpty();
        if (valid && !dryRun) {
            touched.values().forEach(o -> o.store.accept(attributes.store(o.entries)));
        }
        return new AttributeChangePlan(valid, valid && !dryRun, items, errors);
    }

    private String check(AttributeChange c, Map<String, Owner> owners, Set<Long> toolIds, Set<Long> environmentIds) {
        if (c.action() == null || !List.of("set", "remove").contains(c.action())) {
            return "action must be set or remove";
        }
        if (c.ownerType() == null || !OWNER_TYPES.contains(c.ownerType()) || c.ownerId() == null
                || !owners.containsKey(c.ownerType() + ":" + c.ownerId())) {
            return "Unknown " + c.ownerType() + " " + c.ownerId();
        }
        if (c.name() == null || !FIELD_NAME.matcher(c.name()).matches()) {
            return "Field name '" + c.name() + "' is not valid";
        }
        if ("set".equals(c.action()) && (c.value() == null || c.value().length() > 500)) {
            return "A value of at most 500 characters is needed";
        }
        String binding = c.binding() == null ? "any" : c.binding();
        if (!List.of("any", "type", "tool").contains(binding)) {
            return "binding must be any, type or tool";
        }
        if ("tool".equals(binding) && (c.toolId() == null || !toolIds.contains(c.toolId()))) {
            return "Tool " + c.toolId() + " is not used by this product";
        }
        if ("type".equals(binding) && c.type() == null) {
            return "A tool type is needed when binding is type";
        }
        if (c.environmentId() != null && !environmentIds.contains(c.environmentId())) {
            return "Environment " + c.environmentId() + " is not used by this product";
        }
        return null;
    }

    private String apply(Owner owner, AttributeChange c) {
        String binding = c.binding() == null ? "any" : c.binding();
        Long toolId = "tool".equals(binding) ? c.toolId() : null;
        ToolCategory type = "type".equals(binding) ? c.type() : null;
        int entryIndex = -1;
        for (int i = 0; i < owner.entries.size(); i++) {
            AttributeEntry e = owner.entries.get(i);
            if (java.util.Objects.equals(e.toolId(), toolId) && java.util.Objects.equals(e.type(), type)) {
                entryIndex = i;
                break;
            }
        }
        List<AttributeField> fields = new ArrayList<>(entryIndex < 0 || owner.entries.get(entryIndex).fields() == null
                ? List.of() : owner.entries.get(entryIndex).fields());
        int at = -1;
        for (int i = 0; i < fields.size(); i++) {
            AttributeField f = fields.get(i);
            if (f.name().equals(c.name()) && java.util.Objects.equals(f.environmentId(), c.environmentId())
                    && java.util.Objects.equals(f.region(), c.region())) {
                at = i;
                break;
            }
        }
        String outcome;
        if ("remove".equals(c.action())) {
            if (at < 0) {
                return "unchanged";
            }
            fields.remove(at);
            outcome = "delete";
        } else {
            AttributeField next = new AttributeField(null, c.environmentId(), c.region(), c.name(), c.value(), c.role());
            if (at < 0) {
                fields.add(next);
                outcome = "create";
            } else if (fields.get(at).value().equals(c.value()) && java.util.Objects.equals(fields.get(at).role(), c.role())) {
                return "unchanged";
            } else {
                fields.set(at, next);
                outcome = "update";
            }
        }
        AttributeEntry entry = new AttributeEntry(type, toolId, null, fields);
        if (entryIndex >= 0) {
            if (fields.isEmpty() && toolId == null) {
                owner.entries.remove(entryIndex);
            } else {
                owner.entries.set(entryIndex, entry);
            }
        } else {
            owner.entries.add(entry);
        }
        return outcome;
    }

    /** Lowercase helper for tests and callers that compare names. */
    static String lower(String text) {
        return text == null ? null : text.toLowerCase(Locale.ROOT);
    }
}
