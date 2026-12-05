package com.flowark.api.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowark.api.domain.model.Connection;
import com.flowark.api.domain.model.SystemEntity;
import com.flowark.api.domain.model.Workflow;
import com.flowark.api.domain.model.WorkflowSystem;
import com.flowark.api.domain.repository.SystemRepository;
import com.flowark.api.domain.repository.WorkflowRepository;
import com.flowark.api.support.JsonSupport;
import com.flowark.api.support.TextSanitizer;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.ConflictException;
import com.flowark.api.web.exception.ResourceNotFoundException;
import com.flowark.api.web.mapper.DtoMapper;
import com.flowark.model.common.PageResponse;
import com.flowark.model.enums.ConnectionMode;
import com.flowark.model.enums.DeploymentModel;
import com.flowark.model.enums.EntryType;
import com.flowark.model.enums.HttpMethod;
import com.flowark.model.topology.NodeLayout;
import com.flowark.model.topology.TopologyEdge;
import com.flowark.model.topology.TopologyLayout;
import com.flowark.model.topology.TopologyNode;
import com.flowark.model.topology.TopologyView;
import com.flowark.model.topology.Viewport;
import com.flowark.model.workflow.AiPromptTemplateDto;
import com.flowark.model.workflow.ConnectionDto;
import com.flowark.model.workflow.ConnectionRequest;
import com.flowark.model.workflow.EntryPoint;
import com.flowark.model.workflow.ImportConnection;
import com.flowark.model.workflow.WorkflowDetailDto;
import com.flowark.model.workflow.WorkflowImportItem;
import com.flowark.model.workflow.WorkflowImportPreview;
import com.flowark.model.workflow.WorkflowImportPreviewItem;
import com.flowark.model.workflow.WorkflowImportRequest;
import com.flowark.model.workflow.WorkflowImportResult;
import com.flowark.model.workflow.WorkflowRequest;
import com.flowark.model.workflow.WorkflowSummaryDto;
import jakarta.persistence.criteria.Predicate;
import jakarta.validation.Validator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@Transactional
public class WorkflowService {

    private static final int MAX_IMPORT_WORKFLOWS = 200;

    private final ProductService products;
    private final WorkflowRepository workflows;
    private final SystemRepository systems;
    private final AttributeSupport attributes;
    private final JsonSupport json;
    private final ObjectMapper objectMapper;
    private final DtoMapper mapper;
    private final Validator validator;
    private final PlatformService platformService;
    private final com.flowark.api.catalog.PlatformCatalog platforms;
    private final com.flowark.api.catalog.EnvironmentCatalog environments;
    private final ContextResolver resolver;

