"""Checks the workflows-discovery examples: schema, known systems, protocol vs target, one workflow per entry point.

Used by check.py; not run on its own.
"""
import json

PROTOCOL_TARGET = {
    "database": {"database_read", "database_write"},
    "cache": {"cache_read", "cache_write"},
    "storage": {"object_storage_read", "object_storage_write", "file_read", "file_write"},
}
MESSAGING = {"kafka", "sqs", "sns", "kinesis", "rabbitmq", "ibm_mq", "activemq", "jms", "service_bus", "event_hubs",
             "pubsub", "eventbridge", "event_grid", "nats", "pulsar", "mqtt"}
REGISTRY_CLASSES = {"edge", "inlined", "orphan", "skip"}
ID_KEYS = {"id", "systemIds", "fromSystemId", "toSystemId", "entrySystemId", "systemId"}


def entry_id(entry):
    """The registry id: <system> <type> [<METHOD>] <endpoint>."""
    kind = entry.get("type", "http")
    method = f" {entry['method']}" if kind == "http" and entry.get("method") else ""
    return f"{entry.get('system')} {kind}{method} {entry.get('endpoint')}"


def check_workflow_example(folder, workflow_validator, walk_keys, looks_secret):
    errors = []
    err = errors.append

    def load(name):
        return json.loads((folder / name).read_text(encoding="utf-8"))

    context = load("context.json")
    workflows = load("expected-workflows.json")
    registry = load("expected-registry.json")
    for f in ("input.md", "notes.md"):
        if not (folder / f).is_file():
            err(f"missing {f}")
    envs = set(context["environments"])
    types = {s["name"]: s["type"] for s in context["systems"]}

    names = [w.get("name", "").lower() for w in workflows]
    if len(names) != len(set(names)):
        err("workflow names are not unique (case-insensitive)")
    for w in workflows:
        label = f"workflow '{w.get('name')}'"
        for e in workflow_validator.iter_errors(w):
            err(f"{label}: schema: {'/'.join(map(str, e.absolute_path))} {e.message}")
        for path, key, value in walk_keys(w):
            if key in ID_KEYS:
                err(f"{label}: uses an id ({path}); items must use names")
            if isinstance(value, str) and looks_secret(value):
                err(f"{label}: looks like a secret at {path}")
        entry = w.get("entryPoint", {})
        if entry.get("type") is None:
            err(f"{label}: entryPoint.type must always be written")
        if (entry.get("type", "http") == "http") != ("method" in entry):
            err(f"{label}: method must be given for http entry points and only for them")
        listed = w.get("systems", [])
        if len(listed) != len(set(listed)):
            err(f"{label}: a system is listed twice")
        for name in listed:
            if name not in types:
                err(f"{label}: system '{name}' is not in the inventory")
        if entry.get("system") not in listed:
            err(f"{label}: the entry system is not in systems")
        seen = set()
        for c in w.get("connections", []):
            where = f"{label}: {c.get('from')} -> {c.get('to')} ({c.get('protocol')} {c.get('label')})"
            for end in (c.get("from"), c.get("to")):
                if end not in listed:
                    err(f"{where}: '{end}' is not in systems")
            key = (c.get("from"), c.get("to"), c.get("protocol"), c.get("label"))
            if key in seen:
                err(f"{where}: duplicate connection")
            seen.add(key)
            protocol = c.get("protocol")
            for kind, allowed in PROTOCOL_TARGET.items():
                if protocol in allowed and types.get(c.get("to")) != kind:
                    err(f"{where}: {protocol} must target a {kind} system, not a {types.get(c.get('to'))} one")
            if protocol in MESSAGING and "messaging" not in (types.get(c.get("to")), types.get(c.get("from"))):
                err(f"{where}: a messaging protocol needs a messaging system at one end")
            for env in c.get("environments", []):
                if env not in envs:
                    err(f"{where}: unknown environment '{env}'")
        recorded = w.get("metadata", {}).get("entryId")
        if not recorded:
            err(f"{label}: metadata.entryId is missing")
        elif recorded != entry_id(entry):
            err(f"{label}: metadata.entryId '{recorded}' does not match the entry point '{entry_id(entry)}'")

    # The registry: an edge or orphan entry has exactly one workflow; inlined and skipped entries have none.
    by_entry = {}
    for w in workflows:
        by_entry.setdefault(entry_id(w.get("entryPoint", {})), []).append(w["name"])
    ids = [r["id"] for r in registry]
    if len(ids) != len(set(ids)):
        err("the registry lists an entry twice")
    flow_names = {w["name"] for w in workflows}
    for row in registry:
        if row.get("class") not in REGISTRY_CLASSES:
            err(f"registry {row['id']}: class must be one of {sorted(REGISTRY_CLASSES)}")
            continue
        made = by_entry.get(row["id"], [])
        if row["class"] in ("edge", "orphan") and len(made) != 1:
            err(f"registry {row['id']}: a {row['class']} entry needs exactly one workflow, found {len(made)}")
        if row["class"] in ("inlined", "skip") and made:
            err(f"registry {row['id']}: a {row['class']} entry must not have its own workflow ({made})")
        if row["class"] == "inlined" and not row.get("inlinedIn"):
            err(f"registry {row['id']}: an inlined entry must say which workflows it is inlined in")
        for name in row.get("inlinedIn", []):
            if name not in flow_names:
                err(f"registry {row['id']}: inlinedIn names an unknown workflow '{name}'")
        if row["class"] == "skip" and not row.get("reason"):
            err(f"registry {row['id']}: a skipped entry needs a reason")
    for entry, flows in by_entry.items():
        if entry not in ids:
            err(f"workflow(s) {flows} start at '{entry}', which is not in the registry")
    return errors
