"""Checks the few-shot examples of both parts of the product discovery prompt against the Flowark product definition schema and the
discovery rules: one system per physical resource (systems), one workflow per entry point (workflows).

It also checks that what the prompt emits is a valid product definition document: the example in the output contract,
and the arrays of every example put together as flowark-product.json.

Usage: python onboarding/check.py
Needs the `jsonschema` package (pip install jsonschema). Exits 1 when any example breaks a rule.
"""
import json
import pathlib
import re
import sys

import jsonschema

from check_workflows import check_workflow_example

ROOT = pathlib.Path(__file__).resolve().parent
SCHEMA = ROOT.parent / "docs" / "schema" / "product-definition-v1.schema.json"
EXAMPLES = ROOT / "systems-discovery" / "examples"
WORKFLOW_EXAMPLES = ROOT / "workflows-discovery" / "examples"
CONTRACT = ROOT / "product-discovery" / "rules" / "90-output-contract.md"
DOCUMENT_KEYS = ["version", "product", "attributes", "platforms", "systems", "workflows"]

SYSTEM_TYPES = {"application", "gateway", "integration", "database", "cache", "messaging", "storage", "other"}
DETAILS = {"table", "schema", "database", "collection", "topic", "consumer_group", "queue", "exchange", "subscription",
           "stream", "bucket", "container", "path", "endpoint", "rpc", "cache_key"}
ACCESS = {"read", "write", "read_write", "produce", "consume", "call"}
ID_KEYS = {"id", "platformId", "toolId", "environmentId", "defaultToolId"}
SECRET = re.compile(r"(password|passwd|secret|token|AccountKey|SharedAccessKey|apikey|api_key)\s*[=:]", re.I)
CREDENTIAL_URL = re.compile(r"://[^/@\s]+:[^/@\s]+@")


def validator(defs, name):
    schema = {"$schema": "https://json-schema.org/draft/2020-12/schema", "$defs": defs, "$ref": f"#/$defs/{name}"}
    return jsonschema.Draft202012Validator(schema, format_checker=jsonschema.FormatChecker())


def walk_keys(value, path=""):
    if isinstance(value, dict):
        for k, v in value.items():
            yield f"{path}.{k}", k, v
            yield from walk_keys(v, f"{path}.{k}")
    elif isinstance(value, list):
        for i, v in enumerate(value):
            yield from walk_keys(v, f"{path}[{i}]")


def check_example(folder, platform_validator, system_validator):
    errors = []
    err = errors.append
    load = lambda name: json.loads((folder / name).read_text(encoding="utf-8"))
    context = load("context.json")
    platforms = load("expected-platforms.json")
    systems = load("expected-systems.json")
    used = load("expected-resources-used.json")
    for f in ("input.md", "notes.md"):
        if not (folder / f).is_file():
            err(f"missing {f}")

    envs = set(context["environments"])
    tools = {t["name"] for t in context["tools"]}
    existing = set(context.get("existingPlatforms", []))
    known = set(context.get("knownSystems", []))

    for kind, items in (("platform", platforms), ("system", systems)):
        for item in items:
            label = f"{kind} '{item.get('name')}'"
            for e in (platform_validator if kind == "platform" else system_validator).iter_errors(item):
                err(f"{label}: schema: {'/'.join(map(str, e.absolute_path))} {e.message}")
            for path, key, value in walk_keys(item):
                if key in ID_KEYS:
                    err(f"{label}: uses an id ({path}); items must use names")
                if isinstance(value, str) and (SECRET.search(value) or CREDENTIAL_URL.search(value)):
                    err(f"{label}: looks like a secret at {path}")
            for entry in item.get("attributes") or []:
                if "tool" in entry and entry["tool"] not in tools:
                    err(f"{label}: unknown tool '{entry['tool']}'")
                for field in entry.get("fields", []):
                    if "environment" in field and field["environment"] not in envs:
                        err(f"{label}: unknown environment '{field['environment']}' on field {field['name']}")
            for env in item.get("environments", []):
                if env not in envs:
                    err(f"{label}: unknown environment '{env}'")
            for env in (item.get("metadata") or {}).get("endpoints", {}):
                if env not in envs:
                    err(f"{label}: endpoints use unknown environment '{env}'")

    names = [p["name"] for p in platforms]
    if len(names) != len(set(names)):
        err("platform names are not unique")
    for p in platforms:
        if p["name"] in existing:
            err(f"platform '{p['name']}' already exists in Flowark and must not be emitted again")
        if p.get("type") == "other" and not (p.get("metadata") or {}).get("technology"):
            err(f"platform '{p['name']}' has type other but no metadata.technology")
    platform_names = set(names) | existing

    system_names = [s["name"].lower() for s in systems]
    if len(system_names) != len(set(system_names)):
        err("system names are not unique (case-insensitive)")
    endpoint_owner = {}
    for s in systems:
        label = f"system '{s['name']}'"
        meta = s.get("metadata") or {}
        if s["type"] not in SYSTEM_TYPES:
            err(f"{label}: type '{s['type']}' is not one of {sorted(SYSTEM_TYPES)}")
        if s["platform"] not in platform_names:
            err(f"{label}: platform '{s['platform']}' is neither emitted nor existing")
        for key in ("owner", "kind", "boundary"):
            if key not in meta:
                err(f"{label}: metadata.{key} is required")
        if meta.get("boundary") not in ("internal", "external"):
            err(f"{label}: metadata.boundary must be internal or external")
        if meta.get("boundary") == "external" and "externalInfo" not in meta:
            err(f"{label}: external systems need metadata.externalInfo")
        for env, endpoint in meta.get("endpoints", {}).items():
            other = endpoint_owner.get(endpoint)
            if other and other != s["name"]:
                err(f"{label}: endpoint {endpoint} is also used by '{other}'; one system per physical resource")
            endpoint_owner[endpoint] = s["name"]

    all_systems = {s["name"] for s in systems} | known
    detail_names = set()
    for u in used:
        label = f"resources-used {u.get('application')} -> {u.get('resource')}"
        for key in ("application", "resource"):
            if u.get(key) not in all_systems:
                err(f"{label}: {key} '{u.get(key)}' is not a system")
        if u.get("detail") not in DETAILS:
            err(f"{label}: detail '{u.get('detail')}' is not one of the allowed values")
        if u.get("access") not in ACCESS:
            err(f"{label}: access '{u.get('access')}' is not one of the allowed values")
        for env in u.get("environments", []):
            if env not in envs:
                err(f"{label}: unknown environment '{env}'")
        detail_names.add(u.get("name", "").lower())
    for s in systems:
        if s["name"].lower() in detail_names:
            err(f"system '{s['name']}' is named after a topic, table, queue, bucket or path")
    return errors


