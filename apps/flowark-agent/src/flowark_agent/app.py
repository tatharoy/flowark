"""FastAPI app. No database, no user-facing port: only the Flowark API calls it.

POST   /v1/runs                      RunRequest -> SSE stream (event name = type, data = the StreamEvent JSON)
POST   /v1/runs/{runId}/clarification ClarificationAnswer -> resumes the paused run
DELETE /v1/runs/{runId}              cancels a run
POST   /v1/connectors/test            ConnectorTestRequest -> ConnectorTestResult (one probe read, never a 500)
POST   /v1/pulse                     PulseRequest -> PulseResult (fixed graph, no planning)
POST   /v1/queries/convert           QueryConvertRequest -> PromptConversion or {error} (the query is run once)
POST   /v1/queries/test              QueryTestRequest -> PromptTestResult or {error}
POST   /v1/attributes/assist         AttributesAssistRequest -> AttributesAssistTurn (one model call, no tool read)
GET    /healthz
"""

from __future__ import annotations

import json
import logging
import time
from collections.abc import AsyncIterator
from typing import Any

from fastapi import FastAPI, HTTPException
from fastapi.responses import JSONResponse
from sse_starlette.sse import EventSourceResponse

from .adapters import AdapterHub
from .attributes_assist import assist
from .config import Settings, load_settings
from .connector_test import probe_connector
from .contracts.adapter_schema import ConnectorTestRequest, ConnectorTestResult
from .contracts.agents_schema import ClarificationAnswer
from .contracts.attributes_schema import AttributesAssistRequest
from .contracts.pulse_schema import PulseRequest
from .contracts.queries_schema import QueryConvertRequest, QueryTestRequest
from .contracts.run_schema import RunRequest
from .pulse import run_pulse
from .queries import convert, test_query
from .runlog import RunLogger
from .runs import DuplicateRunError, RunManager


def create_app(settings: Settings | None = None, manager: RunManager | None = None) -> FastAPI:
    settings = settings or load_settings()
    manager = manager or RunManager(settings)
    app = FastAPI(title="Flowark agent service", version="0.1.0", docs_url=None, redoc_url=None)
    app.state.manager = manager
    logging.getLogger("sse_starlette").setLevel(logging.WARNING)

    @app.get("/healthz")
    async def healthz() -> dict[str, str]:
        return {"status": "ok"}

    @app.post("/v1/runs")
    async def start_run(body: RunRequest) -> EventSourceResponse:
        try:
            session = manager.start(body)
        except DuplicateRunError as exc:
            raise HTTPException(409, f"run {body.runId.root} is already running") from exc

        async def events() -> AsyncIterator[dict[str, str]]:
            async for envelope in manager.stream(session):
                yield {"event": envelope["type"], "data": json.dumps(envelope, ensure_ascii=False)}

        return EventSourceResponse(events())

    @app.post("/v1/runs/{run_id}/clarification", status_code=202)
    async def clarification(run_id: str, body: ClarificationAnswer) -> dict[str, str]:
        if body.runId.root != run_id:
            raise HTTPException(400, "runId in the body does not match the path")
        if body.text and body.optionId != "other":
            raise HTTPException(422, "typed text needs optionId other")
        if not manager.answer_clarification(run_id, body.optionId, body.text):
            raise HTTPException(404, "no run is waiting for an answer")
        return {"status": "accepted"}

    @app.delete("/v1/runs/{run_id}", status_code=202)
    async def cancel(run_id: str) -> dict[str, str]:
        if not manager.cancel(run_id):
            raise HTTPException(404, "no such run")
        return {"status": "cancelling"}

    @app.post("/v1/connectors/test")
    async def connector_test(body: ConnectorTestRequest) -> ConnectorTestResult:
        return await probe_connector(body, manager.registry(), settings.agent)

    @app.post("/v1/queries/convert")
    async def queries_convert(body: QueryConvertRequest) -> JSONResponse:
        return JSONResponse(await convert(body, manager.registry(), manager.model(), settings.agent))

    @app.post("/v1/queries/test")
    async def queries_test(body: QueryTestRequest) -> JSONResponse:
        return JSONResponse(await test_query(body, manager.registry(), settings.agent))

    @app.post("/v1/attributes/assist")
    async def attributes_assist(body: AttributesAssistRequest) -> JSONResponse:
        return JSONResponse(await assist(body, manager.model(), settings.agent))

    @app.post("/v1/pulse")
    async def pulse(body: PulseRequest) -> JSONResponse:
        run_id = body.runId.root
        config = settings.agent
        log = RunLogger(run_id, config.logging.level)
        hub = AdapterHub(
            run_id=run_id,
            registry=manager.registry(),
            connectors=list(body.connectors),
            config=config,
            logger=log,
            reads_limit=body.limits.reads,
            deadline=time.monotonic() + body.limits.timeSeconds,
        )
        model = manager.model() if body.summaryModel else None
        result: dict[str, Any] = await run_pulse(body, hub, config=config, model=model)
        log.log("run", status="pulse finished")
        return JSONResponse(result)

    return app
