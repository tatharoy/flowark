package com.flowark.api.definition;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowark.api.service.EnvironmentService;
import com.flowark.api.service.PlatformService;
import com.flowark.api.service.ProductService;
import com.flowark.api.service.SystemService;
import com.flowark.api.service.ToolService;
import com.flowark.api.service.WorkflowService;
import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.Dashboard;
import com.flowark.model.environment.EnvironmentDto;
import com.flowark.model.platform.PlatformDto;
import com.flowark.model.product.ProductDto;
import com.flowark.model.system.SystemDto;
import com.flowark.model.tool.ToolDto;
import com.flowark.model.workflow.ConnectionDto;
import com.flowark.model.workflow.WorkflowDetailDto;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Builds the product definition document (see the JSON Schema) from the current state. Every reference is written
 * as an id, and nothing is written for empty values, so applying the exported document again changes nothing.
 */
@Component
public class DefinitionExporter {

    public static final String VERSION = "flowark/v1";

    private final ObjectMapper mapper;
    private final ProductService products;
    private final EnvironmentService environments;
    private final ToolService tools;
    private final PlatformService platforms;
    private final SystemService systems;
    private final WorkflowService workflows;

    public DefinitionExporter(ObjectMapper mapper, ProductService products, EnvironmentService environments,
                              ToolService tools, PlatformService platforms, SystemService systems,
                              WorkflowService workflows) {
        this.mapper = mapper;
        this.products = products;
        this.environments = environments;
        this.tools = tools;
        this.platforms = platforms;
        this.systems = systems;
        this.workflows = workflows;
    }

    @Transactional(readOnly = true)
    public ObjectNode export(Long productId) {
        ObjectNode document = product(products.get(productId));
        array(document, "environments", environments.list(productId).stream().map(this::environment).toList());
        array(document, "tools", tools.list(productId).stream().map(this::tool).toList());
        array(document, "platforms", platforms.list(productId).stream().map(this::platform).toList());
        array(document, "systems", systems.listAll(productId).stream().map(this::system).toList());
        array(document, "workflows", workflows.listAll(productId).stream().map(this::workflow).toList());
        return document;
    }

    public ObjectNode product(ProductDto p) {
        ObjectNode node = mapper.createObjectNode();
        node.put("version", VERSION);
        node.put("id", p.id());
        node.put("product", p.name());
        text(node, "description", p.description());
        node.put("investigationModeDefault", p.investigationModeDefault().value());
        node.put("setupCompleted", p.setupCompleted());
        if (p.defaultToolId() != null) {
            node.put("defaultToolId", p.defaultToolId());
        }
        attributes(node, p.attributes());
        dashboards(node, p.dashboards());
        metadata(node, p.metadata());
        return node;
    }

    public ObjectNode environment(EnvironmentDto e) {
        ObjectNode node = mapper.createObjectNode();
        node.put("id", e.id());
        node.put("name", e.name());
        text(node, "label", e.label());
        node.put("multiRegion", e.multiRegion());
        attributes(node, e.attributes());
        metadata(node, e.metadata());
        return node;
    }

    public ObjectNode tool(ToolDto t) {
        ObjectNode node = mapper.createObjectNode();
        node.put("id", t.id());
        node.put("name", t.name());
        node.put("vendor", t.vendor());
        node.put("category", t.category().value());
        text(node, "icon", t.icon());
        text(node, "searchUrlTemplate", t.searchUrlTemplate());
        text(node, "baseUrl", t.baseUrl());
        if (t.links() != null && !t.links().isEmpty()) {
            ArrayNode links = node.putArray("links");
            t.links().forEach(l -> links.add(l.value()));
        }
        if (t.variables() != null && !t.variables().isEmpty()) {
            node.set("variables", mapper.valueToTree(t.variables()));
        }
        ArrayNode urls = node.putArray("urls");
        t.environments().forEach(u -> urls.addObject().put("environmentId", u.environmentId())
                .put("baseUrl", u.baseUrl()));
        if (urls.isEmpty()) {
            node.remove("urls");
        }
        attributes(node, t.attributes());
        metadata(node, t.metadata());
        return node;
    }