    public WorkflowService(ProductService products, WorkflowRepository workflows, SystemRepository systems,
                           AttributeSupport attributes, JsonSupport json, ObjectMapper objectMapper,
                           DtoMapper mapper, Validator validator, PlatformService platformService,
                           com.flowark.api.catalog.PlatformCatalog platforms,
                           com.flowark.api.catalog.EnvironmentCatalog environments, ContextResolver resolver) {
        this.platforms = platforms;
        this.environments = environments;
        this.resolver = resolver;
        this.validator = validator;
        this.platformService = platformService;
        this.products = products;
        this.workflows = workflows;
        this.systems = systems;
        this.attributes = attributes;
        this.json = json;
        this.objectMapper = objectMapper;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public PageResponse<WorkflowSummaryDto> list(Long productId, String tag, Boolean favorite, HttpMethod entryMethod,
                                                 EntryType entryType, String search, Pageable pageable) {
        products.require(productId);
        Map<Long, String> names = systemNames(productId);
        return Pages.of(workflows.findAll(spec(productId, tag, favorite, entryMethod, entryType, search), pageable),
                w -> mapper.toSummary(w, names.get(w.getEntrySystemId())));
    }

    /** Every workflow of the product in full, ordered by name; used to export the product definition. */
    @Transactional(readOnly = true)
    public List<WorkflowDetailDto> listAll(Long productId) {
        products.require(productId);
        return workflows.findByProductId(productId).stream()
                .sorted(java.util.Comparator.comparing(w -> w.getName().toLowerCase(Locale.ROOT)))
                .map(this::detail).toList();
    }

    @Transactional(readOnly = true)
    public WorkflowDetailDto get(Long productId, Long id) {
        return detail(require(productId, id));
    }

    @Transactional(readOnly = true)
    public Workflow require(Long productId, Long id) {
        products.require(productId);
        return workflows.findByIdAndProductId(id, productId)
                .orElseThrow(() -> ResourceNotFoundException.of("Workflow", id));
    }

    public WorkflowDetailDto create(Long productId, WorkflowRequest request) {
        products.require(productId);
        String name = requireName(request.name());
        if (workflows.existsByProductIdAndNameIgnoreCase(productId, name)) {
            throw new ConflictException("A workflow named '" + name + "' already exists");
        }
        Workflow workflow = new Workflow();
        workflow.setProductId(productId);
        apply(workflow, name, request, true);
        return detail(workflows.saveAndFlush(workflow));
    }

    public WorkflowDetailDto update(Long productId, Long id, WorkflowRequest request) {
        Workflow workflow = require(productId, id);
        String name = requireName(request.name());
        if (workflows.existsByProductIdAndNameIgnoreCaseAndIdNot(productId, name, id)) {
            throw new ConflictException("A workflow named '" + name + "' already exists");
        }
        apply(workflow, name, request, false);
        return detail(workflows.saveAndFlush(workflow));
    }

    public void delete(Long productId, Long id) {
        require(productId, id);
        workflows.deleteById(id);
        workflows.flush();
    }

    public WorkflowSummaryDto setFavorite(Long productId, Long id, boolean favorite) {
        Workflow workflow = require(productId, id);
        workflow.setFavorite(favorite);
        return summary(workflows.save(workflow));
    }

    public WorkflowSummaryDto setTags(Long productId, Long id, Set<String> tags) {
        Workflow workflow = require(productId, id);
        workflow.getTags().clear();
        workflow.getTags().addAll(DtoMapper.cleanTags(tags));
        return summary(workflows.save(workflow));
    }

    @Transactional(readOnly = true)
    public TopologyView topology(Long productId, Long id) {
        return topology(productId, id, null);
    }

    /**
     * The topology; with an environment, a system that is not deployed there is flagged and a call is left out when its own
     * environment list excludes the environment or either of its systems is not deployed there.
     */
    @Transactional(readOnly = true)
    public TopologyView topology(Long productId, Long id, Long environmentId) {
        Workflow workflow = require(productId, id);
        com.flowark.api.domain.model.Environment env = environmentId == null ? null
                : environments.require(productId, environmentId);
        WorkflowDetailDto detail = detail(workflow);
        List<Long> ids = workflow.getSystems().stream().map(ws -> ws.getSystem().getId()).toList();
        List<TopologyLayouter.Edge> edges = workflow.getConnections().stream()
                .map(c -> new TopologyLayouter.Edge(c.getFromSystem().getId(), c.getToSystem().getId())).toList();
        Map<Long, double[]> auto = TopologyLayouter.layout(ids, workflow.getEntrySystemId(), edges);
        Map<Long, NodeLayout> saved = new HashMap<>();
        if (detail.topology() != null && detail.topology().nodes() != null) {
            detail.topology().nodes().forEach(n -> saved.put(n.systemId(), n));
        }
        List<TopologyNode> nodes = new ArrayList<>();
        for (WorkflowSystem ws : workflow.getSystems()) {
            SystemEntity s = ws.getSystem();
            boolean entry = s.getId().equals(workflow.getEntrySystemId());
            NodeLayout layout = saved.get(s.getId());
            double[] position = auto.get(s.getId());
            double x = layout != null ? layout.x() : position[0];
            double y = layout != null ? layout.y() : position[1];
            HttpMethod method = workflow.getEntryMethod();
            nodes.add(new TopologyNode(s.getId(), s.getName(), s.getType(), mapper.boundary(s), entry,
                    entry && method != null ? method.name() : null, entry ? workflow.getEntryEndpoint() : null, x, y,
                    env == null ? null : deployed(productId, s, env), entry ? entryType(workflow).value() : null));
        }
        List<TopologyEdge> topologyEdges = detail.connections().stream()
                .filter(c -> env == null || active(productId, workflow, c, env))
                .map(c -> new TopologyEdge(c.id(), c.fromSystemId(), c.toSystemId(), c.protocol(), c.mode(),
                        c.label(), c.correlationMapping() != null))
                .toList();
        Viewport viewport = detail.topology() != null && detail.topology().viewport() != null
                ? detail.topology().viewport() : new Viewport(0, 0, 1);
        return new TopologyView(workflow.getId(), workflow.getName(), nodes, topologyEdges, viewport);
    }

    private boolean deployed(Long productId, SystemEntity system, com.flowark.api.domain.model.Environment env) {
        com.flowark.api.domain.model.Platform platform = platforms.find(productId, system.getPlatformId()).orElse(null);
        return resolver.deployed(system, platform, env);
    }

    private boolean active(Long productId, Workflow workflow, ConnectionDto c,
                           com.flowark.api.domain.model.Environment env) {
        if (!c.environmentIds().isEmpty() && !c.environmentIds().contains(env.getId())) {
            return false;
        }
        return workflow.getSystems().stream().map(WorkflowSystem::getSystem)
                .filter(s -> s.getId().equals(c.fromSystemId()) || s.getId().equals(c.toSystemId()))
                .allMatch(s -> deployed(productId, s, env));
    }

    public AiPromptTemplateDto promptTemplate() {
        return new AiPromptTemplateDto(PromptTemplates.WORKFLOW_EXTRACTION);
    }

    @Transactional(readOnly = true)
    public WorkflowImportPreview previewImport(Long productId, WorkflowImportRequest request) {
        products.require(productId);
        List<WorkflowImportItem> items = parseImport(request.content());
        Map<String, SystemEntity> inventory = inventory(productId);
        List<WorkflowImportPreviewItem> preview = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            preview.add(previewItem(productId, i, items.get(i), inventory));
        }
        return new WorkflowImportPreview(items.size(), preview);
    }

