"""Regenerates docs/schema/agents/examples from the dicts below (the golden fixtures of the agent contracts).

Run: python docs/schema/agents/build-examples.py
The fixtures are committed; both the Java and the Python contract tests read examples/manifest.json.
"""
import copy
import json
import os

HERE = os.path.dirname(os.path.abspath(__file__))
EX = os.path.join(HERE, "examples")
os.makedirs(EX, exist_ok=True)

V = "flowark/v1"
R = "run-7f3a"
W = {"from": "2026-11-05T09:00:00Z", "to": "2026-11-05T10:00:00Z"}
TOK = {"input": 1200, "output": 180}
conn_splunk = {"tool": "Splunk", "vendor": "splunk", "transport": "cli", "capabilities": ["search_logs"], "maxConcurrent": 3,
               "cliVersion": "1.2.0", "secretRef": "vault:secret/flowark/splunk-ro"}
conn_dt = {"tool": "Dynatrace", "vendor": "dynatrace", "transport": "mcp",
           "capabilities": ["search_logs", "get_trace", "list_problems", "service_health"],
           "mcpUrl": "https://dt-mcp.internal.example", "secretRef": "vault:secret/flowark/dynatrace-ro"}
q = {"queryId": "q-payment-splunk", "tool": "Splunk",
     "query": "index=\"payments\" correlationId=\"ord-2026-7f3a\"",
     "url": "https://splunk.example.com/en-US/app/search/search?q=..."}
finding = {"version": V, "runId": R, "stepId": "s2", "systemId": 2, "systemName": "Payment API", "signal": "logs",
           "status": "failed", "confidence": "confirmed", "reason": "Fraud check timed out after 30 s",
           "summary": "Payment API failed the charge: the call to Fraud Check timed out.",
           "evidence": ["2026-11-05T09:14:02Z ERROR payment-api fraud check timeout after 30000 ms"],
           "sources": [{"tool": "Splunk", "kind": "query", "queryId": "q-payment-splunk"}],
           "linkIds": ["q-payment-splunk"], "tokens": TOK}
ext = {"version": V, "runId": R, "stepId": "s3", "systemId": 6, "systemName": "Customer API", "signal": "logs",
       "status": "failed", "confidence": "confirmed", "reason": "Customer API answered 503 after 30 s",
       "summary": "Seen from Order API: the call failed.",
       "evidence": ["ERROR order-api customer-api 503 after 30000 ms"],
       "sources": [{"tool": "Splunk", "kind": "query", "queryId": "q-order-splunk"}], "linkIds": [],
       "tokens": {"input": 800, "output": 90}, "observedFrom": "Order API",
       "contact": {"ownerTeam": "Customer 360", "pointOfContact": "oncall@example.com",
                   "escalationChannel": "#cust-360-oncall", "docsUrl": "https://docs.example.com/customer-api",
                   "sla": "99.9%", "statusPageUrl": "https://status.example.com"}}
usage = {"version": V, "runId": R, "total": {"input": 18240, "output": 1180},
         "agents": [{"agent": "orchestrator", "model": "claude-sonnet-5-5", "tokens": {"input": 9000, "output": 700}},
                    {"agent": "log", "model": "claude-haiku-5-5", "tokens": {"input": 9240, "output": 480}}],
         "reads": 5, "cost": {"amount": 0.11, "currency": "USD", "source": "price_list"}}
answer = {"version": V, "runId": R, "scope": {"identifier": "ord-2026-7f3a", "identifierRole": "any", "correlationId": "ui-zfsjp8yt", "workflowId": 1, "environmentId": 3, "window": W},
          "verdict": "failed", "headline": "Order ord-2026-7f3a failed at Payment API",
          "flow": "Trace: Order Gateway → Payment API → Fraud Check. Span failed in Fraud Check: POST /score.",
          "cause": "The fraud check timed out.", "impact": "The order was not charged.",
          "causeConfidence": "inferred", "systems": [finding, ext],
          "followUps": ["Check Fraud Check Lambda cold starts"],
          "assumptions": ["Environment production", "Last hour"]}
plan = {"version": V, "runId": R, "summary": "Read the entry system, then fan out.",
        "steps": [{"id": "s1", "systemId": 1, "signal": "logs", "group": 0},
                  {"id": "s2", "systemId": 2, "signal": "logs", "dependsOn": ["s1"], "group": 1},
                  {"id": "s3", "systemId": 2, "signal": "trace", "dependsOn": ["s1"], "group": 1}]}