    public ObjectNode platform(PlatformDto p) {
        ObjectNode node = mapper.createObjectNode();
        node.put("id", p.id());
        node.put("name", p.name());
        text(node, "description", p.description());
        node.put("deploymentModel", p.deploymentModel().value());
        if (p.provider() != null) {
            node.put("provider", p.provider().value());
        }
        if (!p.locations().isEmpty()) {
            node.set("locations", mapper.valueToTree(p.locations()));
        }
        if (p.type() != null) {
            node.put("type", p.type().value());
        }
        if (!p.environmentIds().isEmpty()) {
            ArrayNode ids = node.putArray("environments");
            new TreeSet<>(p.environmentIds()).forEach(ids::add);
        }
        attributes(node, p.attributes());
        dashboards(node, p.dashboards());
        metadata(node, p.metadata());
        return node;
    }

    public ObjectNode system(SystemDto s) {
        ObjectNode node = mapper.createObjectNode();
        node.put("id", s.id());
        node.put("name", s.name());
        text(node, "description", s.description());
        node.put("platformId", s.platformId());
        node.put("type", s.type());
        ids(node, "environments", s.ownEnvironmentIds());
        ids(node, "excludedTools", s.excludedToolIds());
        attributes(node, s.attributes());
        dashboards(node, s.dashboards());
        metadata(node, s.metadata());
        return node;
    }

    public ObjectNode workflow(WorkflowDetailDto w) {
        ObjectNode node = mapper.createObjectNode();
        node.put("id", w.id());
        node.put("name", w.name());
        text(node, "description", w.description());
        node.put("favorite", w.favorite());
        if (!w.tags().isEmpty()) {
            ArrayNode tags = node.putArray("tags");
            w.tags().forEach(tags::add);
        }
        ObjectNode entry = node.putObject("entryPoint").put("system", w.entryPoint().systemId());
        if (w.entryPoint().type() != null) {
            entry.put("type", w.entryPoint().type().value());
        }
        if (w.entryPoint().method() != null) {
            entry.put("method", w.entryPoint().method().name());
        }
        entry.put("endpoint", w.entryPoint().endpoint());
        ArrayNode ids = node.putArray("systems");
        w.systems().forEach(s -> ids.add(s.systemId()));
        ArrayNode connections = node.putArray("connections");
        w.connections().forEach(c -> connections.add(connection(c)));
        if (connections.isEmpty()) {
            node.remove("connections");
        }
        attributes(node, w.attributes());
        dashboards(node, w.dashboards());
        metadata(node, w.metadata());
        return node;
    }

    private ObjectNode connection(ConnectionDto c) {
        ObjectNode node = mapper.createObjectNode();
        node.put("from", c.fromSystemId());
        node.put("to", c.toSystemId());
        node.put("protocol", c.protocol().value());
        node.put("mode", c.mode().value());
        text(node, "label", c.label());
        if (c.request() != null) {
            node.set("request", mapper.valueToTree(c.request()));
        }
        if (c.response() != null) {
            node.set("response", mapper.valueToTree(c.response()));
        }
        if (c.correlationMapping() != null) {
            node.set("correlationMapping", mapper.valueToTree(c.correlationMapping()));
        }
        if (c.logHints() != null) {
            node.set("logHints", mapper.valueToTree(c.logHints()));
        }
        ids(node, "environments", c.environmentIds());
        return node;
    }

    private void ids(ObjectNode node, String name, List<Long> ids) {
        if (ids != null && !ids.isEmpty()) {
            ArrayNode array = node.putArray(name);
            ids.forEach(array::add);
        }
    }

    private void array(ObjectNode node, String name, List<ObjectNode> items) {
        if (!items.isEmpty()) {
            node.set(name, mapper.createArrayNode().addAll(items));
        }
    }

    private void text(ObjectNode node, String name, String value) {
        if (value != null && !value.isBlank()) {
            node.put(name, value);
        }
    }

    private void attributes(ObjectNode node, List<AttributeEntry> entries) {
        if (entries != null && !entries.isEmpty()) {
            node.set("attributes", mapper.valueToTree(entries));
        }
    }

    private void dashboards(ObjectNode node, List<Dashboard> dashboards) {
        if (dashboards != null && !dashboards.isEmpty()) {
            node.set("dashboards", mapper.valueToTree(dashboards));
        }
    }

    private void metadata(ObjectNode node, Map<String, Object> metadata) {
        if (metadata != null && !metadata.isEmpty()) {
            node.set("metadata", mapper.valueToTree(metadata));
        }
    }
}