    public WorkflowImportResult importWorkflows(Long productId, WorkflowImportRequest request) {
        products.require(productId);
        List<WorkflowImportItem> items = parseImport(request.content());
        Map<String, SystemEntity> inventory = inventory(productId);
        Set<Integer> selected = request.selectedIndexes() == null || request.selectedIndexes().isEmpty()
                ? null : new HashSet<>(request.selectedIndexes());
        if (selected != null && selected.stream().anyMatch(i -> i == null || i < 0 || i >= items.size())) {
            throw new BadRequestException("selectedIndexes contains a position outside the imported array");
        }
        List<WorkflowSummaryDto> created = new ArrayList<>();
        List<WorkflowImportPreviewItem> rejected = new ArrayList<>();
        List<String> createdSystems = new ArrayList<>();
        Long fallbackPlatform = null;
        Set<String> namesInBatch = new HashSet<>();
        for (int i = 0; i < items.size(); i++) {
            if (selected != null && !selected.contains(i)) {
                continue;
            }
            WorkflowImportItem item = items.get(i);
            WorkflowImportPreviewItem preview = previewItem(productId, i, item, inventory);
            if (Boolean.TRUE.equals(request.createMissingSystems()) && preview.errors().isEmpty()
                    && !preview.missingSystems().isEmpty()) {
                if (fallbackPlatform == null) {
                    fallbackPlatform = importPlatform(productId, request.platformId());
                }
                for (String missing : preview.missingSystems()) {
                    SystemEntity system = newImportedSystem(productId, missing, fallbackPlatform);
                    inventory.put(key(missing), system);
                    createdSystems.add(system.getName());
                }
                preview = previewItem(productId, i, item, inventory);
            }
            boolean duplicateInBatch = item.name() != null && !namesInBatch.add(item.name().trim().toLowerCase(Locale.ROOT));
            if (!preview.errors().isEmpty() || !preview.missingSystems().isEmpty() || duplicateInBatch) {
                List<String> errors = new ArrayList<>(preview.errors());
                if (duplicateInBatch) {
                    errors.add("Another workflow in this import has the same name");
                }
                log.debug("workflow import item {} rejected for product {}: {} errors, {} missing systems, "
                        + "duplicate in batch: {}", i, productId, errors.size(), preview.missingSystems().size(),
                        duplicateInBatch);
                rejected.add(new WorkflowImportPreviewItem(i, preview.name(), preview.method(), preview.endpoint(),
                        preview.systemCount(), preview.connectionCount(), preview.missingSystems(), errors,
                        preview.entryType()));
                continue;
            }
            WorkflowDetailDto detail = create(productId, toRequest(item, inventory));
            created.add(summary(require(productId, detail.id())));
        }
        log.debug("workflow import for product {}: {} items read, {} created, {} rejected, {} systems created",
                productId, items.size(), created.size(), rejected.size(), createdSystems.size());
        return new WorkflowImportResult(created, rejected, createdSystems);
    }

