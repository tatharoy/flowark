package com.flowark.api.web.controller;

import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.AgentToolsService;
import com.flowark.api.support.RunTokenService;
import com.flowark.api.support.RunTokenService.Claims;
import com.flowark.api.web.exception.UnauthorizedException;
import com.flowark.model.agent.FlowarkTools.GetConnectorsRequest;
import com.flowark.model.agent.FlowarkTools.GetConnectorsResponse;
import com.flowark.model.agent.FlowarkTools.GetQueriesRequest;
import com.flowark.model.agent.FlowarkTools.GetQueriesResponse;
import com.flowark.model.agent.FlowarkTools.GetSystemContextRequest;
import com.flowark.model.agent.FlowarkTools.GetSystemContextResponse;
import com.flowark.model.agent.FlowarkTools.GetWorkflowRequest;
import com.flowark.model.agent.FlowarkTools.GetWorkflowResponse;
import com.flowark.model.agent.FlowarkTools.ListScopeRequest;
import com.flowark.model.agent.FlowarkTools.ListScopeResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal callbacks of the agent service: the Flowark tools. Every call carries the run token the API signed when the
 * run started, so the agents read Flowark data only for the product and environment of that run.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/internal/agent-tools")
@Tag(name = "Agent tools")
public class AgentToolsController {

    private static final String BEARER = "Bearer ";
    private static final String TOKEN = "The run token the API signed when the run started: `Bearer <token>`.";
    private static final String EXAMPLE = "Bearer eyJhbGciOiJIUzI1NiJ9.e30.signature";

    private final AgentToolsService tools;
    private final RunTokenService tokens;

    public AgentToolsController(AgentToolsService tools, RunTokenService tokens) {
        this.tools = tools;
        this.tokens = tokens;
    }

    @PostMapping("/list_scope")
    @Operation(operationId = "agentListScope", summary = "Agent tool: list the scope",
            description = "Internal, for the agent service only. Returns the environments, platforms, systems and "
                    + "workflows of the run's product, so the orchestrator can resolve vague questions such as "
                    + "\"are my platforms OK?\". Send the run token as `Authorization: Bearer <token>`; the body "
                    + "carries the run id. `query` narrows by name.")
    @Errors({400, 401})
    public ListScopeResponse listScope(
            @Parameter(description = TOKEN, example = EXAMPLE) @RequestHeader(value = "Authorization",
                    required = false) String auth,
                                       @RequestBody ListScopeRequest request) {
        Claims claims = claims(auth, request.runId());
        log.info("agent tool list_scope for run {}", claims.runId());
        return tools.listScope(claims.productId(), request);
    }

    @PostMapping("/get_workflow")
    @Operation(operationId = "agentGetWorkflow", summary = "Agent tool: get a workflow",
            description = "Internal, for the agent service only. Returns the workflow's entry point, systems and "
                    + "connections, with the success and failure indicators of each connection. Send the run token "
                    + "as `Authorization: Bearer <token>`.")
    @Errors({400, 401, 404})
    public GetWorkflowResponse getWorkflow(
            @Parameter(description = TOKEN, example = EXAMPLE) @RequestHeader(value = "Authorization",
                    required = false) String auth,
                                           @RequestBody GetWorkflowRequest request) {
        Claims claims = claims(auth, request.runId());
        log.info("agent tool get_workflow {} for run {}", request.workflowId(), claims.runId());
        return tools.getWorkflow(claims.productId(), claims.runId(), request.workflowId());
    }

    @PostMapping("/get_queries")
    @Operation(operationId = "agentGetQueries", summary = "Agent tool: get the queries",
            description = "Internal, for the agent service only. Builds the exact query text and deep link per system "
                    + "and tool for an identifier, workflow and/or system, with the same engine as Investigate "
                    + "(modes A, B and C). Agents run these queries as they are and never write their own. Send the "
                    + "run token as `Authorization: Bearer <token>`; the environment is the run's.")
    @Errors({400, 401, 404})
    public GetQueriesResponse getQueries(
            @Parameter(description = TOKEN, example = EXAMPLE) @RequestHeader(value = "Authorization",
                    required = false) String auth,
                                         @RequestBody GetQueriesRequest request) {
        Claims claims = claims(auth, request.runId());
        log.info("agent tool get_queries for run {}", claims.runId());
        return tools.getQueries(claims.productId(), claims.environmentId(), request);
    }

    @PostMapping("/get_system_context")
    @Operation(operationId = "agentGetSystemContext", summary = "Agent tool: get a system's context",
            description = "Internal, for the agent service only. Returns the resolved fields, covering tools, region "
                    + "and dashboards of one system in the run's environment. Send the run token as "
                    + "`Authorization: Bearer <token>`.")
    @Errors({400, 401, 404})
    public GetSystemContextResponse getSystemContext(
            @Parameter(description = TOKEN, example = EXAMPLE) @RequestHeader(value = "Authorization",
                                                                  required = false) String auth,
            @RequestBody GetSystemContextRequest request) {
        Claims claims = claims(auth, request.runId());
        log.info("agent tool get_system_context {} for run {}", request.systemId(), claims.runId());
        return tools.getSystemContext(claims.productId(), claims.environmentId(), request);
    }

    @PostMapping("/get_connectors")
    @Operation(operationId = "agentGetConnectors", summary = "Agent tool: get the connectors",
            description = "Internal, for the agent service only. Returns, per tool, whether it is read through MCP or "
                    + "the official CLI, which read operations it supports and its limits. Never a secret: only the "
                    + "reference into the secret store. Send the run token as `Authorization: Bearer <token>`.")
    @Errors({400, 401})
    public GetConnectorsResponse getConnectors(
            @Parameter(description = TOKEN, example = EXAMPLE) @RequestHeader(value = "Authorization",
                    required = false) String auth,
                                               @RequestBody GetConnectorsRequest request) {
        Claims claims = claims(auth, request.runId());
        log.info("agent tool get_connectors for run {}", claims.runId());
        return tools.getConnectors(claims.productId(), claims.runId());
    }

    private Claims claims(String authorization, String runId) {
        if (authorization == null || !authorization.startsWith(BEARER)) {
            throw new UnauthorizedException("A bearer run token is required");
        }
        Claims claims = tokens.verify(authorization.substring(BEARER.length()).trim());
        if (claims == null) {
            throw new UnauthorizedException("The run token is invalid or has expired");
        }
        if (runId == null || !runId.equals(claims.runId())) {
            throw new UnauthorizedException("The run token belongs to another run");
        }
        return claims;
    }
}
