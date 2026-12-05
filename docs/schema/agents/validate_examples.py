"""Checks every fixture in examples/manifest.json against its schema (draft 2020-12).

Run: uv run --with jsonschema --with referencing python docs/schema/agents/validate_examples.py
"""
import json
import os
import sys

from jsonschema import Draft202012Validator
from referencing import Registry, Resource

HERE = os.path.dirname(os.path.abspath(__file__))
BASE = "https://flowark.dev/schema/agents/v1/"


def load(name):
    with open(os.path.join(HERE, name), encoding="utf-8") as handle:
        return json.load(handle)


schemas = {n: load(n) for n in os.listdir(HERE) if n.endswith(".schema.json")}
registry = Registry().with_resources(
    [(BASE + n, Resource.from_contents(s)) for n, s in schemas.items()])
manifest = load("examples/manifest.json")["fixtures"]
failures = 0
for entry in manifest:
    document = load("examples/" + entry["file"])
    validator = Draft202012Validator({"$ref": f"{BASE}{entry['schema']}#/$defs/{entry['def']}"}, registry=registry)
    errors = list(validator.iter_errors(document))
    if bool(errors) == entry["valid"]:
        failures += 1
        print("FAIL", entry["file"], [e.message for e in errors][:2])
Draft202012Validator.check_schema  # noqa: B018
for name, schema in schemas.items():
    Draft202012Validator.check_schema(schema)
print(len(manifest), "fixtures,", failures, "failures")
sys.exit(1 if failures else 0)
