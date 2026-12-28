"""Contract tests: generated models are current, and every golden fixture behaves as the manifest says."""

from __future__ import annotations

import filecmp
import importlib
import json
import subprocess
import sys
from pathlib import Path
from typing import Any

import pytest
from jsonschema import Draft202012Validator
from referencing import Registry, Resource

ROOT = Path(__file__).resolve().parents[1]
SCHEMAS = ROOT.parents[1] / "docs" / "schema" / "agents"
BASE = "https://flowark.dev/schema/agents/v1/"
MANIFEST = json.loads((SCHEMAS / "examples" / "manifest.json").read_text(encoding="utf-8"))["fixtures"]

# schema file -> generated module
MODULES = {
    "common.schema.json": "common_schema",
    "run.schema.json": "run_schema",
    "flowark-tools.schema.json": "flowark_tools_schema",
    "adapter.schema.json": "adapter_schema",
    "agents.schema.json": "agents_schema",
    "answer.schema.json": "answer_schema",
    "events.schema.json": "events_schema",
    "pulse.schema.json": "pulse_schema",
    "log-entry.schema.json": "log_entry_schema",
    "attributes.schema.json": "attributes_schema",
    "queries.schema.json": "queries_schema",
}


def _registry() -> Registry:
    resources = []
    for path in SCHEMAS.glob("*.schema.json"):
        resources.append(
            (BASE + path.name, Resource.from_contents(json.loads(path.read_text(encoding="utf-8"))))
        )
    return Registry().with_resources(resources)


def _strip(value: Any) -> Any:
    if isinstance(value, dict):
        return {k: _strip(v) for k, v in value.items() if v is not None}
    if isinstance(value, list):
        return [_strip(v) for v in value]
    return value


def test_generated_contracts_are_current(tmp_path: Path) -> None:
    out = tmp_path / "contracts"
    subprocess.run([sys.executable, str(ROOT / "scripts" / "generate_contracts.py"), str(out)], check=True)  # noqa: S603
    committed = ROOT / "src" / "flowark_agent" / "contracts"
    names = sorted(p.name for p in out.glob("*.py"))
    assert names == sorted(p.name for p in committed.glob("*.py")), (
        "module list differs: regenerate the contracts"
    )
    for name in names:
        assert filecmp.cmp(out / name, committed / name, shallow=False), (
            f"{name} is stale: run scripts/generate_contracts.py"
        )


def test_schemas_are_valid_draft_2020_12() -> None:
    for path in SCHEMAS.glob("*.schema.json"):
        Draft202012Validator.check_schema(json.loads(path.read_text(encoding="utf-8")))


# invalid fixtures that break an if/then rule: the generated models cannot express it, test_fixture_matches_schema rejects them
SCHEMA_ONLY = {"ClarificationAnswer.text-without-other.json"}


@pytest.mark.parametrize("entry", MANIFEST, ids=lambda e: e["file"])
def test_fixture_matches_schema(entry: dict[str, Any]) -> None:
    document = json.loads((SCHEMAS / "examples" / entry["file"]).read_text(encoding="utf-8"))
    validator = Draft202012Validator(
        {"$ref": f"{BASE}{entry['schema']}#/$defs/{entry['def']}"}, registry=_registry()
    )
    errors = list(validator.iter_errors(document))
    assert (not errors) == entry["valid"], [e.message for e in errors][:2]


@pytest.mark.parametrize("entry", [e for e in MANIFEST if e["valid"]], ids=lambda e: e["file"])
def test_valid_fixture_round_trips_through_generated_model(entry: dict[str, Any]) -> None:
    module = importlib.import_module(f"flowark_agent.contracts.{MODULES[entry['schema']]}")
    model = getattr(module, entry["def"])
    document = json.loads((SCHEMAS / "examples" / entry["file"]).read_text(encoding="utf-8"))
    parsed = model.model_validate(document)
    assert _strip(parsed.model_dump(mode="json", by_alias=True)) == document


@pytest.mark.parametrize("entry", [e for e in MANIFEST if not e["valid"]], ids=lambda e: e["file"])
def test_invalid_fixture_is_rejected_by_generated_model_or_schema(entry: dict[str, Any]) -> None:
    # the schema is the authority; the generated models must reject at least the structural mistakes
    module = importlib.import_module(f"flowark_agent.contracts.{MODULES[entry['schema']]}")
    model = getattr(module, entry["def"])
    document = json.loads((SCHEMAS / "examples" / entry["file"]).read_text(encoding="utf-8"))
    if entry["file"] in SCHEMA_ONLY:  # a conditional rule (if/then): only the schema enforces it
        return
    with pytest.raises(Exception):  # noqa: B017, PT011
        model.model_validate(document)
