# Saved prompts and the Dynatrace MCP connection: design

**Status (2026-12-26): built** (web, API, agent). Verified on a real Dynatrace tenant through `dtctl`: log queries including a `lookup` join,
the time window and the query error message. Limitations: Dynatrace MCP is tested only against a fake server; a value inside `in(...)`
cannot become a blank; a count over logs includes whatever the query does not exclude (for example health-check probes), so read the
steps. Screens: `docs/wireframes/flowark-saved-prompts.html`
(rebuild with `python docs/wireframes/src/build-mocks.py`). They were agreed on 2026-12-26 and are clickable in the app mock, `docs/wireframes/flowark-app-mock.html`.

**The additions marked New** below were agreed on 2026-12-26 too, and are in the mock. What to change and in which order is in
[`saved-prompts-development.md`](saved-prompts-development.md).

## What it is for

People ask AI Assist the same things again and again. A saved prompt keeps the question, with a blank for the part that changes:

> Check every system in {workflow}: response times, error logs and open problems.

1. **Favorites** on the AI Assist screen, in place of the fixed example questions. Pick one, choose the workflow or system, ask.
2. **A prompt library** where people add, edit, star, search and delete prompts.
3. **One question, several checks**: response times, error logs, open problems and attached dashboards in one answer.
4. **Dynatrace through `dtctl` or its MCP server**, chosen per connection.

## Decisions

| Topic | Decision |
|---|---|
| First version | Products that use Dynatrace for both logs and APM. Datadog, Splunk and combinations come later; until then those products keep today's AI Assist with its example questions. |
| Who sees and edits | One library per product. Everyone who opens the product sees, edits and stars the same prompts, because Flowark has no sign-in yet. |
| Storage | Flowark's own database, through the API. Not the browser. |
| Name | **Prompt library** on screen, and `prompts` in the database and the API. |
| Where it opens | **Prompt library** on the AI Assist screen opens a drawer. No new item in the left menu. |
| Connection | `dtctl` **or** MCP per connection, never both. AI Assist needs one of them to work. |
| SLAs | Nothing special. Flowark stores no SLA and has no SLA dashboard type. An SLA dashboard is attached to a system or workflow like any other, and a prompt may ask about it. |
| Default prompts (**New**) | Five ship with Flowark and are favorites from the start, on every product: new ones, and existing ones after the upgrade. |
| Saving a question (**New**) | Any question typed in AI Assist can be saved to the library, before or after asking it. |
| From a query (**New**) | Someone who knows Dynatrace pastes a query; Flowark checks it and turns it into a prompt in plain language with blanks. Others use the prompt without having to read the query, and never see its rows. |
| Native query (**New**) | Flowark stores it with the prompt and always runs it. It is not rebuilt by AI from the sentence: a joined query holds facts the sentence does not. Anyone can open it to debug, and fix it. |
| Other tools (**New**) | A product without Dynatrace for logs and APM sees a clear message above the example questions, not a small line below them. |
| Nothing attached | The prompt still runs. The answer says what it could not check and suggests attaching a dashboard. |

## Prompts

**Blanks.** A prompt may have none. The chosen value is never saved.

| Blank | In the question box |
|---|---|
| `{workflow}`, `{system}` | A list of the product's workflows or systems |
| `{id}` | A box for any id: an order, a payment, a customer |
| `{correlationId}` (**New**) | A box for the id that follows one request through the systems |

A prompt has `{id}` or `{correlationId}`, not both, because a question follows one id. Any other word in braces is refused with the list of
blanks, so a typing mistake does not reach the AI.

**Default prompts.** They ship with the API as a file, so nothing has to be created when a product is set up and a release can improve them.
Editing one saves the product's own version, with **Reset to original**, which keeps the star. A default cannot be deleted, only unstarred.

| # | Name | Text | Starred |
|---|---|---|---|
| 1 | Full health check | Check every system in {workflow}: response times, error logs and open problems. | yes |
| 2 | What failed | What failed in {workflow}, and in which system did it start? | yes |
| 3 | Is this system healthy | Is {system} healthy? Check response time, error logs and open problems. | yes |
| 4 | Follow one id | What happened to {id}? Show where it stopped. | yes |
| 5 | Follow a correlation id (**New**) | Follow correlation id {correlationId} through every system. Show where it stopped. | yes |

