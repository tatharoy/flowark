package com.flowark.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowark.model.dashboardlink.DashboardLinkRequest;
import com.flowark.model.enums.HttpMethod;
import com.flowark.model.enums.Protocol;
import com.flowark.model.enums.SystemType;
import com.flowark.model.enums.ToolCategory;
import com.flowark.model.enums.ToolVendor;
import com.flowark.model.environment.EnvironmentRequest;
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

    protected long product(String name) throws Exception {
        return createdId("/api/v1/products", new ProductRequest(name, null, null, null));
    }

    protected long environment(long productId, String name) throws Exception {
        return createdId("/api/v1/products/" + productId + "/environments", new EnvironmentRequest(name, null, null));
    }

    protected long tool(long productId, String name, ToolVendor vendor, long environmentId, String baseUrl)
            throws Exception {
        ToolRequest request = new ToolRequest(name, ToolCategory.LOGGING, vendor, null, "correlationId", "main",
                null, null, List.of(new ToolEnvironmentDto(environmentId, baseUrl)));
        return createdId("/api/v1/products/" + productId + "/tools", request);
    }

    protected long system(long productId, String name, SystemType type, Long toolId, Long... environmentIds)
            throws Exception {
        SystemRequest request = new SystemRequest(name, null, type, null, null, null, toolId, null, null, null, null,
                null, null, null, Set.of(environmentIds));
        return createdId("/api/v1/products/" + productId + "/systems", request);
    }

    protected WorkflowRequest workflow(String name, long entrySystemId, List<Long> systemIds,
                                       List<ConnectionRequest> connections) {
        return new WorkflowRequest(name, null, new EntryPoint(entrySystemId, HttpMethod.POST, "/payments"), false,
                Set.of(), systemIds, connections, null);
    }

    protected ConnectionRequest connection(long from, long to, boolean withCorrelation) {
        return new ConnectionRequest(from, to, Protocol.HTTP, null, "call", null, null,
                withCorrelation ? new CorrelationMapping("orderId", "paymentRef") : null, null);
    }

    protected long workflowId(long productId, WorkflowRequest request) throws Exception {
        return createdId("/api/v1/products/" + productId + "/workflows", request);
    }

    protected long dashboardLink(long productId, long systemId, long environmentId, Long workflowId, String name,
                                 String url) throws Exception {
        return createdId("/api/v1/products/" + productId + "/dashboard-links",
                new DashboardLinkRequest(systemId, environmentId, workflowId, null, name, url, null, null));
    }
}
