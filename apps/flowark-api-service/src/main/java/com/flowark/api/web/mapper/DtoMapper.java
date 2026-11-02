package com.flowark.api.web.mapper;

import com.fasterxml.jackson.core.type.TypeReference;
import com.flowark.api.domain.model.Connection;
import com.flowark.api.domain.model.DashboardLink;
import com.flowark.api.domain.model.Environment;
import com.flowark.api.domain.model.Product;
import com.flowark.api.domain.model.SystemEntity;
import com.flowark.api.domain.model.Tool;
import com.flowark.api.domain.model.Workflow;
import com.flowark.api.domain.model.WorkflowSystem;
import com.flowark.api.support.JsonSupport;
import com.flowark.model.dashboardlink.DashboardLinkDto;
import com.flowark.model.environment.EnvironmentDto;
import com.flowark.model.product.ProductDto;
import com.flowark.model.system.ExternalInfo;
import com.flowark.model.system.SystemDto;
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
import java.util.Map;
import java.util.TreeSet;
import org.springframework.stereotype.Component;

/** Entity to model-DTO conversion. Entities never leave the service layer. */
@Component
public class DtoMapper {

    private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() { };
    private static final TypeReference<Map<String, Object>> OBJECT_MAP = new TypeReference<>() { };

    private final JsonSupport json;

    public DtoMapper(JsonSupport json) {
        this.json = json;
    }

    public static Instant instant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    public ProductDto toDto(Product p) {
        return new ProductDto(p.getId(), p.getName(), p.getDescription(), p.getDefaultEnvironmentId(),
                p.getPrimaryToolId(), p.getInvestigationModeDefault(), p.isSetupCompleted(),
                instant(p.getCreatedAt()), instant(p.getUpdatedAt()));
    }

    public EnvironmentDto toDto(Environment e) {
        return new EnvironmentDto(e.getId(), e.getName(), e.getLabel(), e.getSortOrder());
    }

    public ToolDto toDto(Tool t) {
        List<ToolEnvironmentDto> environments = t.getEnvironments().stream()
                .map(te -> new ToolEnvironmentDto(te.getEnvironmentId(), te.getBaseUrl()))
                .sorted(Comparator.comparing(ToolEnvironmentDto::environmentId))
                .toList();
        return new ToolDto(t.getId(), t.getName(), t.getCategory(), t.getVendor(), t.getIcon(),
                t.getDefaultIdentifierField(), t.getDefaultLogIndex(), t.getSearchUrlTemplate(),
                json.read(t.getVariables(), STRING_MAP), environments);
    }

    public SystemDto toDto(SystemEntity s, String toolName) {
        List<EnvironmentDto> environments = s.getEnvironments().stream()
                .sorted(Comparator.comparingInt(Environment::getSortOrder).thenComparing(Environment::getName))
                .map(this::toDto)
                .toList();
        return new SystemDto(s.getId(), s.getName(), s.getDescription(), s.getType(), s.getFramework(),
                s.getPlatform(), s.getTeam(), s.getToolId(), toolName, s.getLogIndex(), s.getIdentifierField(),
                s.getRepositoryUrl(), s.getIcon(), json.read(s.getMetadata(), OBJECT_MAP), s.getBoundary(),
                json.read(s.getExternalInfo(), ExternalInfo.class), environments, instant(s.getCreatedAt()));
    }

    public ConnectionDto toDto(Connection c) {
        return new ConnectionDto(c.getId(), c.getFromSystem().getId(), c.getFromSystem().getName(),
                c.getToSystem().getId(), c.getToSystem().getName(), c.getProtocol(), c.getMode(), c.getLabel(),
                json.read(c.getRequest(), RequestSpec.class), json.read(c.getResponse(), ResponseSpec.class),
                json.read(c.getCorrelationMapping(), CorrelationMapping.class),
                json.read(c.getLogHints(), LogHints.class));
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
                        ws.getSystem().getType(), ws.getSystem().getBoundary(), ws.getSortOrder()))
                .toList();
        List<ConnectionDto> connections = w.getConnections().stream().map(this::toDto).toList();
        return new WorkflowDetailDto(w.getId(), w.getName(), w.getDescription(), entryPoint(w), entrySystemName,
                w.isFavorite(), new TreeSet<>(w.getTags()), systems, connections,
                json.read(w.getTopology(), TopologyLayout.class), warnings(connections),
                instant(w.getCreatedAt()), instant(w.getUpdatedAt()));
    }

    public DashboardLinkDto toDto(DashboardLink l, String systemName, String environmentName, String workflowName,
                                  String toolName) {
        return new DashboardLinkDto(l.getId(), l.getSystemId(), systemName, l.getEnvironmentId(), environmentName,
                l.getWorkflowId(), workflowName, l.getToolId(), toolName, l.getName(), l.getUrl(),
                l.getDescription(), l.getSortOrder());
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
        return new EntryPoint(w.getEntrySystemId(), w.getEntryMethod(), w.getEntryEndpoint());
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