    private Long importPlatform(Long productId, Long platformId) {
        if (platformId != null) {
            return platformService.require(productId, platformId).getId();
        }
        return platformService.findOrCreate(productId, "Unspecified", DeploymentModel.OTHER).getId();
    }

    private SystemEntity newImportedSystem(Long productId, String name, Long platformId) {
        SystemEntity system = new SystemEntity();
        system.setProductId(productId);
        system.setName(TextSanitizer.clean(name));
        system.setPlatformId(platformId);
        system.setType("application");
        system.setMetadata(mapper.writeMetadata(Map.of("needsReview", true)));
        return systems.save(system);
    }

    private List<WorkflowImportItem> parseImport(String content) {
        JsonNode root;
        try {
            root = objectMapper.readTree(content);
        } catch (JsonProcessingException e) {
            throw new BadRequestException("The content is not valid JSON");
        }
        if (root == null || !root.isArray()) {
            throw new BadRequestException("The JSON must be an array of workflow objects");
        }
        if (root.size() > MAX_IMPORT_WORKFLOWS) {
            throw new BadRequestException("A single import may contain at most " + MAX_IMPORT_WORKFLOWS + " workflows");
        }
        List<WorkflowImportItem> items = new ArrayList<>();
        for (JsonNode node : root) {
            try {
                items.add(objectMapper.treeToValue(node, WorkflowImportItem.class));
            } catch (JsonProcessingException e) {
                throw new BadRequestException("A workflow object in the array is malformed");
            }
        }
        return items;
    }

    private WorkflowImportPreviewItem previewItem(Long productId, int index, WorkflowImportItem item,
                                                  Map<String, SystemEntity> inventory) {
        List<String> errors = new ArrayList<>();
        Set<String> referenced = referencedNames(item);
        List<String> missing = referenced.stream().filter(n -> !inventory.containsKey(key(n))).toList();
        String name = TextSanitizer.clean(item.name());
        if (name == null) {
            errors.add("Workflow name is required");
        } else if (workflows.existsByProductIdAndNameIgnoreCase(productId, name)) {
            errors.add("A workflow named '" + name + "' already exists");
        }
        ImportEntryPointView entry = ImportEntryPointView.of(item);
        if (entry.system() == null || entry.endpoint() == null) {
            errors.add("Entry point needs a system and an endpoint");
        }
        if (entry.type() == EntryType.HTTP && entry.method() == null) {
            errors.add("An http entry point needs a method");
        } else if (entry.type() != EntryType.HTTP && entry.method() != null) {
            errors.add("Only http entry points have a method; this one is " + entry.type().value());
        }
        Set<String> declared = new LinkedHashSet<>();
        if (item.systems() != null) {
            item.systems().stream().map(WorkflowService::key).forEach(declared::add);
        }
        if (item.connections() != null) {
            for (ImportConnection c : item.connections()) {
                if (c.from() == null || c.to() == null || c.protocol() == null) {
                    errors.add("Every connection needs from, to and protocol");
                }
            }
        }
        int systemCount = referenced.size();
        int connectionCount = item.connections() == null ? 0 : item.connections().size();
        if (systemCount == 0) {
            errors.add("The workflow references no systems");
        }
        if (errors.isEmpty() && missing.isEmpty()) {
            validator.validate(toRequest(item, inventory))
                    .forEach(v -> errors.add(v.getPropertyPath() + " " + v.getMessage()));
        }
        return new WorkflowImportPreviewItem(index, name, entry.method(), entry.endpoint(), systemCount,
                connectionCount, missing, errors, entry.type());
    }

