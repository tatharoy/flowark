"""Generates the Pydantic models of the agent contracts from docs/schema/agents/*.schema.json.

Usage: uv run python scripts/generate_contracts.py [output_dir]
Default output is src/flowark_agent/contracts (committed). tests/test_contracts.py regenerates into a
temp dir and fails when the committed code differs.
"""

from __future__ import annotations

import json
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCHEMAS = ROOT.parents[1] / "docs" / "schema" / "agents"
DEFAULT_OUT = ROOT / "src" / "flowark_agent" / "contracts"


def generate(out: Path) -> None:
    # Generate inside the project so ruff-format uses the project's line length wherever `out` is.
    staging_root = ROOT / "build"
    staging_root.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(dir=staging_root) as tmp:
        source = Path(tmp) / "schemas"  # fixed name: the generated __init__ header mentions it
        source.mkdir()
        for schema in SCHEMAS.glob("*.schema.json"):
            # A top-level title/description makes the generator emit a useless root model, and a title equal to a
            # definition name (RunRequest, LogEntry) shadows that definition. Only the staged copy is changed.
            document = json.loads(schema.read_text(encoding="utf-8"))
            document.pop("title", None)
            document.pop("description", None)
            (source / schema.name).write_text(json.dumps(document, indent=2), encoding="utf-8")
        staged = Path(tmp) / "out"
        _run(source, staged)
        if out.exists():
            shutil.rmtree(out)
        shutil.copytree(staged, out, ignore=shutil.ignore_patterns(".ruff_cache"))


def _run(source: Path, out: Path) -> None:
    cmd = [
        sys.executable,
        "-m",
        "datamodel_code_generator",
        "--input",
        str(source),
        "--input-file-type",
        "jsonschema",
        "--output",
        str(out),
        "--output-model-type",
        "pydantic_v2.BaseModel",
        "--target-python-version",
        "3.12",
        "--use-standard-collections",
        "--use-union-operator",
        "--disable-timestamp",
        "--use-annotated",
        "--field-constraints",
        "--formatters",
        "ruff-format",
        "--use-schema-description",
    ]
    subprocess.run(cmd, check=True, cwd=ROOT)  # noqa: S603


if __name__ == "__main__":
    generate(Path(sys.argv[1]) if len(sys.argv) > 1 else DEFAULT_OUT)
