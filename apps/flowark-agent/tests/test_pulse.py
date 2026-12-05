from __future__ import annotations

import copy
import io
import json
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

import httpx

from flowark_agent.adapters import AdapterHub, AdapterRegistry, FakeAdapter
from flowark_agent.app import create_app
from flowark_agent.config import AgentConfig
from flowark_agent.contracts.pulse_schema import PulseRequest
from flowark_agent.llm import FakeModel
from flowark_agent.pulse import in_window, run_pulse
from flowark_agent.runlog import RunLogger
from flowark_agent.runs import RunManager

EXAMPLES = Path(__file__).resolve().parents[3] / "docs" / "schema" / "agents" / "examples"
BASE: dict[str, Any] = json.loads((EXAMPLES / "PulseRequest.json").read_text(encoding="utf-8"))
TUESDAY_NOON = datetime(2026, 11, 3, 11, 0, tzinfo=UTC)  # 12:00 in Berlin, a Tuesday
SUNDAY = datetime(2026, 11, 8, 11, 0, tzinfo=UTC)


def request(**changes: Any) -> PulseRequest:
    doc = copy.deepcopy(BASE)
    doc.update(changes)
    return PulseRequest.model_validate(doc)


def hub(req: PulseRequest, adapters: list[FakeAdapter], caps: dict[str, list[str]]) -> AdapterHub:
    registry = AdapterRegistry()
    for a in adapters:
        registry.register(a)
    connectors = [{"tool": t, "transport": "cli", "capabilities": c} for t, c in caps.items()]
    return AdapterHub(
        run_id="pulse-1",
        registry=registry,
        config=AgentConfig(),
        logger=RunLogger("pulse-1", "off"),
        connectors=[type(req.connectors[0]).model_validate(c) for c in connectors],
        reads_limit=40,
    )


def test_in_window_uses_the_time_zone_and_days() -> None:
    assert in_window(TUESDAY_NOON, ["tue"], "08:00", "18:00", "Europe/Berlin")
    assert not in_window(SUNDAY, ["mon", "tue"], "08:00", "18:00", "Europe/Berlin")
    assert not in_window(datetime(2026, 11, 3, 20, 0, tzinfo=UTC), ["tue"], "08:00", "18:00", "Europe/Berlin")


async def test_zero_success_messages_in_business_hours_is_red_and_failures_are_counted() -> None:
    req = request(dashboards=[])
    splunk = FakeAdapter("Splunk", {"search_logs": [[{"count": 0}], [{"count": 7}]]})
    result = await run_pulse(
        req, hub(req, [splunk], {"Splunk": ["search_logs"]}), config=AgentConfig(), now=TUESDAY_NOON
    )
    assert result["steps"][0]["status"] == "failed" and (
        result["steps"][0]["messages"],
        result["steps"][0]["failures"],
    ) == (0, 7)


async def test_zero_messages_outside_business_hours_is_not_red() -> None:
    req = request(dashboards=[])
    splunk = FakeAdapter("Splunk", {"search_logs": [[{"count": 0}]]})
    result = await run_pulse(
        req, hub(req, [splunk], {"Splunk": ["search_logs"]}), config=AgentConfig(), now=SUNDAY
    )
    assert result["steps"][0]["status"] == "ok"


async def test_messages_flowing_with_failures_is_ok_and_shown_as_numbers() -> None:
    req = request(dashboards=[])
    splunk = FakeAdapter("Splunk", {"search_logs": [[{"count": 986}], [{"count": 212}]]})
    result = await run_pulse(
        req, hub(req, [splunk], {"Splunk": ["search_logs"]}), config=AgentConfig(), now=TUESDAY_NOON
    )
    step = result["steps"][0]
    assert (step["status"], step["messages"], step["failures"]) == ("ok", 986, 212)


async def test_a_run_window_decides_instead_of_business_hours() -> None:
    doc = copy.deepcopy(BASE)
    doc["dashboards"] = []
    doc["workflows"][0]["steps"][0]["runWindow"] = "02:00-03:00"
    req = PulseRequest.model_validate(doc)
    splunk = FakeAdapter("Splunk", {"search_logs": [[{"count": 0}]]})
    result = await run_pulse(
        req, hub(req, [splunk], {"Splunk": ["search_logs"]}), config=AgentConfig(), now=TUESDAY_NOON
    )
    assert result["steps"][0]["status"] == "ok"