Prompts 4 and 5 are both needed because Flowark searches different log fields for them. The words "correlation id" in the text decide it:
without them, an id with no telling shape, such as `abc123xyz`, is searched as an order or payment number.

## Saving a question (**New**)

**Save as a prompt** is a link under the question box:

```text
 [ Are refunds failing in Process Refund?                          ] [ Ask ]
 Save as a prompt
```

It opens the library drawer on **New prompt**, filled in from the question:

```text
 New prompt                                                             x
 Name    [                                        ]   <- the cursor is here
 Prompt  [ Are refunds failing in {workflow}?     ]
         Add a blank: [Workflow] [System] [Id] [Correlation id]
         How it will look: Are refunds failing in (workflow)?
 [x] Show in favorites
 [Try it]                                    [Cancel] [Save]
```

- **When it shows:** as soon as the box has the person's own words, and again after the answer. Not while a question is running or
  Flowark is asking something back, and not for a library prompt used unchanged.
- **What is filled in:** a workflow name, a system name or an id from the question becomes a blank. Only whole names count, so a system
  called "Order" does not match "reorder". An id becomes `{correlationId}` when the question calls it a correlation, request or trace id,
  or when it has that shape; otherwise `{id}`. Everything can be changed before saving.
- **After Save or Cancel:** the drawer closes and the question, and its answer if there is one, are still there. Save shows
  "Saved to the prompt library".
- **What is saved:** the words only. Not the answer, the environment, the time range or the replies to Flowark's own questions.

## A prompt from a Dynatrace query (**New**)

Someone who knows Dynatrace has a query that answers a question others also have. Flowark turns it into an ordinary prompt.

**1. Paste.** **+ From a query** in the library:

```text
 New prompt from a query                                                x
 Tool   Dynatrace
 Query  [ fetch logs                                                  ]
        [ | filter service.name == "product-api" and loglevel == "ERROR" ]
        [ | summarize count(), by:{exception.type}                    ]
                                            [Cancel] [Check and convert]
```

**2. Check and convert.** Flowark runs the query once over the last hour. It says that the query works, or what Dynatrace answered when it does
not. It never shows rows or log lines. Then the AI explains the steps and writes a name and a prompt. Real queries join several systems
and use functions, so the person decides about each value and confirms the explanation:

```text
 The query works. This is what it does:
  1. Reads logs of order-gateway
  2. Matches them with the logs of product-api, by correlationId
  3. Keeps only the ones without a match

 Values in the query         When someone asks
  order-gateway              [Choose a system v]
  product-api                [Choose a system v]
  INFO                       [Keep fixed v]

 Name    [ Requests that never arrived                              ]
 Prompt  [ Which requests went through {system} but never reached {system2}? ]
 [x] Show in favorites
 [ ] I checked that this describes the query correctly
 [Edit query] [Convert again]                        [Cancel] [Save]
```

**Save** needs the last tick, because the AI can describe a complicated query wrongly and only its author can tell.

**3. Use.** It is a prompt like any other, in favorites and in the library, where a **From a query** badge marks it. The answer is in plain words
("Product API: mostly timeouts, 14 of 17 errors") with the usual links. It has no green or red status, because Flowark cannot know which
result is good.

**4. See the query.** **Show query** under the answer, and in the prompt's edit form, opens a side panel with the exact query that ran, the chosen
values filled in, how long it took and the number of rows, but no rows:

```text
 Query behind "Most common errors"                                      x
 Dynatrace, ran in 0.8 s, 3 rows
 fetch logs
 | filter service.name == "product-api" and loglevel == "ERROR"
 | summarize count(), by:{exception.type}
 [Copy] [Open in Dynatrace]                                 [Edit query]
```

**5. Fix it.** When the saved query fails, the answer shows Dynatrace's own message with **Show query** and **Edit query**. Flowark does not guess an
answer or run something else.

```text
 Edit query                                                             x
 [ the query, with its blanks                                       ]
 Test with [Product API v]                                  [Run test]
 Works, 3 rows
 Do these words still fit?  (o) Yes  ( ) Suggest new words
 [Restore previous query]                            [Cancel] [Save]
```