clar = {"version": V, "runId": R, "question": "Which environment?",
        "options": [{"id": "prod", "label": "production"}, {"id": "stg", "label": "staging"}],
        "index": 1, "max": 4, "allowText": True}


def ev(seq, kind, data):
    return {"version": V, "runId": R, "seq": seq, "type": kind, "data": data}


pulse_dash = {"name": "Kafka lag", "tool": "Grafana", "ref": "kafka-lag-uid"}
pulse_req = {
    "version": V, "runId": "pulse-1", "productId": 1, "environmentId": 3, "environment": "production",
    "window": W,
    "businessHours": {"days": ["mon", "tue", "wed", "thu", "fri"], "from": "08:00", "to": "18:00",
                      "timeZone": "Europe/Berlin"},
    "workflows": [{"workflowId": 1, "name": "Create Payment", "steps": [
        {"stepId": "w1s1", "systemId": 2, "systemName": "Payment API", "tool": "Splunk",
         "successQuery": "index=\"payments\" \"payment created\" | stats count",
         "failureQuery": "index=\"payments\" level=ERROR | stats count"}]}],
    "dashboards": [{"systemId": 4, "dashboard": pulse_dash}],
    "connectors": [conn_splunk], "limits": {"timeSeconds": 60, "reads": 40}, "summaryModel": "claude-haiku-5-5"}
pulse_res = {
    "version": V, "runId": "pulse-1", "window": W,
    "steps": [{"workflowId": 1, "stepId": "w1s1", "status": "ok", "messages": 986, "failures": 212}],
    "dashboards": [{"systemId": 4, "dashboard": pulse_dash, "verdict": "amber", "panels": [
        {"name": "lag orders.created", "value": 4200, "unit": "messages", "verdict": "amber",
         "verdictSource": "panel_threshold"}]}],
    "toolsSkipped": ["Kibana"], "headline": "Payments flowing; Kafka lag amber.", "usage": usage}


def sysobj(i, name, kind, boundary="internal", restricted=False):
    return {"id": i, "name": name, "type": kind, "platformId": 1, "boundary": boundary,
            "restricted": restricted, "tags": ["payments"]}


not_applicable = {"version": V, "runId": R, "stepId": "s4", "systemId": 9, "systemName": "Orders DB", "signal": "health",
                  "status": "not_applicable", "confidence": "unknown",
                  "summary": "No logs for this system. Attach a system dashboard to see its health.",
                  "evidence": [], "sources": [], "linkIds": [], "tokens": {"input": 0, "output": 0}}

run_saved = {"promptKey": "common-errors", "name": "Most common errors", "tool": "Dynatrace",
             "query": "fetch logs | filter service.name == \"product-api\"", "systemId": 2, "systemName": "Product API"}
checked = {"version": V, "runId": R, "stepId": "s1", "systemId": 2, "systemName": "Payment API", "signal": "health",
           "status": "affected", "confidence": "inferred", "summary": "Payment API: p95 840 ms; 0 error lines.",
           "checks": [{"kind": "response_time", "status": "affected", "value": "840 ms", "note": "4 times yesterday"},
                      {"kind": "errors", "status": "ok", "value": "0 error lines", "linkId": "q-payment-splunk"},
                      {"kind": "problems", "status": "not_checked", "note": "No tool can read problems"},
                      {"kind": "dashboard", "status": "not_applicable", "note": "No dashboard attached"}]}
saved_finding = {"version": V, "runId": R, "stepId": "saved", "systemId": 2, "systemName": "Product API", "status": "info",
                 "confidence": "confirmed", "summary": "Product API: mostly timeouts, 14 of 17 errors.",
                 "run": {"promptKey": "common-errors", "query": run_saved["query"], "rows": 3, "durationMs": 800}}
query_window = W
convert_req = {"version": V, "tool": "Dynatrace", "query": "fetch logs | filter service.name == \"product-api\"",
               "connector": conn_dt, "window": query_window,
               "systems": [{"name": "Product API", "serviceName": "product-api"}], "choices": {"product-api": "system"},
               "again": False}

