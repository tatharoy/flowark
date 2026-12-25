"""Packages the onboarding prompt from its single source.

Usage:
  python onboarding/build.py           write onboarding/dist/
  python onboarding/build.py --check   exit 1 if onboarding/dist/ is out of date

There is one prompt, product-discovery: it finds a product's platforms, systems, workflows and log fields in one run
and writes one file, flowark-product.json. It is put together from parts:
  common/rules                      golden rules and repository access (published as common-<name>)
  product-discovery/rules           the role and phases (00) and the one output contract (90)
  systems-discovery/rules           part A, platforms and systems (published as systems-<name>)
  workflows-discovery/rules         part B, workflows (published as workflows-<name>)
The parts' own 00 protocol and output contract files are the stand-alone history of each part and are not published;
references to them and to the other rules are rewritten to the published names.

Outputs:
  dist/copilot/product-discovery.prompt.md         one self-contained file: attach it in Copilot Chat on github.com,
                                                   or use it as a VS Code prompt file (agent mode)
  dist/cursor/flowark-product-discovery.mdc        the same rules as a Cursor project rule (.cursor/rules/)
  dist/claude/flowark-product-discovery/SKILL.md   Claude skill, with references/ (the rules) and examples/
  dist/index.json                                  the list the Flowark API serves (name, title, order, sizes...)
Standard library only.
"""
import json
import pathlib
import re
import shutil
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent
COMMON = ROOT / "common" / "rules"
# bytes (~40k tokens). The rules of both parts are ~100 KB; one full example per part plus the summaries of the rest
# add the remainder. Fits the context of the Copilot, Cursor and Claude models; attach the file rather than pasting it.
COPILOT_BUDGET = 165_000

NAME = "product-discovery"
TITLE = "Flowark product discovery"
DESCRIPTION = (
    "Discover a whole product from its GitHub or Bitbucket repositories in one run: its platforms, its systems "
    "(applications, databases, messaging, storage, external APIs), its workflows (every entry point followed end to "
    "end) and its log fields, and produce one JSON file that loads into Flowark."
)
SKILL_DESCRIPTION = (
    "Discover one product from its source repositories and produce one Flowark product definition file "
    "(flowark-product.json: platforms, systems, workflows and log fields) plus an evidence report. Use when onboarding "
    "a company or product into Flowark, or when asked to inventory the applications, databases, queues, cloud "
    "services and external APIs a product's repos use and the flows between them."
)
# (folder, published prefix, the part's own files that the product prompt replaces)
PARTS = [
    ("systems-discovery", "systems", {"00-role-and-protocol.md", "70-output-contract.md"}),
    ("workflows-discovery", "workflows", {"00-role-and-protocol.md", "80-output-contract.md"}),
]
FULL_EXAMPLES = ["systems-01-spring-boot-eks-helm", "workflows-01-end-to-end-create-order"]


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


def example_block(folder, full, published):
    parts = [f"### Example {published}\n"]
    if full:
        parts.append(demote((folder / "input.md").read_text(encoding="utf-8"), 3))
        for path in sorted(folder.glob("expected-*.json")):
            label = path.name.removeprefix("expected-")
            parts.append(f"Expected `{label}`:\n\n```json\n{compact_json(path)}\n```\n")
    else:
        parts.append(f"Result: {summary(folder)}.\n")
    parts.append(demote((folder / "notes.md").read_text(encoding="utf-8"), 3))
    return "\n".join(parts)


def rule_files():
    """(published file name, path) in reading order: common, the protocol, part A, part B, the output contract."""
    own = sorted((ROOT / NAME / "rules").glob("*.md"))
    rules = [(f"common-{p.name}", p) for p in sorted(COMMON.glob("*.md"))]
    rules += [(p.name, p) for p in own if p.name.startswith("00-")]
    for folder, prefix, replaced in PARTS:
        rules += [(f"{prefix}-{p.name}", p) for p in sorted((ROOT / folder / "rules").glob("*.md"))
                  if p.name not in replaced]
    return rules + [(p.name, p) for p in own if not p.name.startswith("00-")]


def example_folders():
    """(published folder name, path): the examples of part A, then part B."""
    return [(f"{prefix}-{p.name}", p) for folder, prefix, _ in PARTS
            for p in sorted((ROOT / folder / "examples").iterdir()) if p.is_dir()]


def renames():
    """A part's rule name as its own text writes it -> the published name."""
    contract = next(p.stem for p in (ROOT / NAME / "rules").glob("9*.md"))
    table = {}
    for folder, prefix, replaced in PARTS:
        for p in (ROOT / folder / "rules").glob("*.md"):
            if p.name in replaced:
                if "output-contract" in p.name:
                    table[p.stem] = contract
            else:
                table[p.stem] = f"{prefix}-{p.stem}"
    return table


def rewriter():
    table = renames()
    pattern = re.compile(r"(?<![\w-])(" + "|".join(sorted(map(re.escape, table), key=len, reverse=True)) + r")(?![\w-])")
    return lambda text: pattern.sub(lambda m: table[m.group(1)], text)