**Save** needs a successful test of what is in the box. A test that finds nothing says so, because the query may still be wrong. The query before the change is kept, and **Restore previous query** puts it back in the box, to
test and save. A change applies to everyone on the product. Limiting who may see or change queries comes with sign-in.

| Rule | Why |
|---|---|
| The query is saved behind the prompt and is what runs | From the sentence alone the AI would have to guess the filters again, and could answer differently each time |
| The AI reads the query to describe it, and never writes or changes one | "Agents never write vendor queries" (`ai-agents.md`) stays true |
| Blanks are found in code: a service name Flowark knows becomes `{system}`, a correlation id field `{correlationId}`, another id field `{id}` | The AI cannot get them wrong. A service Flowark does not know stays fixed, and the screen says so |
| The words have the same blanks as the query | Otherwise the choice made when asking has nowhere to go |
| Changing the words does not change what is checked | The form says so. **Edit query** changes the query, with a value to test each blank |
| Up to three systems: `{system}`, `{system2}`, `{system3}` | A joined query names more than one. The same value used twice is one blank |
| In a query a blank is always in quotes, `"{system}"` | Dynatrace uses braces itself: `by:{system}` groups by a field and must stay as it is |
| `{system}` is replaced by the service name set for the system in Attributes & Tools | Without one, the answer says which system has none, and nothing is read |
| Values are inserted as escaped text | An id someone types can never become part of the query |
| Only queries that start with `fetch` or `timeseries` | Reads only |
| The time range comes from AI Assist | A query with its own time keeps it, and the form says so |
| At most 50 rows reach the AI, after masking | The person sees only the answer |
| **Edit the words** when asking makes it an ordinary question | The hidden query no longer matches the words |

No `{workflow}` blank in a query for now: a workflow is several services.

**Other tools, later.** The tool is saved with the query. Flowark can then translate the query for Datadog or Splunk **once**, test it, and
save it next to the original, so the same prompt works for a product on another tool. It does not translate on every question. That will be
a query written by AI, so it needs its own decision.

## Products with other tools (**New**)

Above the example questions, in place of the line "Saved prompts work with Dynatrace for now.":

> **Saved prompts need Dynatrace for logs and APM.** This product uses other tools. You can still ask in your own words.
> [Attributes & Tools]

These products do not see favorites, the library or **Save as a prompt** in the first version.

## Storage and API

**Table `prompts`** (next migration, in every database folder, and in Data export):

| Column | Notes |
|---|---|
| `id`, `product_id` | Deleted with the product |
| `prompt_key` | The default's key (`full-health-check`), or a generated one for people's own prompts. Never empty; unique per product |
| `name` | Up to 80 characters, unique per product whatever the capitals. Empty when a default's name was not changed |
| `text` | Up to 2,000 characters, the limit a question has today. Empty when a default's text was not changed |
| `query`, `query_tool` (**New**) | The query behind the prompt, with its blanks, and the tool it is for. Empty for ordinary prompts |
| `previous_query` (**New**) | The query before its last change, for **Restore previous query** |
| `is_favorite` | Shared by everyone on the product |
| `version` | For the "someone else changed this" check |
| `created_at`, `updated_at` | |

A default has a row only after someone changes or unstars it.

**API** (additive, under `/api/v1/products/{productId}`)

| Method | Path | Purpose |
|---|---|---|
| GET | `/prompts` | Defaults and saved prompts together, favorites first |
| POST | `/prompts` | Add one |
| PUT | `/prompts/{promptKey}` | Change name, text or star. 409 when `version` is old |
| POST | `/prompts/convert` (**New**) | Check a query and return its steps, its values, a name, a text and the query with blanks. Takes the choice per value. Saves nothing; 400 with the tool's message when the query fails |
| POST | `/prompts/test` (**New**) | Run a query with test values and return only the number of rows and the time, or 400 with the tool's message |
| DELETE | `/prompts/{promptKey}` | Delete one, or reset a changed default |

Text is sanitized like other free text, and text that looks like a token is refused. A saved prompt runs as an ordinary question: the
read-only allowlist, the budgets and the spend cap apply unchanged.

**Asking.** The browser replaces the blanks and sends the question as today. It also sends the chosen workflow, system or id in the fields
`AskRequest` already has (`workflowId`, `systemId`, `identifier`), so the agent uses the picked one and does not have to recognise its name
or ask back. For a prompt made from a query it also sends the new `promptKey`, so the server finds the query. The query itself never travels
with the question. **Edit the words** drops all of these, because the words may then say something else.

