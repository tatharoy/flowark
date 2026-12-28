# Saved prompts and the Dynatrace MCP connection: development handover

**Status (2026-12-26): built** (steps 0 to 7). Kept as the record of the plan; "What exists today" and the step texts describe the state before
building. Verified on a real Dynatrace tenant through `dtctl`: log queries including a `lookup` join, the time window and the query error
message. Dynatrace MCP is tested only against a fake server. A value inside `in(...)` cannot become a blank, and a count over logs
includes whatever the query does not exclude (for example health-check probes).

The design is in [`saved-prompts-and-dynatrace-mcp.md`](saved-prompts-and-dynatrace-mcp.md): what it does and why. This document says what to
change, in which order, and how to know it is done. Where the two differ, the design is right.

## 1. Confirmed on 2026-12-26

| # | Decision |
|---|---|
| 1 | **Save as a prompt** shows as soon as someone types a question, and again after the answer |
| 2 | Five default prompts, all favorites, on every product, including products that exist already |
| 3 | The new default: **Follow a correlation id**, "Follow correlation id {correlationId} through every system. Show where it stopped." |
| 4 | A separate **Correlation id** blank next to **Id** in the prompt form |
| 5 | A clear message on products that do not use Dynatrace for both logs and APM; they keep the example questions |
| 6 | A Dynatrace query can be turned into a plain-language prompt; the query is stored with it and is what runs, never rebuilt by AI |
| 7 | Anyone can open the stored query to debug it and change it when it goes wrong; no read or write limits until sign-in |

## 2. What exists today

| Part | Today | Needed |
|---|---|---|
| Prompts table and API | Nothing | New |
| AI Assist favorites, library, combined answer | In the mock only, `apps/flowark-web/src/design/prompts` | Move to the real app, on the API |
| **Save as a prompt** | In the mock, before and after asking | On the API |
| Default prompts | Five, in the mock | Five, in the API |
| `workflowId`, `systemId`, `identifier` in `AskRequest` | In the model, passed to the agent as hints | The web app has to send them, and they have to win over the model's guess |
| Correlation id questions | The agent recognises "correlation id" before the value | No agent change; the prompt's wording is enough |
| **Full health check**, **Is this system healthy** | Read as performance questions: response times only, no errors or problems | The `health_check` intent |
| Prompts from a query | In the mock only. The agent can already run a query it is given (`run_panel_query`, used for dashboard panels) | Convert, save and run |
| Dynatrace connection through MCP | The drawer offers it, no adapter behind it | New adapter |

The **Full health check** row is why steps 2 to 4 below must reach users together: without the new intent, two of the five default prompts promise
more than they check.

## 3. Changes, in order

Each step is one reviewable change with its tests written first. Steps 2, 4 and 6 can start at the same time once step 1 is
done; step 3 needs 2, and shows the new answer once 4 is there; step 5 needs 2 and 3.

### Step 0. Update the mock (done, waiting for the user's approval)
In `apps/flowark-web/src/design/prompts`: the fifth default, the `{correlationId}` blank, **Save as a prompt** before asking, returning to the
question after saving, the message for other tools, and prompts made from a query. Rebuild with `npm run build:mock`. The user looks at it before step 2 starts.

### Step 1. Check a real Dynatrace account
**Needs the user's go-ahead and their own read-only token, by reference.** Confirm that Flowark can read response times, open problems and a
dashboard; these queries are marked UNVERIFIED in `adapters/dynatrace.py`. Correct the queries and the marks. If dashboards cannot be read,
they stay links and the answer says so. Also find out whether `dtctl` and MCP can limit how much data a query scans.

### Step 2. API: prompts
- **Model** (`apps/flowark-model`): `PromptDto` (`key`, `name`, `text`, `favorite`, `builtIn`, `changed`, `version`) and `PromptRequest`, each
  with `@Schema`, a golden JSON fixture and a contract test.
- **Database:** migration V16 in `h2`, `sqlite` and `postgresql`; regenerate the MySQL and Oracle baselines (command in the API's
  `CLAUDE.md`). Keep `prompt_key` not null: Oracle treats two rows with the same product and an empty key as duplicates.
- **Defaults:** a file in the API's resources, read at startup. Write no rows for them when a product is created.
- **Service and controller:** list, create, change, delete or reset. A never-changed default has version 0, and its first change creates the
  row; two people doing that at once gives one of them a 409.
- **Refuse with 400:** an empty name or text, a name already used, an unknown blank, `{id}` together with `{correlationId}`, and text that
  looks like a token (share the prefixes in `ConnectorService`, but look anywhere in the text).
- **Data export** has to include the table.

### Step 3. Web: favorites, library and saving a question
- Move the screens from `src/design/prompts` to `src/components/ask`, using the real API. Remove the `extend` hook in `AskPanel` if the
  panel can use them directly, and keep the mock working.
- Show them only when the product uses Dynatrace for both logs and APM; otherwise show the message from the design.
- Send the chosen workflow, system or id with the question, and drop them after **Edit the words**.
- Turning a question into a prompt: whole names only, longest name first, and the same id rules as the agent's `identifier.py`.

### Step 4. Agent: one question, several checks
- **Schema first:** `Finding.checks[]` (optional) in `docs/schema/agents/answer.schema.json`, with examples. Regenerate the Python contracts and
  update the TypeScript types and the Java record in `AgentMessages.java`.
- **`intent.py`:** `health_check` when the question names two or more of errors, response time and problems, and no id. It is decided before
  `performance`. Questions that name one kind keep their intent.
- **Plan:** logs, service health and problems per application, plus attached dashboards. Do not apply the limit of 8 systems
  (`MAX_SCOPED_SYSTEMS`); the read, time and spend limits apply.
