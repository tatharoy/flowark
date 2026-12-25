# Flowark onboarding prompt

This prompt lets an AI assistant read a company's source repositories and write the whole product as one JSON file
you load into Flowark, so onboarding a product does not start with typing every system by hand.

| Prompt | What it produces |
|---|---|
| `product-discovery` | `flowark-product.json` (platforms, systems, workflows and the log fields it finds) and `discovery-report.md` |

**Get it from Flowark.** Setup step 1, **Set up with AI**, offers it for three assistants:
- **GitHub Copilot**: Copy prompt, or Download prompt file (the `.prompt.md` file)
- **Claude Code**: Download Claude skill (.zip)
- **Cursor**: Download Cursor rule (the `.mdc` file), or Copy rule
- **Download context**: `flowark-context.json`, the product's own environments, tools, platforms, systems and
  workflows. Give it to the assistant at the start and it asks only what that file does not answer.

The same step loads the result: upload or paste `flowark-product.json`, then **Validate**, **Dry run**, **Apply**.

The API serves the same files (`GET /api/v1/onboarding/prompts`), built from this folder, so they always match the
Flowark version you run. They are also in `dist/` here.

**One run, two parts.** Part A finds the platforms and systems; part B finds the workflows on those systems. They
were two prompts once (run one, upload, run the other, upload on three pages); now the assistant does both and writes
one file. Environments and tools are not discovered: they belong to the organization and are set up in Flowark.

The rules are written once and put together by `build.py` into `dist/`. **Do not edit `dist/` by hand.**

```
onboarding/
  common/rules/                  golden rules and repository access (published as common-*)
  product-discovery/rules/       the role and the phases of the one run (00) and the one output contract (90)
  systems-discovery/rules/       part A: the platform and system rules (published as systems-*)
  systems-discovery/examples/    part A few-shot examples: input excerpts, expected JSON, notes
  workflows-discovery/rules/     part B: the workflow rules (published as workflows-*)
  workflows-discovery/examples/  part B few-shot examples: input excerpts, inventory, expected workflows and registry, notes
  build.py                       writes dist/ (python onboarding/build.py; --check to verify it is current)
  check.py                       validates the examples and the whole document (check_workflows.py for workflows)
  dist/copilot/product-discovery.prompt.md       GitHub Copilot (one file)
  dist/cursor/flowark-product-discovery.mdc      Cursor project rule (one file)
  dist/claude/flowark-product-discovery/         Claude skill (SKILL.md, references/, examples/)
```

Each part folder still holds its own `00-role-and-protocol.md` and output contract from when it ran alone. They are
not published: `product-discovery/rules` replaces them, and `build.py` rewrites every reference to a rule to its
published name.

## Part B: what it does for workflows

1. **Setup.** It works on the systems confirmed in part A (and those already in Flowark), with the same
   repositories and answers; nothing is asked twice.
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

## Part A: what it does for platforms and systems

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
6. Part B follows, on these systems.

Topics, tables, queues, buckets and URL paths are **not** systems. They are working notes for part B, where they
become the labels of the calls in a workflow.

## Running it

You need read access to the repositories through one of the options below. The assistant only reads: it never pushes,
opens pull requests or changes settings. The single file is about 150 KB (around 40k tokens): attach it, do not paste it.

### GitHub Copilot

- **In the browser (Copilot Chat on github.com).** Open Copilot Chat, attach `product-discovery.prompt.md` and
  `flowark-context.json` as context, and say: "Follow this prompt for product X". Copilot on github.com reads the
  organisation's repos you have access to, and you can move from repo to repo in the same chat.
- **In VS Code (agent mode).**
  1. Copy the file to `.github/prompts/product-discovery.prompt.md` in any workspace.
  2. Enable the **GitHub MCP server**: remote endpoint `https://api.githubcopilot.com/mcp/`, or the
     `github/github-mcp-server` container. A read-only token is enough.
  3. Run the prompt with `/product-discovery`.
  4. Without the MCP server, clone the product's repos into the workspace folder instead.

### Claude Code

Copy `dist/claude/flowark-product-discovery/` (or unzip the download) to `~/.claude/skills/` (for you) or to
`.claude/skills/` (for a repo). Then ask for it, for example: "discover product Orders in the acme org". For GitHub
access, add the GitHub MCP server (`claude mcp add`), or work in a folder with the repos cloned.

### Cursor

Save the rule as `.cursor/rules/flowark-product-discovery.mdc` in the folder that holds the cloned repositories (or
add the GitHub MCP server under Settings, MCP). In the Agent chat, type `@flowark-product-discovery` and say
"discover product Orders". The rule is not applied on its own (`alwaysApply: false`).

### Bitbucket

No assistant has a built-in Bitbucket integration. Use one of these:
- a Bitbucket MCP server your company approves, for Bitbucket Cloud or Data Center
- clone the confirmed repos into one folder and point the assistant at it

## Loading the result into Flowark

1. The environments and tools named in the file must exist in your organization, and the product must use them.
2. Open the product → **Setup** → step 1 **Set up with AI** → "Bring the result back". Upload or paste
   `flowark-product.json`, then **Validate**, then **Dry run**, then **Apply** (merge). It is one transaction.
3. Open a few workflows (Topology, then Investigate with a real identifier) to check them.
4. Finish the fields listed under "Log fields to check" in the report, in **Attributes & Tools**, using a sample log.

Platforms in the file become the product's own. A platform shared by several products is created once under
Organizations → Platforms and referred to by name. Anything can also be added or corrected by hand on the Platforms,
Systems and Workflows pages (form or Upload JSON).

Always use **merge** for onboarding. Sync deletes what is not in the file.

## Changing the prompt

1. Edit the rules (`product-discovery/rules`, `systems-discovery/rules`, `workflows-discovery/rules`) or the examples.
   When you add a rule, add or extend an example that shows it.
2. Run `python onboarding/check.py`. It needs `pip install jsonschema`. Every example must pass:
   - the Flowark schema, per item and as a whole `flowark-product.json`
   - names instead of ids
   - known tools and environments
   - one system per physical endpoint
   - no system named after a topic, table, queue or bucket
   - no secrets
3. Run `python onboarding/build.py`, then commit the rules, the examples and `dist/` together. Check that `dist/` is
   current with `python onboarding/build.py --check`. The build fails when the Copilot file passes 165 KB.