    private record ImportEntryPointView(String system, HttpMethod method, String endpoint, EntryType type) {

        static ImportEntryPointView of(WorkflowImportItem item) {
            if (item.entryPoint() == null) {
                return new ImportEntryPointView(null, null, null, EntryType.HTTP);
            }
            String system = TextSanitizer.clean(item.entryPoint().system());
            String endpoint = TextSanitizer.clean(item.entryPoint().endpoint());
            EntryType type = item.entryPoint().type() == null ? EntryType.HTTP : item.entryPoint().type();
            return new ImportEntryPointView(system, item.entryPoint().method(), endpoint, type);
        }
    }

    private static Set<String> referencedNames(WorkflowImportItem item) {
        Set<String> names = new LinkedHashSet<>();
        if (item.entryPoint() != null && item.entryPoint().system() != null) {
            names.add(item.entryPoint().system().trim());
        }
        if (item.systems() != null) {
            item.systems().stream().filter(s -> s != null && !s.isBlank()).map(String::trim).forEach(names::add);
        }
        if (item.connections() != null) {
            for (ImportConnection c : item.connections()) {
                if (c.from() != null && !c.from().isBlank()) {
                    names.add(c.from().trim());
                }
                if (c.to() != null && !c.to().isBlank()) {
                    names.add(c.to().trim());
                }
            }
        }
        Map<String, String> unique = new LinkedHashMap<>();
        names.forEach(n -> unique.putIfAbsent(key(n), n));
        return new LinkedHashSet<>(unique.values());
    }

    private static WorkflowRequest toRequest(WorkflowImportItem item, Map<String, SystemEntity> inventory) {
        List<Long> ids = referencedNames(item).stream().map(n -> inventory.get(key(n)).getId()).toList();
        EntryPoint entry = new EntryPoint(inventory.get(key(item.entryPoint().system())).getId(),
                item.entryPoint().method(), item.entryPoint().endpoint(), item.entryPoint().type());
        List<ConnectionRequest> connections = new ArrayList<>();
        if (item.connections() != null) {
            for (ImportConnection c : item.connections()) {
                connections.add(new ConnectionRequest(inventory.get(key(c.from())).getId(),
                        inventory.get(key(c.to())).getId(), c.protocol(), c.mode(), c.label(), c.request(),
                        c.response(), c.correlationMapping(), c.logHints()));
            }
        }
        return new WorkflowRequest(item.name(), item.description(), entry, item.favorite(), item.tags(), ids,
                connections, null, null, null, null);
    }

    private Map<String, SystemEntity> inventory(Long productId) {
        return systems.findByProductId(productId).stream()
                .collect(Collectors.toMap(s -> key(s.getName()), Function.identity()));
    }

    private static String key(String name) {
        return name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
    }