async def test_a_tool_that_cannot_be_read_is_skipped_with_links_only_and_a_failing_read_is_unknown() -> None:
    req = request(dashboards=[])
    result = await run_pulse(req, hub(req, [], {}), config=AgentConfig(), now=TUESDAY_NOON)
    assert result["steps"][0]["status"] == "skipped" and result["toolsSkipped"] == ["Splunk"]
    bad = FakeAdapter(
        "Splunk", {"search_logs": [{"error": "unauthorized", "message": "Splunk: 401, token expired"}]}
    )
    result = await run_pulse(
        req, hub(req, [bad], {"Splunk": ["search_logs"]}), config=AgentConfig(), now=TUESDAY_NOON
    )
    assert result["steps"][0]["status"] == "unknown" and "401" in result["steps"][0]["checkError"]["message"]


async def test_dashboard_verdict_prefers_panel_threshold_then_monitor_then_problem_and_never_a_baseline() -> (
    None
):
    req = request(workflows=[])
    grafana = FakeAdapter(
        "Grafana",
        {
            "get_dashboard": [
                [
                    {
                        "name": "lag",
                        "query": "q1",
                        "threshold": {"amber": 1000, "red": 5000},
                        "unit": "messages",
                    },
                    {"name": "errors", "query": "q2"},
                    {"name": "depth", "query": "q3"},
                ]
            ],
            "run_panel_query": [[{"value": 4200}], [{"value": 3}], [{"value": 9}]],
            "list_problems": [[{"state": "alert", "kind": "monitor", "title": "errors high"}]],
        },
    )
    h = hub(req, [grafana], {"Grafana": ["get_dashboard", "run_panel_query", "list_problems"]})
    result = await run_pulse(req, h, config=AgentConfig(), now=TUESDAY_NOON)
    panels = {p["name"]: p for p in result["dashboards"][0]["panels"]}
    assert (panels["lag"]["verdict"], panels["lag"]["verdictSource"]) == ("amber", "panel_threshold")
    assert (panels["errors"]["verdict"], panels["errors"]["verdictSource"]) == ("red", "monitor")
    assert result["dashboards"][0]["verdict"] == "red"
    assert all(
        p["verdictSource"] in ("panel_threshold", "monitor", "problem", "none") for p in panels.values()
    )


async def test_dashboard_on_a_tool_without_panel_data_is_skipped_and_an_unreadable_one_is_marked() -> None:
    req = request(workflows=[])
    result = await run_pulse(req, hub(req, [], {}), config=AgentConfig(), now=TUESDAY_NOON)
    assert result["dashboards"][0]["verdict"] == "none" and result["toolsSkipped"] == ["Grafana"]
    broken = FakeAdapter(
        "Grafana", {"get_dashboard": [{"error": "unavailable", "message": "Grafana: unavailable"}]}
    )
    result = await run_pulse(
        req, hub(req, [broken], {"Grafana": ["get_dashboard"]}), config=AgentConfig(), now=TUESDAY_NOON
    )
    assert result["dashboards"][0]["verdict"] == "unreadable"


async def test_headline_only_with_a_model_and_usage_is_reported() -> None:
    req = request(dashboards=[])
    splunk = FakeAdapter("Splunk", {"search_logs": [[{"count": 5}]]})
    model = FakeModel({"pulse": ["Payments flowing."]})
    result = await run_pulse(
        req,
        hub(req, [splunk], {"Splunk": ["search_logs"]}),
        config=AgentConfig(),
        model=model,
        now=TUESDAY_NOON,
    )
    assert result["headline"] == "Payments flowing." and result["usage"]["cost"]["source"] == "price_list"
    result = await run_pulse(
        req,
        hub(req, [splunk], {"Splunk": ["search_logs"]}),
        config=AgentConfig(),
        model=None,
        now=TUESDAY_NOON,
    )
    assert "headline" not in result


async def test_pulse_endpoint_returns_a_valid_result() -> None:
    from flowark_agent.config import Logging, Settings

    settings = Settings(agent=AgentConfig(logging=Logging(level="off")))
    registry = AdapterRegistry()
    registry.register(FakeAdapter("Splunk", {"search_logs": [[{"count": 3}]]}))
    manager = RunManager(
        settings, model_factory=lambda s: FakeModel({"pulse": ["ok"]}), registry_factory=lambda: registry
    )
    app = create_app(settings, manager)
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://agent") as client:
        response = await client.post("/v1/pulse", json=BASE)
    assert response.status_code == 200
    body = response.json()
    assert body["runId"] == "pulse-1" and body["steps"][0]["stepId"] == "w1s1" and body["headline"] == "ok"


def test_log_is_silent_when_off() -> None:
    buf = io.StringIO()
    RunLogger("x", "off", stream=buf).log("run")
    assert buf.getvalue() == ""