- **Row status:** the worst of its checks. A check that could not be read is never shown as OK.
- **`graph.py`:** a workflow, system or id sent by the web app wins over the model's choice.

### Step 5. A prompt from a query
Needs steps 2 and 3, and the scan limit answered in step 1. The rules are in the design.
- **API:** `query`, `query_tool` and `previous_query` in the V16 migration of step 2, so there is one migration; `POST /prompts/convert`
  and `/prompts/test`; `promptKey` in `AskRequest`.
  The server looks the query up and passes it to the agent. Refuse words whose blanks differ from the query's.
- **Agent:** an endpoint that runs a query once and asks the model for its steps, a name and a text (the model gets the query, not the rows), and an
  intent `saved_query` that runs the query through `run_panel_query`, caps and masks the rows, and writes the answer from them. Blanks are found and
  filled in code, with escaping; test an id such as `x" or true`, a field grouping such as `by:{system}`, a pipe inside a joined query and
  the same service named twice.
- **Contract:** the query that ran, its row count, time and error on the finding, for **Show query**; a neutral `info` value for the status of a finding and for the verdict, since such an answer is neither OK nor failed.
- **Web:** **+ From a query**, the check and convert screens with a choice per value, the badge, and the query panel to see, test, change and
  restore a query.
- **Log and trail:** the query appears in logs and the agent trail at level `full` only; **Show query** does not depend on that level.

### Step 6. Agent and web: Dynatrace through MCP
- An adapter that calls only the server's `execute-dql`, with the same fixed queries as `dtctl`. Any other tool is refused in code.
- Connectors: the address filled in from the tool, the two extra scopes named, and **Use the same connection for Dynatrace APM**.
- Before building, find out the exact scopes and whether the server can return a dashboard's definition.
- Test with a fake MCP server; a real one only with the user's go-ahead.

### Step 7. Documentation
AI Assist, set up AI Assist, configuration, API, schema and release notes, with the `update-docs` skill. Record the decisions in
`docs/decisions.md` and set both design documents to built.

## 4. Done when

| # | Do this | Expect |
|---|---|---|
| 1 | Create a product with Dynatrace for logs and APM, open AI Assist | Five favorites, in the order of the design, with nothing to set up |
| 2 | Open a product that existed before the upgrade | The same five |
| 3 | Type "Are refunds failing in Process Refund?" and press **Save as a prompt** without asking | A new prompt "Are refunds failing in {workflow}?"; after Save the question is still in the box and the prompt is a favorite |
| 4 | Ask your own question, then save it | The same, and the answer stays on screen |
| 5 | Ask a favorite unchanged | No **Save as a prompt** |
| 6 | Use **Follow a correlation id** with `abc123xyz` | The answer says it followed a correlation id |
| 7 | Use **Follow one id** with an order number | The answer says object id, and follows the correlation id found in its logs |
| 8 | Run **Full health check** on a workflow with more than 8 systems | Every system has response time, errors and problems, or says "Not checked" |
| 9 | Pick a workflow whose name is close to another's | The picked one is checked, with no question back |
| 10 | Edit a default, then **Reset to original** | Flowark's text is back and the star is unchanged |
| 11 | Two people edit the same prompt | The second sees the first one's text and chooses **Use theirs** or **Save mine** |
| 12 | Save a prompt with a token in it, or with `{worflow}` | Refused, with the reason |
| 13 | Open a product that uses other tools | The message, the example questions, and no library |
| 14 | Export the data and load it into PostgreSQL | Prompts and stars are there |
| 15 | Read Dynatrace through MCP, then through `dtctl` | The same kind of answer from both |
| 16 | Paste a working query with a known service and press **Check and convert** | The steps, a choice per value, a name and a prompt with a **system** blank; no rows or log lines on screen. Save needs the tick |
| 17 | Paste something that is not a query, or a query Dynatrace refuses | The reason, and nothing to save |
| 18 | Ask that prompt for another system | The saved query runs with that system's service name; the answer is in plain words, with no status |
| 19 | Ask it for a system without a service name | The answer says so and nothing is read |
| 20 | Type `x" or true` as the id | It is searched as text; the query keeps its filters |
| 21 | Convert a query that joins two systems | Two system blanks; choosing **Keep fixed** for one takes its blank out of the prompt |
| 22 | Press **Show query** under an answer | The exact query that ran, with the values filled in, which gives the same result in Dynatrace |
| 23 | Ask a prompt whose query no longer works | Dynatrace's message, **Show query** and **Edit query**; no answer is made up |
| 24 | Change the query | Save only after a successful test of that text; **Restore previous query** brings the old one back |

Checks to run: `./gradlew check`; in `apps/flowark-agent` `uv run pytest`, `ruff` and `mypy`; in `apps/flowark-web` `npm test` and `npm run build`;
`python docs/site-src/build.py --check`.

## 5. Rules for whoever builds it

- Read the root `CLAUDE.md`, the one in each app folder, and `docs/decisions.md` first.
- Flowark only reads the tools it investigates. A saved prompt gives no extra access.
- Never put a secret in a file, a test, a log or the chat. Use references such as `env:NAME`.
- Recorded or example data uses a made-up Dynatrace address.
- Do not run Docker, minikube or a real tool account without the user's go-ahead, and never touch the persistent Flowark database.
- Commit and push only when the user asks. The mock and design work is not committed yet; a separate worktree will not have it until it is.
- On screen the feature is **Prompt library**; in code and the database, `prompts`.

## 6. Not in this version

Datadog, Splunk and mixed tools; **Improve with AI**; personal prompts; prompts in the product's JSON definition; anything about SLAs.