def first_heading(path):
    for line in path.read_text(encoding="utf-8").splitlines():
        if line.startswith("#"):
            return line.lstrip("# ").strip()
    return path.stem


def rules_and_examples(fix, rules, examples):
    body = []
    for published, rule in rules:
        body.append(f"## {published.removesuffix('.md')}\n")
        body.append(demote(fix(rule.read_text(encoding="utf-8")), 2))
    body.append("## Few-shot examples\n")
    body.append("Each example shows repository excerpts and the exact output expected, as the arrays that go into "
                "`flowark-product.json` (`platforms`, `systems`, `workflows`) and the working notes (`resources-used`, "
                "`registry`). The first of each part is complete; the rest show only the result and the reasoning.\n")
    for published, folder in examples:
        body.append(fix(example_block(folder, published in FULL_EXAMPLES, published)))
    return body


def build(dist):
    fix = rewriter()
    rules = rule_files()
    examples = example_folders()
    source = "<!-- Generated by onboarding/build.py from onboarding/. Do not edit by hand. -->"
    intro = ("Follow every rule below. Sections are numbered; other sections refer to them by name "
             "(for example `systems-50-boundary-and-naming`, `common-00-golden-rules`).")
    shared = rules_and_examples(fix, rules, examples)

    # Copilot: one self-contained prompt file.
    copilot = dist / "copilot" / f"{NAME}.prompt.md"
    copilot.parent.mkdir(parents=True, exist_ok=True)
    copilot.write_text("\n".join(["---", "mode: agent", f"description: {DESCRIPTION}", "---", "", f"# {TITLE}", "",
                                  source, "", intro, ""] + shared), encoding="utf-8", newline="\n")

    # Cursor: the same text as a project rule the user calls by name (@flowark-product-discovery) in Agent mode.
    cursor = dist / "cursor" / f"flowark-{NAME}.mdc"
    cursor.parent.mkdir(parents=True, exist_ok=True)
    cursor.write_text("\n".join(["---", f"description: {DESCRIPTION}", "alwaysApply: false", "---", "", f"# {TITLE}", "",
                                 source, "", intro, ""] + shared), encoding="utf-8", newline="\n")

    # Claude: SKILL.md plus references and examples.
    skill_dir = dist / "claude" / f"flowark-{NAME}"
    (skill_dir / "references").mkdir(parents=True, exist_ok=True)
    for published, rule in rules:
        (skill_dir / "references" / published).write_text(fix(rule.read_text(encoding="utf-8")), encoding="utf-8", newline="\n")
    for published, folder in examples:
        target = skill_dir / "examples" / published
        shutil.copytree(folder, target, dirs_exist_ok=True)
        for text in target.glob("*.md"):
            text.write_text(fix(text.read_text(encoding="utf-8")), encoding="utf-8", newline="\n")
    protocol = fix((ROOT / NAME / "rules" / "00-role-and-protocol.md").read_text(encoding="utf-8"))
    reference_list = "\n".join(f"- `references/{published}`: {first_heading(rule)}" for published, rule in rules
                               if published != "00-role-and-protocol.md")
    example_list = "\n".join(f"- `examples/{published}/`: {first_heading(f / 'input.md')}" for published, f in examples)
    must_read = " and ".join(f"`{e}`" for e in FULL_EXAMPLES)
    skill = f"""---
name: flowark-{NAME}
description: {SKILL_DESCRIPTION}
---

{source}

{demote(protocol, 0)}
## Rules to load

Read these before Phase 2 and follow them exactly:

{reference_list}

## Few-shot examples

Each folder has `input.md` (repository excerpts), `context.json` (what Flowark already knows, where there is one),
the expected output (`expected-*.json`: the arrays that go into `flowark-product.json` and the working notes) and
`notes.md` (which rule decided what). Read the ones that match what you meet; always read {must_read} before emitting
the output.

{example_list}
"""
    (skill_dir / "SKILL.md").write_text(skill, encoding="utf-8", newline="\n")
    size, cursor_size = copilot.stat().st_size, cursor.stat().st_size
    print(f"{NAME}: copilot {size:,} bytes, cursor {cursor_size:,} bytes, "
          f"claude skill with {len(rules)} references and {len(examples)} examples")
    if size > COPILOT_BUDGET:
        raise SystemExit(f"{copilot} is {size:,} bytes, over the {COPILOT_BUDGET:,} budget")
    # what the API lists (the API reads this file from the classpath)
    index = [{
        "name": NAME, "title": TITLE, "description": DESCRIPTION, "order": 1, "runAfter": None,
        "copilotFileName": copilot.name, "skillFileName": f"flowark-{NAME}.zip", "copilotBytes": size,
        "cursorFileName": cursor.name, "cursorBytes": cursor_size,
    }]
    (dist / "index.json").write_text(json.dumps(index, indent=2) + "\n", encoding="utf-8", newline="\n")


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
