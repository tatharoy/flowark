"""Packages the onboarding prompts from their single source (common/rules, <prompt>/rules and <prompt>/examples).

Usage:
  python onboarding/build.py           write onboarding/dist/
  python onboarding/build.py --check   exit 1 if onboarding/dist/ is out of date

Outputs, per prompt (systems-discovery, workflows-discovery):
  dist/copilot/<prompt>.prompt.md                  one self-contained file: attach it in Copilot Chat on github.com,
                                                   or use it as a VS Code prompt file (agent mode)
  dist/claude/flowark-<prompt>/SKILL.md            Claude skill, with references/ (the rules) and examples/
  dist/index.json                                  the list the Flowark API serves (name, title, order, sizes...)
The rules in common/rules apply to every prompt; they are published as common-<name>.
Standard library only.
"""
import json
import pathlib
import shutil
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent
COMMON = ROOT / "common" / "rules"
# bytes (~28k tokens). The rules alone are ~65 KB; two full examples plus the summaries of the rest add ~35 KB.
# Fits the context of the Copilot and Claude models comfortably; attach the file rather than pasting it.
COPILOT_BUDGET = 110_000

PROMPTS = {
    "systems-discovery": {
        "order": 1,
        "run_after": None,
        "title": "Flowark systems discovery",
        "description": (
            "Discover a product's systems (applications, databases, messaging, storage, external APIs) and their "
            "platforms from its GitHub or Bitbucket repositories, and produce JSON that uploads into Flowark."
        ),
        "skill_description": (
            "Discover the systems and platforms of one product from its source repositories and produce Flowark "
            "upload JSON (platforms.json, systems.json) plus an evidence report. Use when onboarding a company or "
            "product into Flowark, or when asked to inventory the applications, databases, queues, cloud services "
            "and external APIs a product's repos use."
        ),
        "full_examples": ["01-spring-boot-eks-helm", "08-shared-physical-resources"],
    },
    "workflows-discovery": {
        "order": 2,
        "run_after": "systems-discovery",
        "title": "Flowark workflows discovery",
        "description": (
            "Discover a product's workflows (every entry point followed end to end through the calls that leave a "
            "system) from its GitHub or Bitbucket repositories, and produce JSON that uploads into Flowark."
        ),
        "skill_description": (
            "Discover the workflows of one product from its source repositories: every entry point (HTTP, gRPC, SOAP, "
            "messages, schedules, events, files, database triggers) traced end to end through the calls that leave a "
            "system, one workflow per entry point, and produce Flowark upload JSON (workflows.json) plus an entry "
            "registry and an evidence report. Use after systems discovery, when onboarding a product into Flowark."
        ),
        "full_examples": ["01-end-to-end-create-order", "10-shared-callee-no-duplicates"],
    },
}


def demote(markdown, levels=1):
    """Pushes every heading down so the rules nest under the packaged file's own headings."""
    out, fenced = [], False
    for line in markdown.splitlines():
        if line.startswith("```"):
            fenced = not fenced
        if not fenced and line.startswith("#"):
            line = "#" * levels + line
        out.append(line)
    return "\n".join(out).strip() + "\n"


def compact_json(path):
    text = path.read_text(encoding="utf-8")
    json.loads(text)  # fail the build on invalid JSON
    return text.strip()


def entry_text(entry):
    kind = entry.get("type", "http")
    if kind == "http":
        return f"{entry['system']} {entry.get('method', '')} {entry['endpoint']}"
    return f"{entry['system']} {kind} {entry['endpoint']}"


def summary(folder):
    if (folder / "expected-systems.json").exists():
        systems = json.loads((folder / "expected-systems.json").read_text(encoding="utf-8"))
        return ", ".join(f"`{s['name']}` ({s['type']}, {s['metadata'].get('kind')}, {s['platform']})"
                         for s in systems) or "no systems"
    flows = json.loads((folder / "expected-workflows.json").read_text(encoding="utf-8"))
    return "; ".join(f"`{w['name']}` from `{entry_text(w['entryPoint'])}` through " + ", ".join(w["systems"][1:])
                     for w in flows) or "no workflows"


def example_block(folder, full):
    parts = [f"### Example {folder.name}\n"]
    if full:
        parts.append(demote((folder / "input.md").read_text(encoding="utf-8"), 3))
        for path in sorted(folder.glob("expected-*.json")):
            label = path.name.removeprefix("expected-")
            parts.append(f"Expected `{label}`:\n\n```json\n{compact_json(path)}\n```\n")
    else:
        parts.append(f"Result: {summary(folder)}.\n")
    parts.append(demote((folder / "notes.md").read_text(encoding="utf-8"), 3))
    return "\n".join(parts)


def rule_files(src):
    """Common rules first (published as common-<name>), then the prompt's own: (published name, path)."""
    common = [(f"common-{p.name}", p) for p in sorted(COMMON.glob("*.md"))]
    return common + [(p.name, p) for p in sorted((src / "rules").glob("*.md"))]