files = {
    "RunRequest": ("run.schema.json", {
        "version": V, "runId": R, "productId": 1, "environmentId": 3, "environment": "production",
        "question": "what happened to ord-2026-7f3a?", "window": W,
        "runToken": "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJydW4tN2YzYSJ9.signature",
        "callbackBaseUrl": "http://flowark-api:8080", "limits": {"timeSeconds": 60, "reads": 40},
        "connectors": [conn_splunk, conn_dt], "models": {"orchestrator": "claude-sonnet-5-5"},
        "hints": {"identifier": "ord-2026-7f3a"}}),
    "ListScopeRequest": ("flowark-tools.schema.json", {"version": V, "runId": R, "query": "payments"}),
    "ListScopeResponse": ("flowark-tools.schema.json", {
        "version": V, "runId": R, "environments": [{"id": 3, "name": "production"}],
        "platforms": [{"id": 1, "name": "Kubernetes", "type": "kubernetes"}],
        "systems": [sysobj(1, "Order API", "application"), sysobj(2, "Payment API", "application"),
                    sysobj(6, "Customer API", "application", "external")],
        "workflows": [{"id": 1, "name": "Create Payment", "description": "Order to payment",
                       "systemIds": [1, 2]}]}),
    "GetWorkflowRequest": ("flowark-tools.schema.json", {"version": V, "runId": R, "workflowId": 1}),
    "GetWorkflowResponse": ("flowark-tools.schema.json", {
        "version": V, "runId": R, "workflowId": 1, "name": "Create Payment", "description": "Order to payment",
        "entryPoint": {"systemId": 1, "type": "http", "method": "POST", "endpoint": "/api/v1/orders"},
        "systems": [sysobj(1, "Order API", "application"), sysobj(2, "Payment API", "application")],
        "connections": [{"fromSystemId": 1, "toSystemId": 2, "protocol": "http", "mode": "sync",
                         "label": "POST /payments", "successCodes": [200, 201], "errorCodes": [500],
                         "successIndicators": ["payment created"], "failureIndicators": ["payment failed"],
                         "successMessage": "payment created", "correlationField": "correlationId"}]}),
    "GetQueriesRequest": ("flowark-tools.schema.json", {
        "version": V, "runId": R, "identifier": "ord-2026-7f3a", "identifierRole": "any", "workflowId": 1, "window": W,
        "errorsOnly": False}),
    "GetQueriesResponse": ("flowark-tools.schema.json", {
        "version": V, "runId": R, "mode": "A", "environment": "production", "window": W,
        "systems": [{"systemId": 2, "systemName": "Payment API", "queries": [q]}],
        "workflowQueries": [],
        "dashboards": [{"name": "Kafka lag", "tool": "Grafana", "ref": "kafka-lag-uid"}],
        "missing": [{"systemId": 6, "systemName": "Customer API", "reason": "External system"}]}),
    "GetSystemContextRequest": ("flowark-tools.schema.json", {"version": V, "runId": R, "systemId": 2}),
    "GetSystemContextResponse": ("flowark-tools.schema.json", {
        "version": V, "runId": R, "systemId": 2, "name": "Payment API", "type": "application",
        "boundary": "internal", "tools": ["Splunk", "Dynatrace"],
        "fields": [{"tool": "Splunk", "name": "index", "role": "index", "value": "payments", "source": "system"}],
        "dashboards": [{"name": "Payments overview", "tool": "Dynatrace", "url": "https://dt.example.com/d/pay"}]}),
    "GetConnectorsRequest": ("flowark-tools.schema.json", {"version": V, "runId": R}),
    "GetConnectorsResponse": ("flowark-tools.schema.json", {
        "version": V, "runId": R, "connectors": [conn_splunk, conn_dt]}),
    "AdapterRequest": ("adapter.schema.json", {
        "version": V, "runId": R, "stepId": "s2", "operation": "search_logs", "tool": "Splunk",
        "query": q["query"], "window": W, "maxRows": 50}),
    "AdapterResult": ("adapter.schema.json", {
        "version": V, "runId": R, "stepId": "s2", "operation": "search_logs", "tool": "Splunk",
        "transport": "cli", "rows": [{"_time": "2026-11-05T09:14:02Z", "message": "fraud check timeout"}],
        "count": 1, "truncated": False, "durationMs": 420}),
    "ConnectorTestRequest": ("adapter.schema.json", {
        "version": V, "runId": "test-1", "connector": conn_dt, "window": W}),
    "ConnectorTestResult": ("adapter.schema.json", {
        "version": V, "runId": "test-1", "ok": True, "message": "Dynatrace: read worked (1 row)",
        "durationMs": 380, "rows": 1}),
    "Plan": ("agents.schema.json", plan),
    "SubagentTask": ("agents.schema.json", {
        "version": V, "runId": R, "stepId": "s2", "systemId": 2, "systemName": "Payment API", "signal": "logs",
        "boundary": "internal", "queries": [q], "successIndicators": ["payment created"],
        "failureIndicators": ["payment failed"], "successCodes": [200, 201], "window": W,
        "budgets": {"reads": 3, "maxTurns": 6, "maxTokens": 20000, "timeSeconds": 30}}),
    "Finding": ("agents.schema.json", finding),
    "Clarification": ("agents.schema.json", clar),
    "ClarificationAnswer": ("agents.schema.json", {"version": V, "runId": R, "optionId": "prod"}),
    "Answer": ("answer.schema.json", answer),
    "Usage": ("answer.schema.json", usage),
    "PlanEvent": ("events.schema.json", ev(0, "plan", plan)),
    "ProgressEvent": ("events.schema.json", ev(1, "progress", {
        "stepId": "s1", "state": "started", "message": "Reading Order API logs"})),
    "SystemResultEvent": ("events.schema.json", ev(2, "system_result", finding)),
    "ClarifyEvent": ("events.schema.json", ev(3, "clarify", clar)),
    "AnswerEvent": ("events.schema.json", ev(4, "answer", answer)),
    "UsageEvent": ("events.schema.json", ev(5, "usage", usage)),
    "FallbackEvent": ("events.schema.json", ev(6, "fallback", {
        "reason": "agent_failed", "message": "AI query failed, check directly"})),
    "ErrorEvent": ("events.schema.json", ev(7, "error", {"code": "unavailable", "message": "Splunk: unavailable"})),
    "TraceEvent": ("events.schema.json", ev(8, "trace", {
        "status": "answered", "startedAt": "2026-11-05T09:30:00Z", "durationMs": 41200, "tokens": {"input": 4478, "output": 1812},
        "cost": 0.04, "reads": 4, "readsLimit": 40, "timeLimitMs": 90000, "level": "full",
        "spans": [
            {"id": "s1", "kind": "request", "name": "Request received", "startMs": 0, "durationMs": 0, "status": "ok",
             "input": "What happened to order ORD-1?"},
            {"id": "s2", "kind": "orchestrator", "name": "Orchestrator: focus", "agent": "orchestrator",
             "model": "claude-sonnet-5-5", "startMs": 20, "durationMs": 3600, "tokens": {"input": 1282, "output": 164},
             "cost": 0.006, "status": "ok"},
            {"id": "s3", "parentId": "s2", "kind": "flowark_api", "name": "Flowark API: list_scope", "startMs": 30,
             "durationMs": 70, "status": "ok"},
            {"id": "s4", "kind": "subagent", "name": "Log agent: Order API", "agent": "log", "judge": "code",
             "startMs": 8500, "durationMs": 600, "status": "ok", "output": "ok: 3 log lines, no errors"},
            {"id": "s5", "parentId": "s4", "kind": "tool", "name": "Splunk: search_logs", "startMs": 8520,
             "durationMs": 520, "status": "ok", "rows": 3},
            {"id": "s6", "parentId": "s5", "kind": "attempt", "name": "Attempt 1", "attempt": 1, "startMs": 8520,
             "durationMs": 520, "status": "ok", "exitCode": 0,
             "command": "splunkctl --timeout 23 search export 'search index=\"orders\" correlationId=\"ORD-1\"' --yes --output json"}
        ]})),
    "PulseRequest": ("pulse.schema.json", pulse_req),
    "PulseResult": ("pulse.schema.json", pulse_res),
    "LogEntry": ("log-entry.schema.json", {
        "version": V, "runId": R, "kind": "tool_call", "level": "full", "step": "s2", "agent": "log",
        "tool": "Splunk", "status": "ok", "durationMs": 420, "content": "rows=1"}),
}

