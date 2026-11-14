# Flowark onboarding prompts

These prompts let an AI assistant read a company's source repositories and produce the JSON you upload into Flowark,
so onboarding a product does not start with typing every system by hand.

| Prompt | What it produces | Status |
|---|---|---|
| `systems-discovery` | `platforms.json`, `systems.json`, `resources-used.json`, `discovery-report.md` | ready |
| `workflows-discovery` | `workflows.json`, `entry-registry.json`, `discovery-report.md` | ready |

**Get them from Flowark.** The Systems and Platforms pages have a **Discover with AI** card (systems and platforms
prompt), the Workflows page has one for workflows, and Setup step 1 has both. Each card offers:
- **Copy for Copilot** and **Download for Copilot** (the `.prompt.md` file)
- **Download Claude skill (.zip)**
- **Download context**: `flowark-context.json`, the product's own environments, tools, platforms, systems and
  workflows. Give it to the assistant at the start and it asks only what that file does not answer.

The API serves the same files (`GET /api/v1/onboarding/prompts`), built from this folder, so they always match the
Flowark version you run. They are also in `dist/` here.

**Run them in this order:** systems first (upload its output), then workflows. The workflows prompt only connects
systems that Flowark already knows.

The rules are written once: `common/rules/` holds what both prompts share, and each prompt has its own `rules/` and
`examples/`. `build.py` packages them for each assistant into `dist/`. **Do not edit `dist/` by hand.**

```
onboarding/
  common/rules/                  golden rules and repository access, shared (published as common-*)
  systems-discovery/rules/       the systems rules (00 protocol ... 80 exclusions)
  systems-discovery/examples/    few-shot examples: input excerpts, expected JSON, notes
  workflows-discovery/rules/     the workflows rules (00 protocol ... 80 output contract)
  workflows-discovery/examples/  few-shot examples: input excerpts, inventory, expected workflows and registry, notes
  build.py                       writes dist/ (python onboarding/build.py; --check to verify it is current)
  check.py                       validates the examples of both prompts (check_workflows.py for workflows)
  dist/copilot/<prompt>.prompt.md          GitHub Copilot (one file per prompt)
  dist/claude/flowark-<prompt>/            Claude skill (SKILL.md, references/, examples/)
```

## What the workflows prompt does

1. **Setup.** It takes the systems inventory (`systems.json` and `resources-used.json`, or a Flowark download),
   reuses the systems checkpoint's repos and answers, and asks only for the workflow naming style.
2. **Index.** It finds every entry point in every repo:
   - HTTP, gRPC, SOAP and GraphQL APIs
   - consumed topics and queues
   - schedules and batch jobs
   - cloud events, file drops, database triggers (CDC, outbox), manual jobs

   For each one it records who calls it from inside the product. **No workflow is built yet.**
3. **Classify.** Each entry point is:
   - `edge`: reachable from outside; it gets its own workflow
   - `inlined`: only called by other product systems; it appears inside its callers' workflows and gets none of its
     own
   - `orphan`: no caller found; it gets a workflow marked for review
   - `skip`

   Health, admin and technical endpoints are proposed for skipping in one question.
4. **Trace.** From each entry handler it follows the code to every call that **leaves a system**: databases,
   caches, brokers, storage, files, other services, other products. It continues into other product repos and
   through topics to the product's consumers, and stops at external systems. Calls inside a system are never output.
5. **Assemble, review, emit.** One workflow per entry point, never two:
   - a call already inside one workflow never becomes a second workflow when its own repo is scanned
   - the same table, topic or bucket may appear in many workflows

## What the systems prompt does

The assistant works through six phases:

1. **Setup.** It asks:
   - where the code is
   - which repository tools it has
   - the Flowark environments, tools and existing platforms
   - your log field names
   - your naming style
2. **Scoping.** It finds the product's repos by a name prefix, an app or APM id in a config file, a GitHub topic or
   team, an owner e-mail, or **your spreadsheet** (Excel or CSV). Then it asks you to confirm the list.
3. **Scan.** It reads about 10 repos per batch. After each batch it prints a checkpoint you can paste back later to
   resume.