    private void apply(Workflow workflow, String name, WorkflowRequest request, boolean creating) {
        Long productId = workflow.getProductId();
        List<Long> systemIds = request.systemIds().stream().distinct().toList();
        if (!systemIds.contains(request.entryPoint().systemId())) {
            throw new BadRequestException("The entry point system must be one of the workflow systems");
        }
        Map<Long, SystemEntity> byId = new LinkedHashMap<>();
        for (Long systemId : systemIds) {
            byId.put(systemId, systems.findByIdAndProductId(systemId, productId).orElseThrow(
                    () -> new BadRequestException("System " + systemId + " does not belong to this product")));
        }
        workflow.setName(name);
        workflow.setDescription(TextSanitizer.clean(request.description()));
        EntryType type = request.entryPoint().type() == null ? EntryType.HTTP : request.entryPoint().type();
        if (type == EntryType.HTTP && request.entryPoint().method() == null) {
            throw new BadRequestException("An http entry point needs a method");
        }
        if (type != EntryType.HTTP && request.entryPoint().method() != null) {
            throw new BadRequestException("Only http entry points have a method; this one is " + type.value());
        }
        workflow.setEntrySystemId(request.entryPoint().systemId());
        workflow.setEntryType(type);
        workflow.setEntryMethod(request.entryPoint().method());
        workflow.setEntryEndpoint(requireText(request.entryPoint().endpoint(), "Entry point endpoint"));
        workflow.setFavorite(request.favorite());
        workflow.getTags().clear();
        workflow.getTags().addAll(DtoMapper.cleanTags(request.tags()));
        syncSystems(workflow, byId);
        if (request.connections() != null) {
            syncConnections(workflow, request.connections(), byId);
        } else if (!creating) {
            workflow.getConnections().removeIf(c -> !byId.containsKey(c.getFromSystem().getId())
                    || !byId.containsKey(c.getToSystem().getId()));
        }
        if (request.topology() != null) {
            validateLayout(request.topology(), byId.keySet());
            workflow.setTopology(json.write(request.topology()));
        }
        if (request.attributes() != null) {
            workflow.setAttributes(attributes.store(attributes.normalize(productId, request.attributes(), null)));
        }
        if (request.dashboards() != null) {
            workflow.setDashboards(attributes.store(
                    attributes.normalizeDashboards(productId, request.dashboards(), null)));
        }
        if (request.metadata() != null) {
            workflow.setMetadata(mapper.writeMetadata(request.metadata()));
        }
    }

    private static void validateLayout(TopologyLayout layout, Set<Long> systemIds) {
        if (layout.nodes() != null) {
            for (NodeLayout node : layout.nodes()) {
                if (!systemIds.contains(node.systemId())) {
                    throw new BadRequestException("Topology node " + node.systemId() + " is not a workflow system");
                }
            }
        }
    }

    private static void syncSystems(Workflow workflow, Map<Long, SystemEntity> wanted) {
        Map<Long, WorkflowSystem> existing = workflow.getSystems().stream()
                .collect(Collectors.toMap(ws -> ws.getSystem().getId(), Function.identity()));
        workflow.getSystems().removeIf(ws -> !wanted.containsKey(ws.getSystem().getId()));
        int removed = existing.size() - workflow.getSystems().size();
        int added = 0;
        int order = 0;
        for (Map.Entry<Long, SystemEntity> entry : wanted.entrySet()) {
            WorkflowSystem ws = existing.get(entry.getKey());
            if (ws == null || !workflow.getSystems().contains(ws)) {
                ws = new WorkflowSystem();
                ws.setWorkflow(workflow);
                ws.setSystem(entry.getValue());
                workflow.getSystems().add(ws);
                added++;
            }
            ws.setSortOrder(order++);
        }
        log.debug("workflow {} systems synced: {} added, {} removed, {} in total", workflow.getId(), added, removed,
                workflow.getSystems().size());
    }

