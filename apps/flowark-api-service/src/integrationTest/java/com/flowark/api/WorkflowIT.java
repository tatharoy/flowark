package com.flowark.api;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowark.model.enums.EntryType;
import com.flowark.model.enums.HttpMethod;
import com.flowark.model.enums.Protocol;
import com.flowark.model.topology.NodeLayout;
import com.flowark.model.topology.TopologyLayout;
import com.flowark.model.topology.Viewport;
import com.flowark.model.workflow.ConnectionRequest;
import com.flowark.model.workflow.EntryPoint;
import com.flowark.model.workflow.FavoriteRequest;
import com.flowark.model.workflow.RequestSpec;
import com.flowark.model.workflow.ResponseSpec;
import com.flowark.model.workflow.TagsRequest;
import com.flowark.model.workflow.WorkflowImportRequest;
import com.flowark.model.workflow.WorkflowRequest;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WorkflowIT extends AbstractApiIT {

    private long productId;
    private long api;
    private long queue;
    private long db;
    private String base;

    @BeforeEach
    void setUp() throws Exception {
        productId = product("Flowark");
        long env = environment(productId, "production");
        api = systemInEnv(productId, "Payment API", "application", null, env);
        queue = systemInEnv(productId, "Kafka", "messaging", null, env);
        db = systemInEnv(productId, "Payments DB", "database", null, env);
        base = "/api/v1/products/" + productId + "/workflows";
    }

    @Test
    void shouldCreateWorkflowWithEntryPointEnrichedConnectionsTagsAndFavorite() throws Exception {
        ConnectionRequest enriched = new ConnectionRequest(api, queue, Protocol.KAFKA, null, "payments.created",
                new RequestSpec("orderId", List.of("amount", "currency")),
                new ResponseSpec(List.of(200), List.of(500), List.of("status")),
                new com.flowark.model.workflow.CorrelationMapping("orderId", "paymentRef"), null);
        WorkflowRequest request = new WorkflowRequest("Create Payment", "POST /payments",
                new EntryPoint(api, HttpMethod.POST, "/payments"), true, Set.of("critical", "payments"),
                List.of(api, queue), List.of(enriched), null, null, null, null);
        postJson(base, request).andExpect(status().isCreated())
                .andExpect(jsonPath("$.name", is("Create Payment")))
                .andExpect(jsonPath("$.entryPoint.method", is("POST")))
                .andExpect(jsonPath("$.entrySystemName", is("Payment API")))
                .andExpect(jsonPath("$.favorite", is(true)))
                .andExpect(jsonPath("$.tags", hasSize(2)))
                .andExpect(jsonPath("$.systems", hasSize(2)))
                .andExpect(jsonPath("$.connections[0].mode", is("sync")))
                .andExpect(jsonPath("$.connections[0].request.fields[0]", is("amount")))
                .andExpect(jsonPath("$.connections[0].response.errorCodes[0]", is(500)))
                .andExpect(jsonPath("$.connections[0].correlationMapping.downstreamField", is("paymentRef")))
                .andExpect(jsonPath("$.warnings", hasSize(0)));
    }

    @Test
    void shouldStartAWorkflowFromAScheduleOrAMessageWithoutAMethod() throws Exception {
        WorkflowRequest nightly = new WorkflowRequest("Nightly Settlement", null,
                new EntryPoint(api, null, "0 2 * * *", EntryType.SCHEDULE), false, Set.of("batch"),
                List.of(api, db), List.of(new ConnectionRequest(api, db, Protocol.DATABASE_READ, null,
                "SELECT payments", null, null, null, null)), null, null, null, null);
        long id = json(postJson(base, nightly).andExpect(status().isCreated())
                .andExpect(jsonPath("$.entryPoint.type", is("schedule")))
                .andExpect(jsonPath("$.entryPoint.endpoint", is("0 2 * * *")))
                .andExpect(jsonPath("$.entryPoint.method").doesNotExist())).get("id").asLong();
        mvc.perform(get(base + "/" + id + "/topology"))
                .andExpect(jsonPath("$.nodes[0].entryType", is("schedule")))
                .andExpect(jsonPath("$.nodes[0].entryMethod").doesNotExist());
        WorkflowRequest consumer = new WorkflowRequest("Consume Payments", null,
                new EntryPoint(api, null, "payments.created", EntryType.MESSAGE), false, null, List.of(api, queue),
                List.of(new ConnectionRequest(api, queue, Protocol.OBJECT_STORAGE_WRITE, null, "receipts/", null,
                        null, null, null)), null, null, null, null);
        postJson(base, consumer).andExpect(status().isCreated())
                .andExpect(jsonPath("$.connections[0].protocol", is("object_storage_write")));
        putJson(base + "/" + id, new WorkflowRequest("Nightly Settlement", null,
                new EntryPoint(api, null, "0 3 * * *", EntryType.SCHEDULE), false, null, List.of(api), List.of(),
                null, null, null, null)).andExpect(status().isOk())
                .andExpect(jsonPath("$.entryPoint.endpoint", is("0 3 * * *")));
        mvc.perform(get(base).param("entryType", "schedule")).andExpect(jsonPath("$.totalElements", is(1)))
                .andExpect(jsonPath("$.content[0].name", is("Nightly Settlement")));
        mvc.perform(get(base).param("entryType", "carrier")).andExpect(status().isBadRequest());
    }

    @Test
    void shouldRequireAMethodOnlyForHttpEntryPoints() throws Exception {
        postJson(base, new WorkflowRequest("No method", null, new EntryPoint(api, null, "/x", EntryType.HTTP), false,
                null, List.of(api), null, null, null, null, null)).andExpect(status().isBadRequest());
        postJson(base, new WorkflowRequest("Method on a topic", null,
                new EntryPoint(api, HttpMethod.POST, "orders.v1", EntryType.MESSAGE), false, null, List.of(api), null,
                null, null, null, null)).andExpect(status().isBadRequest());
        postJson(base, java.util.Map.of("name", "Old style", "entryPoint",
                java.util.Map.of("systemId", api, "method", "GET", "endpoint", "/old"), "systemIds", List.of(api)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.entryPoint.type", is("http")));
    }

    @Test
    void shouldRejectWorkflowWithoutSystemsOrEntryPoint() throws Exception {
        postJson(base, new WorkflowRequest("W", null, null, false, null, List.of(), null, null, null, null, null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.details", hasSize(2)));
    }

    @Test
    void shouldRejectInconsistentWorkflows() throws Exception {
        postJson(base, workflow("W", api, List.of(queue), List.of())).andExpect(status().isBadRequest());
        postJson(base, workflow("W", api, List.of(api, queue), List.of(connection(api, db, true))))
                .andExpect(status().isBadRequest());
        postJson(base, workflow("W", api, List.of(api), List.of(connection(api, api, true))))
                .andExpect(status().isBadRequest());
        postJson(base, workflow("W", api, List.of(api, queue),
                List.of(connection(api, queue, true), connection(api, queue, false))))
                .andExpect(status().isBadRequest());
        postJson(base, workflow("W", api, List.of(api, 9999L), List.of())).andExpect(status().isBadRequest());
    }

    @Test
    void shouldWarnAboutMissingCorrelationMappingWithoutBlockingSave() throws Exception {
        postJson(base, workflow("W", api, List.of(api, queue), List.of(connection(api, queue, false))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.warnings", hasSize(1)))
                .andExpect(jsonPath("$.warnings[0].code", is("MISSING_CORRELATION_MAPPING")));
    }

    private ConnectionRequest dbWrite(long from, long to, String table) {
        return new ConnectionRequest(from, to, Protocol.DATABASE_WRITE, null, table, null, null, null, null);
    }

    @Test
    void shouldAllowSeveralCallsToTheSameSystemWhenTheirLabelsDiffer() throws Exception {
        WorkflowRequest request = workflow("Settle", api, List.of(api, db),
                List.of(dbWrite(api, db, "INSERT ledger"), dbWrite(api, db, "INSERT audit"),
                        dbWrite(api, db, "UPDATE payments")));
        postJson(base, request).andExpect(status().isCreated()).andExpect(jsonPath("$.connections", hasSize(3)));
    }

    @Test
    void shouldRejectTheSameCallTwiceEvenWithDifferentCase() throws Exception {
        WorkflowRequest request = workflow("Twice", api, List.of(api, db),
                List.of(dbWrite(api, db, "INSERT ledger"), dbWrite(api, db, "insert LEDGER")));
        postJson(base, request).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("Duplicate connection")));
    }

    @Test
    void shouldRejectDuplicateWorkflowName() throws Exception {
        workflowId(productId, workflow("W", api, List.of(api), List.of()));
        postJson(base, workflow("w", api, List.of(api), List.of())).andExpect(status().isConflict());
    }

    @Test
    void shouldUpdateWorkflowRepeatedlyWithoutLosingConnections() throws Exception {
        WorkflowRequest request = workflow("W", api, List.of(api, queue, db),
                List.of(connection(api, queue, true), connection(queue, db, true)));
        long id = workflowId(productId, request);
        for (int i = 0; i < 2; i++) {
            putJson(base + "/" + id, request).andExpect(status().isOk())
                    .andExpect(jsonPath("$.connections", hasSize(2))).andExpect(jsonPath("$.systems", hasSize(3)));
        }
        putJson(base + "/" + id, workflow("Renamed", api, List.of(db, api, queue),
                List.of(connection(queue, db, false)))).andExpect(status().isOk())
                .andExpect(jsonPath("$.name", is("Renamed")))
                .andExpect(jsonPath("$.connections", hasSize(1)))
                .andExpect(jsonPath("$.systems[0].name", is("Payments DB")));
    }

    @Test
    void shouldDropConnectionsOfRemovedSystemsWhenConnectionsAreOmitted() throws Exception {
        long id = workflowId(productId, workflow("W", api, List.of(api, queue, db),
                List.of(connection(api, queue, true), connection(queue, db, true))));
        putJson(base + "/" + id, new WorkflowRequest("W", null, new EntryPoint(api, HttpMethod.POST, "/payments"),
                false, Set.of(), List.of(api, queue), null, null, null, null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.systems", hasSize(2)))
                .andExpect(jsonPath("$.connections", hasSize(1)))
                .andExpect(jsonPath("$.connections[0].toSystemName", is("Kafka")));
    }

    @Test
    void shouldFilterListByTagFavoriteMethodAndSearch() throws Exception {
        long first = workflowId(productId, workflow("Create Payment", api, List.of(api), List.of()));
        workflowId(productId, new WorkflowRequest("Payment History", null,
                new EntryPoint(api, HttpMethod.GET, "/payments/{id}"), false, Set.of(), List.of(api), null, null, null,
                null, null));
        send(patch(base + "/" + first + "/favorite"), new FavoriteRequest(true)).andExpect(status().isOk())
                .andExpect(jsonPath("$.favorite", is(true)));
        send(patch(base + "/" + first + "/tags"), new TagsRequest(Set.of("Critical", "<b>pay</b>")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.tags", hasSize(2)));

        mvc.perform(get(base)).andExpect(jsonPath("$.totalElements", is(2)));
        mvc.perform(get(base).param("favorite", "true")).andExpect(jsonPath("$.totalElements", is(1)));
        mvc.perform(get(base).param("tag", "critical")).andExpect(jsonPath("$.totalElements", is(1)))
                .andExpect(jsonPath("$.content[0].name", is("Create Payment")));
        mvc.perform(get(base).param("entryMethod", "get")).andExpect(jsonPath("$.totalElements", is(1)))
                .andExpect(jsonPath("$.content[0].name", is("Payment History")));
        mvc.perform(get(base).param("search", "HIST")).andExpect(jsonPath("$.totalElements", is(1)));
        mvc.perform(get(base).param("entryMethod", "TRACE")).andExpect(status().isBadRequest());
    }

    @Test
    void shouldDeleteWorkflowLeavingSystemsInInventory() throws Exception {
        long id = workflowId(productId, workflow("W", api, List.of(api, queue), List.of(connection(api, queue, true))));
        mvc.perform(delete(base + "/" + id)).andExpect(status().isNoContent());
        mvc.perform(get(base + "/" + id)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/products/" + productId + "/systems")).andExpect(jsonPath("$.totalElements", is(3)));
        mvc.perform(delete("/api/v1/products/" + productId + "/systems/" + api)).andExpect(status().isNoContent());
    }

    @Test
    void shouldBuildTopologyWithEntryPointCorrelationFlagsAndAutoLayout() throws Exception {
        long id = workflowId(productId, workflow("W", api, List.of(api, queue, db),
                List.of(connection(api, queue, true), connection(queue, db, false))));
        mvc.perform(get(base + "/" + id + "/topology")).andExpect(status().isOk())
                .andExpect(jsonPath("$.nodes", hasSize(3)))
                .andExpect(jsonPath("$.nodes[0].entryPoint", is(true)))
                .andExpect(jsonPath("$.nodes[0].entryMethod", is("POST")))
                .andExpect(jsonPath("$.nodes[0].x", is(0.0)))
                .andExpect(jsonPath("$.nodes[1].x", is(300.0)))
                .andExpect(jsonPath("$.nodes[2].x", is(600.0)))
                .andExpect(jsonPath("$.nodes[1].entryPoint", is(false)))
                .andExpect(jsonPath("$.edges", hasSize(2)))
                .andExpect(jsonPath("$.edges[0].hasCorrelationMapping", is(true)))
                .andExpect(jsonPath("$.edges[1].hasCorrelationMapping", is(false)))
                .andExpect(jsonPath("$.viewport.zoom", is(1.0)));
    }

    @Test
    void shouldKeepSavedNodePositionsAndRejectLayoutForUnknownSystems() throws Exception {
        TopologyLayout layout = new TopologyLayout(List.of(new NodeLayout(api, 42, 24)), new Viewport(5, 6, 1.5));
        WorkflowRequest request = new WorkflowRequest("W", null, new EntryPoint(api, HttpMethod.POST, "/p"), false,
                Set.of(), List.of(api, queue), null, layout, null, null, null);
        long id = workflowId(productId, request);
        mvc.perform(get(base + "/" + id + "/topology"))
                .andExpect(jsonPath("$.nodes[0].x", is(42.0)))
                .andExpect(jsonPath("$.nodes[0].y", is(24.0)))
                .andExpect(jsonPath("$.viewport.zoom", is(1.5)));
        TopologyLayout bad = new TopologyLayout(List.of(new NodeLayout(db, 1, 1)), null);
        putJson(base + "/" + id, new WorkflowRequest("W", null, new EntryPoint(api, HttpMethod.POST, "/p"), false,
                Set.of(), List.of(api, queue), null, bad, null, null, null)).andExpect(status().isBadRequest());
    }

    @Test
    void shouldServeAnAiPromptThatAsksForAJsonArray() throws Exception {
        mvc.perform(get(base + "/ai-prompt-template")).andExpect(status().isOk())
                .andExpect(jsonPath("$.prompt", containsString("JSON ARRAY")))
                .andExpect(jsonPath("$.prompt", containsString("correlationMapping")))
                .andExpect(jsonPath("$.prompt", containsString("successCodes")))
                .andExpect(jsonPath("$.prompt", containsString("identifierField")));
    }

    private static final String IMPORT_JSON = """
            [
              {"name": "Create Payment", "tags": ["payments"],
               "entryPoint": {"system": "Payment API", "method": "POST", "endpoint": "/payments"},
               "systems": ["Payment API", "Kafka"],
               "connections": [{"from": "Payment API", "to": "Kafka", "protocol": "kafka", "mode": "async",
                 "correlationMapping": {"upstreamField": "orderId", "downstreamField": "key"}}]},
              {"name": "Refund", "entryPoint": {"system": "Payment API", "method": "POST", "endpoint": "/refunds"},
               "systems": ["Payment API", "Ghost Service"], "connections": []},
              {"name": "Lookup", "entryPoint": {"system": "payment api", "method": "GET", "endpoint": "/p/{id}"},
               "systems": ["Payments DB"], "connections": [], "unknownField": 1}
            ]""";

    @Test
    void shouldPreviewImportFlaggingMissingSystemsWithoutCreatingAnything() throws Exception {
        postJson(base + "/import/validate", new WorkflowImportRequest(IMPORT_JSON, null, null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total", is(3)))
                .andExpect(jsonPath("$.workflows[0].method", is("POST")))
                .andExpect(jsonPath("$.workflows[0].systemCount", is(2)))
                .andExpect(jsonPath("$.workflows[0].connectionCount", is(1)))
                .andExpect(jsonPath("$.workflows[0].missingSystems", hasSize(0)))
                .andExpect(jsonPath("$.workflows[1].missingSystems[0]", is("Ghost Service")));
        mvc.perform(get("/api/v1/products/" + productId + "/systems")).andExpect(jsonPath("$.totalElements", is(3)));
        mvc.perform(get(base)).andExpect(jsonPath("$.totalElements", is(0)));
    }

    @Test
    void shouldImportOnlySelectedWorkflowsAndRejectThoseWithMissingSystems() throws Exception {
        postJson(base + "/import", new WorkflowImportRequest(IMPORT_JSON, List.of(0, 1), null, null))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.created", hasSize(1)))
                .andExpect(jsonPath("$.created[0].name", is("Create Payment")))
                .andExpect(jsonPath("$.rejected", hasSize(1)))
                .andExpect(jsonPath("$.rejected[0].name", is("Refund")));
        mvc.perform(get(base)).andExpect(jsonPath("$.totalElements", is(1)));
        mvc.perform(get(base + "/" + json(mvc.perform(get(base))).get("content").get(0).get("id").asLong()))
                .andExpect(jsonPath("$.connections[0].mode", is("async")))
                .andExpect(jsonPath("$.connections[0].correlationMapping.upstreamField", is("orderId")));
    }

    @Test
    void shouldImportAllWhenNothingIsSelectedAndMatchSystemNamesCaseInsensitively() throws Exception {
        postJson(base + "/import", new WorkflowImportRequest(IMPORT_JSON, null, null, null))
                .andExpect(jsonPath("$.created", hasSize(2)))
                .andExpect(jsonPath("$.rejected", hasSize(1)));
    }

    @Test
    void shouldRejectInvalidNonArrayAndOutOfRangeImports() throws Exception {
        postJson(base + "/import/validate", new WorkflowImportRequest("{not json", null, null, null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("not valid JSON")));
        postJson(base + "/import/validate", new WorkflowImportRequest("{\"name\":\"x\"}", null, null, null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message", containsString("array")));
        postJson(base + "/import", new WorkflowImportRequest(IMPORT_JSON, List.of(7), null, null))
                .andExpect(status().isBadRequest());
        postJson(base + "/import/validate", new WorkflowImportRequest("[\"text\"]", null, null, null))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldCreateMissingSystemsOnAnUnspecifiedPlatformWhenAsked() throws Exception {
        postJson(base + "/import", new WorkflowImportRequest(IMPORT_JSON, List.of(1), true, null))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.created", hasSize(1)))
                .andExpect(jsonPath("$.rejected", hasSize(0)))
                .andExpect(jsonPath("$.createdSystems[0]", is("Ghost Service")));
        mvc.perform(get("/api/v1/products/" + productId + "/systems?q=Ghost"))
                .andExpect(jsonPath("$.content[0].platformName", is("Unspecified")))
                .andExpect(jsonPath("$.content[0].type", is("application")))
                .andExpect(jsonPath("$.content[0].metadata.needsReview", is(true)))
                .andExpect(jsonPath("$.content[0].workflows[0].name", is("Refund")));
    }

    @Test
    void shouldListTheWorkflowsEachSystemTakesPartIn() throws Exception {
        workflowId(productId, workflow("Alpha", api, List.of(api, db), List.of()));
        workflowId(productId, workflow("Beta", api, List.of(api), List.of()));
        mvc.perform(get("/api/v1/products/" + productId + "/systems?q=Payment API"))
                .andExpect(jsonPath("$.content[0].workflows", hasSize(2)))
                .andExpect(jsonPath("$.content[0].workflows[0].name", is("Alpha")))
                .andExpect(jsonPath("$.content[0].workflows[1].name", is("Beta")));
        mvc.perform(get("/api/v1/products/" + productId + "/systems?q=Kafka"))
                .andExpect(jsonPath("$.content[0].workflows", hasSize(0)));
    }

    @Test
    void shouldRejectImportedWorkflowsWithDuplicateNames() throws Exception {
        String twice = "[{\"name\":\"Same\",\"entryPoint\":{\"system\":\"Payment API\",\"method\":\"GET\","
                + "\"endpoint\":\"/a\"},\"systems\":[\"Payment API\"]},{\"name\":\"same\",\"entryPoint\":"
                + "{\"system\":\"Payment API\",\"method\":\"GET\",\"endpoint\":\"/b\"},\"systems\":[\"Payment API\"]}]";
        postJson(base + "/import", new WorkflowImportRequest(twice, null, null, null))
                .andExpect(jsonPath("$.created", hasSize(1))).andExpect(jsonPath("$.rejected", hasSize(1)))
                .andExpect(jsonPath("$.rejected[0].errors[0]", containsString("same")));
    }

    @Test
    void shouldReturnNotFoundForUnknownWorkflowAndKeepDescriptionNullable() throws Exception {
        mvc.perform(get(base + "/12345")).andExpect(status().isNotFound());
        long id = workflowId(productId, workflow("W", api, List.of(api), List.of()));
        mvc.perform(get(base + "/" + id)).andExpect(jsonPath("$.description").doesNotExist());
    }
}