4. **Resolve.**
   - It merges shared resources by **physical endpoint**: one system per database host, Kafka cluster, broker or
     storage account.
   - It classifies each system as internal or external. Other products' APIs are external, and their repos are
     never scanned.
5. **Review.** It asks the open questions.
6. **Emit.** It writes the files and tells you how to upload them.

Topics, tables, queues, buckets and URL paths are **not** systems. They go to `resources-used.json` for the
workflows prompt.

## Running it

You need read access to the repositories through one of the options below. The assistant only reads: it never pushes,
opens pull requests or changes settings.

### GitHub Copilot

- **In the browser (Copilot Chat on github.com).**
  - Put `dist/copilot/systems-discovery.prompt.md` in a repository you can open, for example the company's
    `.github` repo.
  - Open Copilot Chat, attach the file as context, and say: "Follow this prompt for product X".
  - Attaching works better than pasting. The file is about 100 KB (around 28k tokens).
  - Copilot on github.com can read the organisation's repos you have access to, and you can move from repo to repo
    in the same chat.
- **In VS Code (agent mode).**
  1. Copy the file to `.github/prompts/systems-discovery.prompt.md` in any workspace.
  2. Enable the **GitHub MCP server**: remote endpoint `https://api.githubcopilot.com/mcp/`, or the
     `github/github-mcp-server` container. A read-only token is enough.
  3. Run the prompt with `/systems-discovery`.
  4. Without the MCP server, clone the product's repos into the workspace folder instead.

### Claude

- **Claude Code.** Copy `dist/claude/flowark-systems-discovery/` to `~/.claude/skills/` (for you) or to
  `.claude/skills/` (for a repo). Then ask for it, for example: "discover the systems of product Orders in the acme
  org". For GitHub access, add the GitHub MCP server (`claude mcp add`), or work in a folder with the repos cloned.
- **claude.ai (browser).** Upload the skill folder as a skill and connect GitHub. The connector reads repositories
  you grant. Claude can also read an uploaded Excel or CSV repo list directly.

### Bitbucket

Copilot and Claude have no built-in Bitbucket integration. Use one of these:
- a Bitbucket MCP server your company approves, for Bitbucket Cloud or Data Center
- clone the confirmed repos into one folder and point the assistant at it (VS Code agent mode or Claude Code)

## Uploading workflows

1. Upload the systems first (below). Every system named in `workflows.json` must exist. **Do not** tick "create
   missing systems": a missing system means the inventory is incomplete. Run systems discovery for it instead.
2. Go to Workflows → Add: **Upload JSON**, paste `workflows.json`, then **Validate**, then **Dry run**, then
   **Apply** (merge).
3. Open a few workflows (Topology, then Investigate with a real identifier) to check them.

## Uploading systems into Flowark

1. The environments and tools named in the files must exist in your organization, and the product must use them.
2. **Shared platforms.** Go to Organizations → Platforms → **Upload JSON**, paste `platforms.json`, then
   **Validate**, then **Dry run**, then **Apply** (merge). Then, on the product's Platforms page, choose **Use an
   organization platform** for each one.
3. **Private platforms**, if you asked for any. Go to the product's Platforms page → Upload JSON and use
   `platforms-private.json`.
4. **Systems.** Go to the product's Systems page → **Upload JSON** and use `systems.json`. Validate, dry run, apply
   (merge).
5. Finish the fields listed under "Attributes to check" in the report, in **Attributes & Tools**, using a sample log.

Always use **merge** for onboarding. Sync deletes what is not in the file.

## Changing the prompt

1. Edit `systems-discovery/rules/*.md` or the examples. When you add a rule, add or extend an example that shows it.
2. Run `python onboarding/check.py`. It needs `pip install jsonschema`. Every example must pass:
   - the Flowark schema
   - names instead of ids
   - known tools and environments
   - one system per physical endpoint
   - no system named after a topic, table, queue or bucket
   - no secrets
3. Run `python onboarding/build.py`, then commit the rules, the examples and `dist/` together. Check that `dist/` is
   current with `python onboarding/build.py --check`.
