package com.flowark.api.service;

import com.flowark.api.catalog.ToolCatalog;
import com.flowark.api.config.AgentProperties;
import com.flowark.api.domain.model.AiConnector;
import com.flowark.api.domain.model.Tool;
import com.flowark.api.domain.repository.AiConnectorRepository;
import com.flowark.model.agent.AgentCommon.Connector;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The connectors of a run: how each tool the product uses can be read. They are the connectors saved in Settings → Connectors
 * for those tools (the tool's own vendor field picks the adapter in the agent service). The {@code flowark.agent.connectors}
 * properties stay as a fallback for a tool the product uses that has no saved connector, so an installation can still be
 * set up from its deployment files; a property for a tool the product does not use is never given to its runs (a Splunk
 * product must not get a Dynatrace connector). Never a secret, only its reference.
 */
@Service
@Transactional(readOnly = true)
public class ConnectorResolver {

    private final AgentProperties properties;
    private final ToolCatalog tools;
    private final AiConnectorRepository connectors;
    private final ConnectorService service;

    public ConnectorResolver(AgentProperties properties, ToolCatalog tools, AiConnectorRepository connectors,
                             ConnectorService service) {
        this.properties = properties;
        this.tools = tools;
        this.connectors = connectors;
        this.service = service;
    }

    public List<Connector> forProduct(Long productId) {
        List<Tool> used = tools.list(productId);
        Map<Long, AiConnector> saved = used.isEmpty() ? Map.of() : connectors
                .findByOrganizationId(used.get(0).getOrganizationId()).stream()
                .collect(Collectors.toMap(AiConnector::getToolId, Function.identity()));
        List<Connector> result = new ArrayList<>();
        Set<String> covered = new HashSet<>();
        for (Tool tool : used) {
            AiConnector row = saved.get(tool.getId());
            if (row != null) {
                result.add(service.toAgent(tool, row));
                covered.add(tool.getName());
            }
        }
        Set<String> usedNames = used.stream().map(Tool::getName).collect(Collectors.toSet());
        for (Connector fallback : properties.connectors()) {
            if (usedNames.contains(fallback.tool()) && !covered.contains(fallback.tool())) {
                result.add(withVendor(productId, fallback));
            }
        }
        return result;
    }

    private Connector withVendor(Long productId, Connector c) {
        if (c.vendor() != null && !c.vendor().isBlank()) {
            return c;
        }
        String vendor = tools.findByName(productId, c.tool()).map(Tool::getVendor).orElse(null);
        return new Connector(c.tool(), c.transport(), c.capabilities(), c.maxConcurrent(), c.rateLimitPerMinute(),
                c.cliVersion(), c.mcpUrl(), c.secretRef(), vendor);
    }
}