    private void syncConnections(Workflow workflow, List<ConnectionRequest> requested,
                                 Map<Long, SystemEntity> systemsById) {
        Map<String, ConnectionRequest> wanted = new LinkedHashMap<>();
        for (ConnectionRequest c : requested) {
            if (!systemsById.containsKey(c.fromSystemId()) || !systemsById.containsKey(c.toSystemId())) {
                throw new BadRequestException("A connection references a system that is not part of the workflow");
            }
            if (c.fromSystemId().equals(c.toSystemId())) {
                throw new BadRequestException("A connection cannot start and end at the same system");
            }
            String key = connectionKey(c.fromSystemId(), c.toSystemId(), c.protocol().name(), c.label());
            if (wanted.put(key, c) != null) {
                throw new BadRequestException("Duplicate connection: the same systems, protocol and label (table, topic or path) "
                        + "appear twice");
            }
        }
        Map<String, Connection> existing = new HashMap<>();
        for (Connection c : workflow.getConnections()) {
            existing.put(connectionKey(c.getFromSystem().getId(), c.getToSystem().getId(), c.getProtocol().name(),
                    c.getLabel()), c);
        }
        workflow.getConnections().removeIf(c ->
                !wanted.containsKey(connectionKey(c.getFromSystem().getId(), c.getToSystem().getId(),
                        c.getProtocol().name(), c.getLabel())));
        int removed = existing.size() - workflow.getConnections().size();
        int added = 0;
        for (Map.Entry<String, ConnectionRequest> entry : wanted.entrySet()) {
            Connection connection = existing.get(entry.getKey());
            if (connection == null) {
                added++;
                connection = new Connection();
                connection.setWorkflow(workflow);
                connection.setFromSystem(systemsById.get(entry.getValue().fromSystemId()));
                connection.setToSystem(systemsById.get(entry.getValue().toSystemId()));
                connection.setProtocol(entry.getValue().protocol());
                workflow.getConnections().add(connection);
            }
            ConnectionRequest r = entry.getValue();
            connection.setMode(r.mode() == null ? ConnectionMode.SYNC : r.mode());
            connection.setLabel(TextSanitizer.clean(r.label()));
            connection.setRequest(json.write(r.request()));
            connection.setResponse(json.write(r.response()));
            connection.setCorrelationMapping(json.write(r.correlationMapping()));
            connection.setLogHints(json.write(r.logHints()));
            connection.setEnvironments(r.environmentIds() == null || r.environmentIds().isEmpty() ? null
                    : json.write(r.environmentIds().stream().distinct().toList()));
        }
        log.debug("workflow {} connections synced: {} added, {} removed, {} in total", workflow.getId(), added, removed,
                wanted.size());
    }

    /** Calls between the same two systems are told apart by their label: the table, topic or path. */
    private static String connectionKey(Long from, Long to, String protocol, String label) {
        String detail = TextSanitizer.clean(label);
        return from + ">" + to + ":" + protocol + ":" + (detail == null ? "" : detail.toLowerCase(Locale.ROOT));
    }

    private static String requireName(String raw) {
        return requireText(raw, "Workflow name");
    }

    private static String requireText(String raw, String label) {
        String text = TextSanitizer.clean(raw);
        if (text == null) {
            throw new BadRequestException(label + " must not be blank");
        }
        return text;
    }

    private WorkflowDetailDto detail(Workflow workflow) {
        return mapper.toDetail(workflow, systemName(workflow.getProductId(), workflow.getEntrySystemId()));
    }

    private WorkflowSummaryDto summary(Workflow workflow) {
        return mapper.toSummary(workflow, systemName(workflow.getProductId(), workflow.getEntrySystemId()));
    }

    private String systemName(Long productId, Long systemId) {
        return systems.findByIdAndProductId(systemId, productId).map(SystemEntity::getName).orElse(null);
    }

    private Map<Long, String> systemNames(Long productId) {
        return systems.findByProductId(productId).stream()
                .collect(Collectors.toMap(SystemEntity::getId, SystemEntity::getName));
    }

    private static Specification<Workflow> spec(Long productId, String tag, Boolean favorite, HttpMethod entryMethod,
                                                EntryType entryType, String search) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("productId"), productId));
            if (tag != null && !tag.isBlank()) {
                predicates.add(cb.equal(cb.lower(root.join("tags")), tag.trim().toLowerCase(Locale.ROOT)));
            }
            if (favorite != null) {
                predicates.add(cb.equal(root.get("favorite"), favorite));
            }
            if (entryMethod != null) {
                predicates.add(cb.equal(root.get("entryMethod"), entryMethod));
            }
            if (entryType != null) {
                predicates.add(cb.equal(root.get("entryType"), entryType));
            }
            if (search != null && !search.isBlank()) {
                String escaped = search.trim().toLowerCase(Locale.ROOT)
                        .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
                predicates.add(cb.like(cb.lower(root.get("name")), "%" + escaped + "%", '\\'));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private static EntryType entryType(Workflow workflow) {
        return workflow.getEntryType() == null ? EntryType.HTTP : workflow.getEntryType();
    }
}