manifest = []


def put(name, schema, doc, valid=True, defn=None, sub=""):
    fn = f"{name}{sub}.json"
    with open(os.path.join(EX, fn), "w", newline="\n") as handle:
        json.dump(doc, handle, indent=2)
        handle.write("\n")
    manifest.append({"file": fn, "schema": schema, "def": defn or name, "valid": valid})


for key, (schema_file, document) in files.items():
    put(key, schema_file, document)
put("ExternalFinding", "agents.schema.json", ext, defn="Finding")
put("ChecksFinding", "agents.schema.json", checked, defn="Finding")
put("SavedQueryFinding", "agents.schema.json", saved_finding, defn="Finding")
put("SavedQueryRunRequest", "run.schema.json", {**files["RunRequest"][1], "question": "Most common errors of Product API?", "savedQuery": run_saved}, defn="RunRequest")
put("SavedQueryProblemRunRequest", "run.schema.json", {**files["RunRequest"][1], "savedQuery": {
    "promptKey": "common-errors", "name": "Most common errors", "problem": "Payment API has no service name."}}, defn="RunRequest")
put("InfoAnswer", "answer.schema.json", {"version": V, "runId": R, "verdict": "info", "headline": "Mostly timeouts.", "systems": [saved_finding]}, defn="Answer")
put("QueryConvertRequest", "queries.schema.json", convert_req)
put("PromptConversion", "queries.schema.json", {
    "name": "Most common errors", "text": "Which errors does {system} log most?", "source": convert_req["query"],
    "query": "fetch logs | filter service.name == \"{system}\"", "steps": ["Reads logs"], "notes": [],
    "values": [{"value": "product-api", "field": "service.name", "choice": "system", "options": ["system", "fixed"]}]})
