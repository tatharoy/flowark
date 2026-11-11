package com.flowark.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.AttributeField;
import com.flowark.model.enums.DeploymentModel;
import com.flowark.model.enums.HttpMethod;
import com.flowark.model.enums.Protocol;
import com.flowark.model.enums.ToolCategory;
import com.flowark.model.environment.EnvironmentRequest;
import com.flowark.model.organization.OrganizationRequest;
import com.flowark.model.platform.PlatformRequest;
import com.flowark.model.product.ProductRequest;
import com.flowark.model.system.SystemRequest;
import com.flowark.model.tool.ToolEnvironmentDto;
import com.flowark.model.tool.ToolRequest;
import com.flowark.model.workflow.ConnectionRequest;
import com.flowark.model.workflow.CorrelationMapping;
import com.flowark.model.workflow.EntryPoint;
import com.flowark.model.workflow.WorkflowRequest;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** Boots the full application on in-memory H2 without demo data; each test rolls back its own data. */
@SpringBootTest(properties = "flowark.seed.enabled=false")
@AutoConfigureMockMvc
@Transactional
public abstract class AbstractApiIT {

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected ObjectMapper mapper;

    protected ResultActions send(MockHttpServletRequestBuilder builder, Object body) throws Exception {
        return mvc.perform(builder.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    protected ResultActions postJson(String url, Object body) throws Exception {
        return send(post(url), body);
    }

    protected ResultActions putJson(String url, Object body) throws Exception {
        return send(put(url), body);
    }

    protected long createdId(String url, Object body) throws Exception {
        String content = postJson(url, body).andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString();
        return mapper.readTree(content).get("id").asLong();
    }

    protected JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private static final java.util.concurrent.atomic.AtomicLong ORG_COUNTER = new java.util.concurrent.atomic.AtomicLong();

    /**
     * Creates the product in its own, freshly created organization, so products created by different calls never
     * share an environment or tool namespace (as in the old per-product model). Tests of sharing across products in
     * one organization pass an explicit {@code organizationId} instead of using this helper.
     */
    protected long product(String name) throws Exception {
        long organizationId = organization("Org for " + name + " " + ORG_COUNTER.incrementAndGet());
        return createdId("/api/v1/products", new ProductRequest(name, null, null, null, null, null, null, null,
                organizationId));
    }

    protected long organization(String name) throws Exception {
        return createdId("/api/v1/organizations", new OrganizationRequest(name, null, null));
    }

    protected ProductRequest productRequest(String name) {
        return new ProductRequest(name, null, null, null, null, null, null, null);
    }

    protected long environment(long productId, String name) throws Exception {
        return environment(productId, name, false);
    }

    protected long environment(long productId, String name, boolean multiRegion) throws Exception {
        return createdId("/api/v1/products/" + productId + "/environments",
                new EnvironmentRequest(name, null, multiRegion, null, null));
    }

    protected long tool(long productId, String name, String vendor, long environmentId, String baseUrl)
            throws Exception {
        return tool(productId, name, ToolCategory.LOGGING, vendor, environmentId, baseUrl);
    }

    protected long tool(long productId, String name, ToolCategory category, String vendor, long environmentId,
                        String baseUrl, com.flowark.model.enums.LinkKind... links) throws Exception {
        ToolRequest request = new ToolRequest(name, category, vendor, null, null, null, null, null,
                List.of(new ToolEnvironmentDto(environmentId, baseUrl)), null, links.length == 0 ? null : List.of(links));
        return createdId("/api/v1/products/" + productId + "/tools", request);
    }

    /** A platform that exists in the given environments (all environments when none are given). */
    protected long platform(long productId, String name, Long... environmentIds) throws Exception {
        PlatformRequest request = new PlatformRequest(name, null, DeploymentModel.OTHER, null, null, null,
                Set.of(environmentIds), null, null, null);
        return createdId("/api/v1/products/" + productId + "/platforms", request);
    }

    private final java.util.Map<String, Long> platformsByEnvironment = new java.util.HashMap<>();

    /** A system on a platform that exists only in the given environment; the platform is created on first use. */
    protected long systemInEnv(long productId, String name, String type, Long toolId, long environmentId)
            throws Exception {
        String key = productId + ":" + environmentId;
        Long platformId = platformsByEnvironment.get(key);
        if (platformId == null) {
            platformId = platform(productId, "Platform for " + environmentId, environmentId);
            platformsByEnvironment.put(key, platformId);
        }
        return system(productId, name, type, toolId, platformId);
    }

    protected AttributeEntry toolEntry(long toolId) {
        return new AttributeEntry(null, toolId, null, List.of());
    }

    protected AttributeField field(String name, String value) {
        return new AttributeField(null, null, null, name, value);
    }

    protected SystemRequest systemRequest(String name, long platformId, String type, Long toolId) {
        List<AttributeEntry> attributes = toolId == null ? null : List.of(toolEntry(toolId));
        return new SystemRequest(name, null, platformId, type, attributes, null, null);
    }

    protected long system(long productId, String name, String type, Long toolId, long platformId) throws Exception {
        return createdId("/api/v1/products/" + productId + "/systems", systemRequest(name, platformId, type, toolId));
    }

    protected WorkflowRequest workflow(String name, long entrySystemId, List<Long> systemIds,
                                       List<ConnectionRequest> connections) {
        return new WorkflowRequest(name, null, new EntryPoint(entrySystemId, HttpMethod.POST, "/payments"), false,
                Set.of(), systemIds, connections, null, null, null, null);
    }

    protected ConnectionRequest connection(long from, long to, boolean withCorrelation) {
        return new ConnectionRequest(from, to, Protocol.HTTP, null, "call", null, null,
                withCorrelation ? new CorrelationMapping("orderId", "paymentRef") : null, null);
    }

    protected long workflowId(long productId, WorkflowRequest request) throws Exception {
        return createdId("/api/v1/products/" + productId + "/workflows", request);
    }
}