def looks_secret(value):
    return bool(SECRET.search(value) or CREDENTIAL_URL.search(value))


def check_documents(schema):
    """The one file the prompt emits: the contract's own example, and each example's arrays as a document."""
    validate = jsonschema.Draft202012Validator(schema, format_checker=jsonschema.FormatChecker())
    documents = {}
    contract = CONTRACT.read_text(encoding="utf-8")
    first = contract.index("```json") + len("```json")
    documents["90-output-contract example"] = json.loads(contract[first:contract.index("```", first)])
    for folder in sorted(p for p in EXAMPLES.iterdir() if p.is_dir()):
        load = lambda name: json.loads((folder / name).read_text(encoding="utf-8"))
        documents[f"systems {folder.name}"] = {"version": "flowark/v1", "product": "Example",
                                               "platforms": load("expected-platforms.json"),
                                               "systems": load("expected-systems.json")}
    for folder in sorted(p for p in WORKFLOW_EXAMPLES.iterdir() if p.is_dir()):
        workflows = json.loads((folder / "expected-workflows.json").read_text(encoding="utf-8"))
        documents[f"workflows {folder.name}"] = {"version": "flowark/v1", "product": "Example", "workflows": workflows}
    failed = 0
    print("flowark-product.json (the whole document)")
    for name, document in documents.items():
        errors = [f"{'/'.join(map(str, e.absolute_path))} {e.message}" for e in validate.iter_errors(document)]
        errors += [f"top-level key '{k}' is not one the prompt may write" for k in document if k not in DOCUMENT_KEYS]
        print(f"{'FAIL' if errors else 'ok  '} {name}")
        for e in errors[:5]:
            print(f"     - {e}")
        failed += bool(errors)
    print(f"{len(documents) - failed}/{len(documents)} documents pass")
    return failed


def run(title, folders, check):
    failed = 0
    print(title)
    for folder in folders:
        errors = check(folder)
        print(f"{'FAIL' if errors else 'ok  '} {folder.name}")
        for e in errors:
            print(f"     - {e}")
        failed += bool(errors)
    print(f"{len(folders) - failed}/{len(folders)} examples pass")
    return failed


def main():
    schema = json.loads(SCHEMA.read_text(encoding="utf-8"))
    defs = schema["$defs"]
    platform_validator, system_validator = validator(defs, "platform"), validator(defs, "system")
    workflow_validator = validator(defs, "workflow")
    failed = run("systems-discovery", sorted(p for p in EXAMPLES.iterdir() if p.is_dir()),
                 lambda f: check_example(f, platform_validator, system_validator))
    failed += run("workflows-discovery", sorted(p for p in WORKFLOW_EXAMPLES.iterdir() if p.is_dir()),
                  lambda f: check_workflow_example(f, workflow_validator, walk_keys, looks_secret))
    failed += check_documents(schema)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
