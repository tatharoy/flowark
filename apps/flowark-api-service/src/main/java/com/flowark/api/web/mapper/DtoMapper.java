package com.flowark.api.web.mapper;

import com.fasterxml.jackson.core.type.TypeReference;
import com.flowark.api.domain.model.Connection;
import com.flowark.api.domain.model.Environment;
import com.flowark.api.domain.model.Platform;
import com.flowark.api.domain.model.Product;
import com.flowark.api.domain.model.SystemEntity;
import com.flowark.api.domain.model.Tool;
import com.flowark.api.domain.model.Workflow;
import com.flowark.api.domain.model.WorkflowSystem;
import com.flowark.api.support.JsonSupport;
import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.Dashboard;
import com.flowark.model.enums.EntryType;
import com.flowark.model.enums.Boundary;
import com.flowark.model.enums.CloudProvider;
import com.flowark.model.enums.DeploymentModel;
import com.flowark.model.enums.InvestigationMode;
import com.flowark.model.enums.LinkKind;
import com.flowark.model.enums.PlatformType;
import com.flowark.model.environment.EnvironmentDto;
import com.flowark.model.platform.Location;
import com.flowark.model.platform.PlatformDto;
import com.flowark.model.product.ProductDto;
import com.flowark.model.system.SystemDto;
import com.flowark.model.system.WorkflowRef;
import com.flowark.model.tool.ToolDto;
import com.flowark.model.tool.ToolEnvironmentDto;
import com.flowark.model.topology.TopologyLayout;
import com.flowark.model.workflow.ConnectionDto;
import com.flowark.model.workflow.CorrelationMapping;
import com.flowark.model.workflow.EntryPoint;
import com.flowark.model.workflow.LogHints;
import com.flowark.model.workflow.RequestSpec;
import com.flowark.model.workflow.ResponseSpec;
import com.flowark.model.workflow.WorkflowDetailDto;
import com.flowark.model.workflow.WorkflowSummaryDto;
import com.flowark.model.workflow.WorkflowSystemRef;
import com.flowark.model.workflow.WorkflowWarning;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.stereotype.Component;

/** Entity to model-DTO conversion. Entities never leave the service layer. */
@Component
public class DtoMapper {

    private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() { };
    private static final TypeReference<Map<String, Object>> OBJECT_MAP = new TypeReference<>() { };
    private static final TypeReference<List<AttributeEntry>> ATTRIBUTES = new TypeReference<>() { };
    private static final TypeReference<List<Dashboard>> DASHBOARDS = new TypeReference<>() { };
    private static final TypeReference<List<Location>> LOCATIONS = new TypeReference<>() { };
    private static final TypeReference<Set<Long>> ID_SET = new TypeReference<>() { };
    private static final TypeReference<List<Long>> ID_LIST = new TypeReference<>() { };
    private static final TypeReference<List<LinkKind>> LINKS = new TypeReference<>() { };

    private final JsonSupport json;

    public DtoMapper(JsonSupport json) {
        this.json = json;
    }

    public static Instant instant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    public ProductDto toDto(Product p, List<Long> environmentIds, List<Long> toolIds) {
        return new ProductDto(p.getId(), p.getName(), p.getDescription(), p.getDefaultEnvironmentId(),
                p.getDefaultToolId(), mode(p.getInvestigationModeDefault()), p.isSetupCompleted(),
                attributes(p.getAttributes()), dashboards(p.getDashboards()), metadata(p.getMetadata()),
                instant(p.getCreatedAt()), instant(p.getUpdatedAt()), p.getOrganizationId(), environmentIds, toolIds);
    }

    private static InvestigationMode mode(String value) {
        return InvestigationMode.valueOf(value.toUpperCase(Locale.ROOT));
    }

    public EnvironmentDto toDto(Environment e, List<Long> productIds) {
        return new EnvironmentDto(e.getId(), e.getName(), e.getLabel(), e.isMultiRegion(), attributes(e.getAttributes()),
                metadata(e.getMetadata()), e.getOrganizationId(), productIds);
    }

    public ToolDto toDto(Tool t, List<Long> productIds) {
        List<ToolEnvironmentDto> environments = t.getEnvironments().stream()
                .map(te -> new ToolEnvironmentDto(te.getEnvironmentId(), te.getBaseUrl()))
                .sorted(Comparator.comparing(ToolEnvironmentDto::environmentId))
                .toList();
        return new ToolDto(t.getId(), t.getName(), t.getCategory(), t.getVendor(), t.getIcon(),
                t.getSearchUrlTemplate(), json.read(t.getVariables(), STRING_MAP), attributes(t.getAttributes()),
                metadata(t.getMetadata()), environments, t.getBaseUrl(), links(t.getLinks()), t.getOrganizationId(),
                productIds);
    }

    public PlatformDto toDto(Platform p) {
        return toDto(p, p.getOwnerProductId() == null ? List.of() : List.of(p.getOwnerProductId()), List.of());
    }

    public PlatformDto toDto(Platform p, List<Long> productIds, List<AttributeEntry> productAttributes) {
        List<Location> locations = json.read(p.getLocations(), LOCATIONS);
        return new PlatformDto(p.getId(), p.getName(), p.getDescription(),
                DeploymentModel.valueOf(p.getDeploymentModel().toUpperCase(Locale.ROOT).replace('-', '_')),
                p.getProvider() == null ? null : CloudProvider.valueOf(p.getProvider().toUpperCase(Locale.ROOT)),
                locations == null ? List.of() : locations,
                p.getType() == null ? null : PlatformType.valueOf(p.getType().toUpperCase(Locale.ROOT)),
                environmentIds(p), attributes(p.getAttributes()), dashboards(p.getDashboards()),
                metadata(p.getMetadata()), instant(p.getCreatedAt()), p.getOrganizationId(), p.getOwnerProductId(),
                productIds, productAttributes);
    }

