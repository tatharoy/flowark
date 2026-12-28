# Saved prompts: contracts between web, API and agent

Companion to `saved-prompts-and-dynatrace-mcp.md` (behaviour) and `saved-prompts-development.md` (steps). All JSON is camelCase. Everything
here is additive.

## Blanks

`{workflow}`, `{system}`, `{system2}`, `{system3}`, `{id}`, `{correlationId}`. In a **query** a blank counts only inside quotes (`"{system}"`);
`by:{system}` is Dynatrace syntax and stays. In a prompt **text** every blank counts. A prompt has `{id}` or `{correlationId}`, not both.
Any other `{word}` in a text is refused. A prompt with a query needs the same set of blanks in text and query.

## Web ↔ API, under `/api/v1/products/{productId}`

| Method, path | Body | Answer |
|---|---|---|
| `GET /prompts` | | `PromptDto[]`, favorites first, defaults in their order, then saved ones by name |
| `POST /prompts` | `PromptRequest` | 201 `PromptDto` |
| `PUT /prompts/{key}` | `PromptRequest` with `version` | `PromptDto`; 409 when `version` is old |
| `DELETE /prompts/{key}` | | 204; deletes a saved prompt, resets a default's name and text (star kept) |
| `POST /prompts/convert` | `PromptConvertRequest` | `PromptConversion`; 400 with the tool's message; 503 when the agent or a connection is missing |
| `POST /prompts/test` | `PromptTestRequest` | `PromptTestResult`; 400 with the tool's message |

```jsonc
PromptDto      { "key": "full-health-check", "name": "...", "text": "...", "favorite": true, "builtIn": true, "changed": false,
                 "version": 0, "query": null, "queryTool": null, "previousQuery": null }
PromptRequest  { "name": "...", "text": "...", "favorite": true, "version": 0, "query": null, "queryTool": "dynatrace" }
PromptConvertRequest { "tool": "dynatrace", "query": "...", "again": false, "choices": { "product-api": "fixed" }, "environmentId": 4 }
PromptConversion { "name": "...", "text": "...", "source": "<query as pasted>", "query": "<query with blanks>",
                 "steps": ["Reads logs"], "notes": ["..."],
                 "values": [ { "value": "product-api", "field": "service.name", "choice": "system", "options": ["system","fixed"] } ] }
PromptTestRequest { "tool": "dynatrace", "query": "...", "values": { "system": "Product API" }, "environmentId": 4 }
PromptTestResult  { "rows": 3, "durationMs": 800 }
```

`choice`/`options` values: `system`, `id`, `correlationId`, `fixed`. `environmentId` is optional (the product's default environment).
`values` and `promptValues` map a blank name to what the person picked: system and workflow **names**, ids as typed.

Errors use the usual envelope. A query is at most 8,000 characters, a name 80, a text 2,000. Text or a query that contains something that
looks like a token is refused.

## Ask

`AskRequest` gains `promptKey` (string, optional) and `promptValues` (object, optional). The web app also sends `workflowId`, `systemId` and
`identifier` for the picked values, and leaves all of these out after **Edit the words**.

## API → agent

`RunRequest` gains `savedQuery` (optional). The API looks the prompt up, fills the blanks (service names, escaped text) and sends:

```jsonc
"savedQuery": { "promptKey": "...", "name": "Most common errors", "tool": "<tool name of the Dynatrace logs entry>",
                "query": "<final query>", "systemId": 2, "systemName": "Product API", "identifier": "abc", "problem": null }
```

`problem` set (for example a system has no service name) means: read nothing, answer with that sentence.

Two new agent endpoints. `connector` is the same `Connector` object as in `RunRequest.connectors`; `window` is `{from, to}`, the last hour
for these.

| Endpoint | Request | Response 200 |
|---|---|---|
| `POST /v1/queries/convert` | `{version, tool, query, connector, window, systems:[{name, serviceName}], choices, again}` | `PromptConversion`, or `{ "error": "<sentence>" }` |
| `POST /v1/queries/test` | `{version, tool, query, connector, window}` (final query) | `PromptTestResult`, or `{ "error": "<sentence>" }` |

`tool` is the tool's name. `systems` are the application systems of the product with the service name of each. Blanks are found in code in
the agent; the model writes `steps`, `name` and `text` only, and sees the query, never its rows. A query must start with `fetch` or
`timeseries`.

## The answer

In `answer.schema.json` / `events` / the Java record `AgentMessages.Finding` and the TypeScript types:

```jsonc
Finding.checks  [ { "kind": "response_time|errors|problems|dashboard", "status": "ok|failed|affected|unknown|not_reached|not_checked|not_applicable",
                    "value": "840 ms", "note": "3 times yesterday", "linkId": null, "url": null } ]
Finding.run     { "promptKey": "...", "query": "<what ran>", "rows": 3, "durationMs": 800, "error": null }
```

`Status` gains `info` (a saved query's result: neither OK nor failed); `Verdict` gains `info` as well. A finding with `run` uses status
`info`, or `unknown` when `run.error` is set. `summary` is the plain-words answer, at most 240 characters; `headline` at most 120.

## Data

Table `prompts` (migration V16): `id`, `product_id`, `prompt_key` (not null, unique per product), `name`, `text`, `query`, `query_tool`,
`previous_query`, `is_favorite`, `version`, `created_at`, `updated_at`. A default has a row only after someone changes or unstars it; an empty
`name`/`text` in that row means the default's.

## Default prompts (in the API, keys and order)

| key | name | text |
|---|---|---|
| `full-health-check` | Full health check | Check every system in {workflow}: response times, error logs and open problems. |
| `what-failed` | What failed | What failed in {workflow}, and in which system did it start? |
| `system-healthy` | Is this system healthy | Is {system} healthy? Check response time, error logs and open problems. |
| `follow-id` | Follow one id | What happened to {id}? Show where it stopped. |
| `follow-correlation-id` | Follow a correlation id | Follow correlation id {correlationId} through every system. Show where it stopped. |
