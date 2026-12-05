"""Reduces trace spans and dashboard panels in code, so the model only judges. Nothing here calls a tool or a model."""

from __future__ import annotations

import re
from dataclasses import dataclass, field
from typing import Any

# --- traces -------------------------------------------------------------------------------------------------------

_TRACE_KEYS = ("trace_id", "dt.trace_id", "trace.id", "traceId", "traceid", "TraceId")
_TRACE_ID = re.compile(r"^[0-9a-fA-F]{32}$")
_SERVICE_KEYS = ("service.name", "dt.service.name", "service", "dt.entity.service")


def looks_like_trace_id(value: str | None) -> bool:
    """A W3C trace id: 32 hex digits. A business identifier (ORD-1, PAY-2026...) is not one."""
    return bool(value and _TRACE_ID.match(value.strip()))


def extract_trace_ids(rows: list[dict[str, Any]], limit: int = 3) -> list[str]:
    """Trace ids found in log rows under the usual keys, most frequent first. Never guesses from free text."""
    counts: dict[str, int] = {}
    for row in rows:
        for key in _TRACE_KEYS:
            value = row.get(key)
            if isinstance(value, str) and _TRACE_ID.match(value.strip()):
                found = value.strip().lower()
                counts[found] = counts.get(found, 0) + 1
    return [t for t, _ in sorted(counts.items(), key=lambda kv: -kv[1])][:limit]


def _number(value: Any) -> float | None:
    if isinstance(value, bool):
        return None
    if isinstance(value, (int, float)):
        return float(value)
    if isinstance(value, str):
        try:
            return float(value)
        except ValueError:
            return None
    return None


def _failed(span: dict[str, Any]) -> bool:
    if span.get("request.is_failed") in (True, "true", "True"):
        return True
    return str(span.get("span.status_code", "")).lower() == "error"


def _service_of(span: dict[str, Any]) -> str:
    for key in _SERVICE_KEYS:
        if isinstance(span.get(key), str) and span[key]:
            return str(span[key])
    return "unknown service"


@dataclass
class SpanSummary:
    spans: int
    failed: int
    services: dict[str, dict[str, int]]
    lines: list[str]
    stopped_at: str | None
    failed_spans: list[tuple[str, str]] = field(default_factory=list)  # (service, span name), in start order
    slowest: dict[str, tuple[str, float]] = field(
        default_factory=dict
    )  # per service: (span name, duration as the tool gave it; nanoseconds in the DQL templates)
    order: list[str] = field(default_factory=list)  # the services in the order their first span started


def reduce_spans(rows: list[dict[str, Any]], focus_service: str | None = None) -> SpanSummary:
    """Spans per service (count and failures), the slowest spans and where the request stopped. Durations are shown as the
    tool gave them (no unit is assumed)."""
    ordered = sorted(rows, key=lambda r: str(r.get("start_time", "")))
    services: dict[str, dict[str, int]] = {}
    for span in ordered:
        entry = services.setdefault(_service_of(span), {"spans": 0, "failed": 0})
        entry["spans"] += 1
        entry["failed"] += 1 if _failed(span) else 0
    failed = [s for s in ordered if _failed(s)]
    stopped = None
    if failed:
        last = failed[-1]
        stopped = f"{_service_of(last)}: {last.get('span.name', 'a span')}"
    slow = sorted(
        (s for s in ordered if _number(s.get("duration")) is not None),
        key=lambda s: -(_number(s.get("duration")) or 0.0),
    )[:3]
    lines = [
        f"{name}: {v['spans']} spans, {v['failed']} failed"
        + (" (this system)" if name == focus_service else "")
        for name, v in services.items()
    ]
    lines += [
        f"slow span: {s.get('span.name', '?')} in {_service_of(s)} duration={s.get('duration')}" for s in slow
    ]
    lines += [f"failed span: {s.get('span.name', '?')} in {_service_of(s)}" for s in failed[:3]]
    if stopped:
        lines.append(f"the request stopped at {stopped}")
    failed_spans = [(_service_of(s), str(s.get("span.name", "a span"))) for s in failed]
    slowest: dict[str, tuple[str, float]] = {}
    for span in ordered:
        duration = _number(span.get("duration"))
        service = _service_of(span)
        if duration is not None and (service not in slowest or duration > slowest[service][1]):
            slowest[service] = (str(span.get("span.name", "a span")), duration)
    return SpanSummary(
        len(ordered), len(failed), services, lines, stopped, failed_spans, slowest, order=list(services)
    )


