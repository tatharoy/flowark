"""The rows are exactly the systems of the question's scope: one named system (or infrastructure) is one row, never the workflow's."""

from __future__ import annotations

from typing import Any

from test_m2e import healthy_recordings, model_script, run, tools_with_infrastructure

OK_ANSWER = {"headline": "No errors found in Order API in the last hour."}


async def test_a_system_named_with_its_workflow_is_one_row_not_the_workflows_databases_and_brokers() -> None:
    tools = tools_with_infrastructure()
    model = model_script(
        answer=OK_ANSWER,
        steps=[(1, "logs"), (9, "health"), (7, "health")],
        focus={"systemId": 1, "workflowId": 1, "summary": "Order API"},
    )
    out, _, _ = await run("What is failing in Order API?", model, tools, healthy_recordings(tools))
    assert [r["systemName"] for r in out.answer["systems"]] == ["Order API"]
    assert out.answer["scope"]["systemId"] == 1


async def test_an_infrastructure_question_is_one_row_with_a_neutral_headline_and_an_unclear_verdict() -> None:
    tools = tools_with_infrastructure()
    model = model_script(
        answer={"headline": "Kafka looks fine"},
        steps=[(7, "health"), (1, "logs"), (9, "health")],
        focus={"systemId": 7, "workflowId": 1, "summary": "Kafka"},
    )
    out, _, _ = await run("Is Kafka healthy?", model, tools, healthy_recordings(tools))
    answer: dict[str, Any] = out.answer
    assert [r["systemName"] for r in answer["systems"]] == ["Kafka Order Events"]
    assert answer["systems"][0]["status"] == "not_applicable"
    assert answer["headline"] == "Kafka Order Events health was not read: no system dashboard is attached."
    assert answer["verdict"] == "unclear"
    assert not any("was not read" in a for a in answer["assumptions"])


async def test_an_infrastructure_system_with_a_dashboard_is_one_row_judged_by_its_panel() -> None:
    tools = tools_with_infrastructure()
    tools["get_system_context"]["responses"]["9"] = {
        "version": "flowark/v1", "runId": "x", "systemId": 9, "name": "Orders DB", "type": "database", "boundary": "internal",
        "fields": [], "dashboards": [{"name": "Orders DB", "tool": "Grafana", "ref": "db-uid", "url": "https://g/d/db-uid"}],
    }  # fmt: skip
    recordings = healthy_recordings(tools) + [
        {"tool": "Grafana", "operation": "get_dashboard", "query": "db-uid",
         "result": [{"panel": "Connections", "query": "timeseries conns", "threshold": 100.0}]},
        {"tool": "Grafana", "operation": "run_panel_query", "query": "timeseries conns",
         "result": [{"interval": 60000, "conns": [20, 40, 60, 80]}]},
    ]  # fmt: skip
    model = model_script(
        answer={"headline": "Orders DB is within its limits"},
        steps=[(9, "health")],
        focus={"systemId": 9, "workflowId": 1, "summary": "Orders DB"},
    )
    out, _, _ = await run(
        "Is Orders DB OK?", model, tools, recordings, caps={"Splunk": ["search_logs"], "Grafana": ["get_dashboard", "run_panel_query"]}
    )  # fmt: skip
    assert [r["systemName"] for r in out.answer["systems"]] == ["Orders DB"]
    assert out.answer["systems"][0]["status"] == "ok" and out.answer["verdict"] == "success"


async def test_a_workflow_scope_still_has_every_infrastructure_system_of_the_workflow() -> None:
    tools = tools_with_infrastructure()
    model = model_script(
        answer=OK_ANSWER,
        steps=[(1, "logs")],
        focus={"workflowId": 1, "summary": "Create Payment"},
    )
    out, _, _ = await run(
        "Did anything fail in Create Payment in the last hour?", model, tools, healthy_recordings(tools)
    )
    names = {r["systemName"] for r in out.answer["systems"]}
    assert {"Orders DB", "Kafka Order Events", "Order API"} <= names