    /** Environments a platform exists in, as stored; empty means all of the product's environments. */
    public Set<Long> environmentIds(Platform p) {
        Set<Long> ids = json.read(p.getEnvironments(), ID_SET);
        return ids == null ? Set.of() : ids;
    }

    public SystemDto toDto(SystemEntity s, Platform platform, List<Long> environmentIds,
                           List<WorkflowRef> workflows) {
        return new SystemDto(s.getId(), s.getName(), s.getDescription(), s.getPlatformId(),
                platform == null ? null : platform.getName(), s.getType(), attributes(s.getAttributes()),
                dashboards(s.getDashboards()), metadata(s.getMetadata()), environmentIds, workflows, instant(s.getCreatedAt()),
                ids(s.getEnvironments()), ids(s.getExcludedToolIds()));
    }

    /** A stored JSON list of ids; empty when nothing is stored. */
    public List<Long> ids(String stored) {
        List<Long> ids = json.read(stored, ID_LIST);
        return ids == null ? List.of() : ids;
    }

    public List<LinkKind> links(String stored) {
        List<LinkKind> links = json.read(stored, LINKS);
        return links == null ? List.of() : links;
    }

    public List<AttributeEntry> attributes(String stored) {
        List<AttributeEntry> entries = json.read(stored, ATTRIBUTES);
        return entries == null ? List.of() : entries;
    }

    public List<Dashboard> dashboards(String stored) {
        List<Dashboard> dashboards = json.read(stored, DASHBOARDS);
        return dashboards == null ? List.of() : dashboards;
    }

    public Map<String, Object> metadata(String stored) {
        Map<String, Object> metadata = json.read(stored, OBJECT_MAP);
        return metadata == null ? Map.of() : metadata;
    }

    public String writeMetadata(Map<String, Object> metadata) {
        return metadata == null || metadata.isEmpty() ? null : json.write(metadata);
    }

    public ConnectionDto toDto(Connection c) {
        return new ConnectionDto(c.getId(), c.getFromSystem().getId(), c.getFromSystem().getName(),
                c.getToSystem().getId(), c.getToSystem().getName(), c.getProtocol(), c.getMode(), c.getLabel(),
                json.read(c.getRequest(), RequestSpec.class), json.read(c.getResponse(), ResponseSpec.class),
                json.read(c.getCorrelationMapping(), CorrelationMapping.class),
                json.read(c.getLogHints(), LogHints.class), ids(c.getEnvironments()));
    }

    public WorkflowSummaryDto toSummary(Workflow w, String entrySystemName) {
        return new WorkflowSummaryDto(w.getId(), w.getName(), w.getDescription(), entryPoint(w), entrySystemName,
                w.isFavorite(), new TreeSet<>(w.getTags()), w.getSystems().size(), w.getConnections().size(),
                instant(w.getUpdatedAt()));
    }

    public WorkflowDetailDto toDetail(Workflow w, String entrySystemName) {
        List<WorkflowSystemRef> systems = w.getSystems().stream()
                .sorted(Comparator.comparingInt(WorkflowSystem::getSortOrder))
                .map(ws -> new WorkflowSystemRef(ws.getSystem().getId(), ws.getSystem().getName(),
                        ws.getSystem().getType(), boundary(ws.getSystem()), ws.getSortOrder()))
                .toList();
        List<ConnectionDto> connections = w.getConnections().stream().map(this::toDto).toList();
        return new WorkflowDetailDto(w.getId(), w.getName(), w.getDescription(), entryPoint(w), entrySystemName,
                w.isFavorite(), new TreeSet<>(w.getTags()), systems, connections,
                json.read(w.getTopology(), TopologyLayout.class), warnings(connections), attributes(w.getAttributes()),
                dashboards(w.getDashboards()), metadata(w.getMetadata()),
                instant(w.getCreatedAt()), instant(w.getUpdatedAt()));
    }

    /** A system is external when its metadata says so (boundary: external); internal otherwise. */
    public Boundary boundary(SystemEntity s) {
        Object value = metadata(s.getMetadata()).get("boundary");
        return value != null && "external".equalsIgnoreCase(value.toString()) ? Boundary.EXTERNAL : Boundary.INTERNAL;
    }

    public static List<WorkflowWarning> warnings(List<ConnectionDto> connections) {
        List<WorkflowWarning> warnings = new ArrayList<>();
        for (ConnectionDto c : connections) {
            if (c.correlationMapping() == null) {
                warnings.add(new WorkflowWarning("MISSING_CORRELATION_MAPPING",
                        "Connection " + c.fromSystemName() + " -> " + c.toSystemName()
                                + " has no correlation mapping", c.fromSystemId(), c.toSystemId()));
            }
        }
        return warnings;
    }

    private static EntryPoint entryPoint(Workflow w) {
        return new EntryPoint(w.getEntrySystemId(), w.getEntryMethod(), w.getEntryEndpoint(),
                w.getEntryType() == null ? EntryType.HTTP : w.getEntryType());
    }

    public static LinkedHashSet<String> cleanTags(java.util.Collection<String> tags) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (tags != null) {
            for (String tag : tags) {
                String cleaned = com.flowark.api.support.TextSanitizer.clean(tag);
                if (cleaned != null) {
                    out.add(cleaned);
                }
            }
        }
        return out;
    }
}