def first_heading(path):
    for line in path.read_text(encoding="utf-8").splitlines():
        if line.startswith("#"):
            return line.lstrip("# ").strip()
    return path.stem


def build(dist):
    index = []
    for name, cfg in PROMPTS.items():
        src = ROOT / name
        rules = rule_files(src)
        examples = sorted(p for p in (src / "examples").iterdir() if p.is_dir())

        # Copilot: one self-contained file.
        body = [
            "---",
            "mode: agent",
            f"description: {cfg['description']}",
            "---",
            "",
            f"# {cfg['title']}",
            "",
            "<!-- Generated by onboarding/build.py from onboarding/" + name + "/. Do not edit by hand. -->",
            "",
            "Follow every rule below. Sections are numbered; other sections refer to them by name "
            "(for example `50-boundary-and-naming`, `common-00-golden-rules`).",
            "",
        ]
        for published, rule in rules:
            body.append(f"## {published.removesuffix('.md')}\n")
            body.append(demote(rule.read_text(encoding="utf-8"), 2))
        body.append("## Few-shot examples\n")
        body.append("Each example shows repository excerpts and the exact output expected. The first ones are "
                    "complete; the rest show only the result and the reasoning.\n")
        for folder in examples:
            body.append(example_block(folder, folder.name in cfg["full_examples"]))
        copilot = dist / "copilot" / f"{name}.prompt.md"
        copilot.parent.mkdir(parents=True, exist_ok=True)
        copilot.write_text("\n".join(body), encoding="utf-8", newline="\n")

        # Claude: SKILL.md plus references and examples.
        skill_dir = dist / "claude" / f"flowark-{name}"
        (skill_dir / "references").mkdir(parents=True, exist_ok=True)
        for published, rule in rules:
            shutil.copyfile(rule, skill_dir / "references" / published)
        for folder in examples:
            shutil.copytree(folder, skill_dir / "examples" / folder.name, dirs_exist_ok=True)
        protocol = (src / "rules" / "00-role-and-protocol.md").read_text(encoding="utf-8")
        reference_list = "\n".join(f"- `references/{published}`: {first_heading(rule)}" for published, rule in rules
                                   if published != "00-role-and-protocol.md")
        example_list = "\n".join(f"- `examples/{f.name}/`: {first_heading(f / 'input.md')}" for f in examples)
        must_read = " and ".join(f"`{e[:2]}`" for e in cfg["full_examples"])
        skill = f"""---
name: flowark-{name}
description: {cfg['skill_description']}
---

<!-- Generated by onboarding/build.py from onboarding/{name}/. Do not edit by hand. -->

{demote(protocol, 0)}
## Rules to load

Read these before Phase 2 and follow them exactly:

{reference_list}

## Few-shot examples

Each folder has `input.md` (repository excerpts), `context.json` (what Flowark already knows, where there is one),
the expected output files (`expected-*.json`) and `notes.md` (which rule decided what). Read the ones that match what
you meet; always read {must_read} before emitting the first output.

{example_list}
"""
        (skill_dir / "SKILL.md").write_text(skill, encoding="utf-8", newline="\n")
        size = copilot.stat().st_size
        index.append({
            "name": name, "title": cfg["title"], "description": cfg["description"], "order": cfg["order"],
            "runAfter": cfg["run_after"], "copilotFileName": f"{name}.prompt.md", "skillFileName": f"flowark-{name}.zip",
            "copilotBytes": size,
        })
        print(f"{name}: copilot {size:,} bytes, claude skill with {len(rules)} references and {len(examples)} examples")
        if size > COPILOT_BUDGET:
            raise SystemExit(f"{copilot} is {size:,} bytes, over the {COPILOT_BUDGET:,} budget")
    # what the API lists: the prompts in the order to run them (the API reads this file from the classpath)
    listing = json.dumps(sorted(index, key=lambda e: e["order"]), indent=2) + "\n"
    (dist / "index.json").write_text(listing, encoding="utf-8", newline="\n")


def tree(folder):
    return {p.relative_to(folder).as_posix(): p.read_bytes() for p in folder.rglob("*") if p.is_file()}


def main():
    dist = ROOT / "dist"
    if "--check" in sys.argv:
        with tempfile.TemporaryDirectory() as tmp:
            build(pathlib.Path(tmp))
            fresh, current = tree(pathlib.Path(tmp)), tree(dist) if dist.exists() else {}
            stale = sorted(set(fresh) ^ set(current) | {k for k in fresh if current.get(k) != fresh[k]})
        if stale:
            print("onboarding/dist is out of date; run python onboarding/build.py. Differences:", *stale, sep="\n  ")
            return 1
        print("onboarding/dist is up to date")
        return 0
    if dist.exists():
        shutil.rmtree(dist)
    build(dist)
    return 0


if __name__ == "__main__":
    sys.exit(main())