# --- dashboards ---------------------------------------------------------------------------------------------------

BASELINE_FACTOR = 2.0
_UUID = re.compile(r"[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
_GRAFANA = re.compile(r"/d/([A-Za-z0-9_-]+)")
_DATADOG = re.compile(r"/dashboard/([a-z0-9]{3}-[a-z0-9]{3}-[a-z0-9]{3})(?![A-Za-z0-9-])")


def dashboard_ref(ref: str | None, url: str | None) -> str | None:
    """The machine-readable dashboard reference: the stored one, else parsed from the URL (a Dynatrace document id, a Datadog
    dashboard id or a Grafana uid). None when the URL does not carry one."""
    if ref:
        return ref
    if not url:
        return None
    if match := _UUID.search(url):
        return match.group(0)
    if match := _DATADOG.search(url):
        return match.group(1)
    if match := _GRAFANA.search(url):
        return match.group(1)
    return None


def numeric_series(rows: list[dict[str, Any]]) -> list[float]:
    """The numbers of a panel's result: a timeseries array, or the first numeric column of the rows."""
    skip = {"timeframe", "interval", "start", "end", "start_time", "end_time"}
    for row in rows:
        for key, value in row.items():
            if key in skip or not isinstance(value, list):
                continue
            numbers = [n for n in (_number(v) for v in value) if n is not None]
            if numbers:
                return numbers
    series: list[float] = []
    chosen: str | None = None
    for row in rows:
        for key, value in row.items():
            if key in skip or (chosen is not None and key != chosen):
                continue
            number = _number(value)
            if number is not None:
                chosen = key
                series.append(number)
    return series


def trend_of(series: list[float]) -> str:
    if len(series) < 2:
        return "flat"
    third = max(1, len(series) // 3)
    head = sum(series[:third]) / third
    tail = sum(series[-third:]) / third
    if tail > head * 1.1 + 1e-9:
        return "rising"
    if tail < head * 0.9 - 1e-9:
        return "falling"
    return "flat"


@dataclass
class PanelFacts:
    dashboard: str
    panel: str
    value: float | None
    trend: str
    verdict: str  # red | ok | none
    source: str  # panel_threshold | problem | baseline | none
    confidence: str  # confirmed | inferred | unknown
    threshold: float | None = None
    baseline: float | None = None

    def as_dict(self) -> dict[str, Any]:
        return {
            "dashboard": self.dashboard,
            "panel": self.panel,
            "value": self.value,
            "trend": self.trend,
            "verdict": self.verdict,
            "verdictSource": self.source,
            "confidence": self.confidence,
            "threshold": self.threshold,
            "baseline": self.baseline,
        }


def judge_panel(
    dashboard: str,
    panel: str,
    series: list[float],
    *,
    threshold: float | None,
    problem_open: bool,
    baseline: list[float] | None = None,
) -> PanelFacts:
    """Flowark sets no thresholds. In order: the panel's own threshold (Confirmed), an open problem or monitor on the same
    service (Confirmed), the same window a day earlier computed in code (Inferred), else the value and its trend only."""
    value = series[-1] if series else None
    trend = trend_of(series)
    if value is not None and threshold is not None:
        verdict = "red" if value >= threshold else "ok"
        return PanelFacts(
            dashboard, panel, value, trend, verdict, "panel_threshold", "confirmed", threshold=threshold
        )
    if problem_open:
        return PanelFacts(dashboard, panel, value, trend, "red", "problem", "confirmed")
    if value is not None and baseline:
        base = baseline[-1]
        if base > 0:
            verdict = "red" if value >= base * BASELINE_FACTOR else "ok"
            return PanelFacts(dashboard, panel, value, trend, verdict, "baseline", "inferred", baseline=base)
    return PanelFacts(dashboard, panel, value, trend, "none", "none", "unknown")