put("QueryTestRequest", "queries.schema.json", {"version": V, "tool": "Dynatrace", "query": "fetch logs", "connector": conn_dt, "window": W})
put("PromptTestResult", "queries.schema.json", {"rows": 3, "durationMs": 800})
put("QueryError", "queries.schema.json", {"error": "Dynatrace: the field does not exist."})
put("ClarificationAnswerText", "agents.schema.json",
    {"version": V, "runId": R, "optionId": "other", "text": "ORD-F58611"}, defn="ClarificationAnswer")
put("NotApplicableFinding", "agents.schema.json", not_applicable, defn="Finding")
put("StreamEvent", "events.schema.json", files["SystemResultEvent"][1], True, "StreamEvent", ".system-result")


def broken(key, mutate, sub, defn=None, schema=None):
    document = copy.deepcopy(files[key][1])
    mutate(document)
    put(defn or key, schema or files[key][0], document, False, defn or key, sub)


broken("Finding", lambda d: d.update(status="green"), ".invalid-status")
broken("Finding", lambda d: d.pop("confidence"), ".missing-confidence")
broken("Finding", lambda d: d.update(checks=[{"kind": "latency", "status": "ok"}]), ".bad-check-kind")
broken("RunRequest", lambda d: d.update(version="flowark/v2"), ".wrong-version")
broken("Answer", lambda d: d["scope"].pop("environmentId"), ".scope-without-environment")
broken("Answer", lambda d: d.update(verdict="great"), ".invalid-verdict")
broken("GetQueriesRequest", lambda d: d.update(identifierRole="customer_id"), ".invalid-identifier-role")
broken("Answer", lambda d: d["scope"].update(correlationId=7), ".scope-bad-correlation-id")
broken("Clarification", lambda d: d.update(options=[{"id": "a", "label": "A"}]), ".one-option")
broken("Clarification", lambda d: d.update(index=0), ".index-zero")
broken("ClarificationAnswer", lambda d: d.update(text="ORD-F58611"), ".text-without-other")
broken("ClarificationAnswer", lambda d: d.update(optionId="other", text="x" * 301), ".text-too-long")
broken("AdapterResult", lambda d: d.update(transport="http"), ".bad-transport")
broken("ConnectorTestResult", lambda d: d.pop("ok"), ".missing-ok")
broken("ErrorEvent", lambda d: d.update(type="unknown_kind"), ".unknown-type", "StreamEvent")
broken("PlanEvent", lambda d: d["data"]["steps"][0].pop("signal"), ".plan-step-without-signal", "StreamEvent")

with open(os.path.join(EX, "manifest.json"), "w", newline="\n") as handle:
    json.dump({"description": "Golden fixtures of the agent contracts. valid=false files must be rejected by the schema.",
               "fixtures": manifest}, handle, indent=2)
    handle.write("\n")
print(len(manifest), "fixtures")