**Reading.** GET includes the query, and the answer includes the query that ran, because **Show query** needs them. The query is kept out of the way to
keep things simple, not to protect it.

## One question, several checks

Today the agent settles on **one** kind of check per question (errors, or performance, or problems), and an answer row has one status
and one line. A combined question therefore needs two additive changes:

- **Agent:** a new intent `health_check`, decided in code when a question names more than one kind of check. It plans logs, service health
  and problems for each application, plus the attached dashboards. The reads are the ones that exist already.
- **Contract:** `Finding` gains optional `checks[]`, one entry per check: `kind` (`response_time`, `errors`, `problems`, `dashboard`), `status`, a
  short `value` and an optional link id. The answer shows a column per kind.

Response time is judged as it is now: against the same window a day earlier. Performance and problem questions read at most
8 systems per run today. "Check every system" must not stop there: this intent is bounded by the limits in Settings, AI Model instead, and a
system that was not reached says "Not checked".

## Dynatrace through MCP

The Connectors drawer already offers MCP or CLI, but only the CLI has an adapter. This adds the MCP one for Dynatrace.

- **Server:** Dynatrace's own remote server. Its address follows from the environment:
  `https://<id>.apps.dynatrace.com/platform-reserved/mcp-gateway/v0.1/servers/dynatrace-mcp/mcp`. Flowark fills it in from the tool's address;
  a company's own server can be typed instead.
- **Credential:** the same kind of platform token as `dtctl`, by reference, with two more scopes: `mcp-gateway:servers:read` and
  `mcp-gateway:servers:invoke`.
- **What is called:** the server's `execute-dql` tool with Flowark's own fixed queries, the same ones `dtctl` runs. Every other tool of the
  server is refused in code.
- **Same connection for both entries:** a tick copies the connection to the other Dynatrace entry (Logs and APM), so it is typed once.
- **Test read** works the same for both.

## Later

- **Improve with AI** in the prompt form: one button that rewrites a rough prompt with the blanks in place, to accept or ignore. Not in the
  first version: prompts are one or two plain sentences, and a default or a question that just worked is an easy start.
- Datadog, Splunk and combinations of tools, including translating a saved query.
- Personal prompts, once Flowark has sign-in.

## To check before building

1. **Dashboards on a real tenant.** Reading a Dynatrace dashboard is still marked unverified in the adapter. The combined check depends on it.
2. **Response time and problems on a real tenant.** The same note applies to these queries.
3. **Dashboards through MCP.** Whether the server offers a read that returns a dashboard's definition. If not, dashboards stay links on an MCP
   connection and the drawer says so.
4. **Exact scopes** for `execute-dql` on the remote server.
5. **A limit on scanned data** for a pasted query, through `dtctl` and through MCP. Flowark sets none today.

Sources for the MCP facts: [Dynatrace MCP server](https://docs.dynatrace.com/docs/dynatrace-intelligence/dynatrace-mcp),
[local to remote migration](https://raw.githubusercontent.com/dynatrace-oss/dynatrace-mcp/main/docs/remote-mcp-migration.md).

## The app mock

`flowark-app-mock.html` was brought in line with the app on 2026-12-26. It had been built on 2026-11-30 with AI Assist, Connectors and
AI Model switched off. It now shows those real screens, a fresh recording of the demo data, and this design:

- It opens on **ShopFlark Dynatrace**, recorded from the real API with a made-up Dynatrace address. Its links and systems are what Flowark
  builds; the AI answers are examples, and nothing is read.
- The designed screens are in `apps/flowark-web/src/design/prompts`, behind the mock-only `DESIGN` flag. The real build does not use them.
- To see each state: edit **Refund errors** and save (someone else changed it); remove both connections in Settings, Connectors (connect
  first); open **Logistics Platform** (a product without Dynatrace for logs and APM); type a question without asking it (Save as a prompt);
  open the library and choose **+ From a query** (two examples can be filled in); use **Broken query** from the library and ask (the query fails, and
  changing `exception.typ` to `exception.type` fixes it).

The post-MVP mock was left as it is.
