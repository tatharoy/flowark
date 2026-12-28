# Agent contracts (`flowark/v1`)

JSON Schema (draft 2020-12) of every message between the Java API, the agent service (`apps/flowark-agent`), the vendor adapters
and the UI. Design: `docs/design/ai-agents.md` section 10. One source: the Java records (`flowark-model`, package
`com.flowark.model.agent`) and the Pydantic models (`apps/flowark-agent/src/flowark_agent/contracts`, generated) both follow
these files, and both have a contract test over the fixtures in `examples/`.

| File | Definitions |
|---|---|
| `common.schema.json` | `Version`, `RunId`, `Window`, `Signal`, `Status` (ok, failed, affected, unknown, not_reached, not_checked and `info`: the result of a saved query, and `not_applicable`: a database, broker or similar system with no dashboard attached, not a problem), `IdentifierRole` (`object_id`, `correlation_id` or `any`: as typed, in the correlation field or as free text), `Confidence`, `Transport`, `Operation`, `Tokens`, `Source`, `Contact`, `CheckError`, `ErrorCode`, `ErrorEnvelope`, `Limits`, `Connector`, `ModelChoice`, `QueryRef`, `DashboardRef` |
| `run.schema.json` | `RunRequest` (optional `savedQuery`), `SavedQuery` |
| `flowark-tools.schema.json` | request and response of `list_scope`, `get_workflow`, `get_queries` (the request takes an optional `identifierRole`), `get_system_context`, `get_connectors` |
| `adapter.schema.json` | `AdapterRequest`, `AdapterResult`, `ConnectorTestRequest`, `ConnectorTestResult` (`POST /v1/connectors/test`: one probe read through a connector) |
| `agents.schema.json` | `Plan`, `SubagentTask` (with `successIndicators`, `failureIndicators` and `successCodes`, the success status codes of the workflow connections touching the system), `Finding`, `Clarification` (`index`, `max`, `allowText`: the run may ask several questions, each numbered, and the UI may offer a text box), `ClarificationAnswer` (`optionId`, or `other` with the user's own `text`, at most 300 characters) |
| `answer.schema.json` | `Answer` (with the optional `verdict`: `success`, `failed` or `unclear`, computed in code, and the optional `scope`: identifier, `identifierRole`, workflowId, systemId, environmentId, window, the same scope the fields form would send, so the UI can show the links next to the answer), `AnswerScope`, `Usage` |
| `events.schema.json` | the nine stream events and `StreamEvent` (`plan`, `progress`, `system_result`, `clarify`, `answer`, `usage`, `fallback`, `error`, and `trace`: the agent trail, sent last and never stored) |
| `pulse.schema.json` | `PulseRequest`, `PulseResult` |
| `log-entry.schema.json` | `LogEntry` |
| `queries.schema.json` | `QueryConvertRequest`, `PromptConversion` (`POST /v1/queries/convert`), `QueryTestRequest`, `PromptTestResult` (`POST /v1/queries/test`), `QueryError`; a `Finding` may carry `checks[]` (health check) or `run` (saved query, status `info`) |

## Rules

- Changes inside a version are additive only: new optional fields, new enum values readers can ignore. Readers ignore unknown
  fields (the schemas do not close objects). A breaking change is a new version (`flowark/v2`), and both sides read the old one
  during a rollout.
- `examples/manifest.json` lists every fixture with its schema file, definition and whether it must be valid. Regenerate the
  fixtures with `python docs/schema/agents/build-examples.py` and check them with
  `uv run --with jsonschema --with referencing python docs/schema/agents/validate_examples.py`.
- The Flowark tools are served at `POST /api/v1/internal/agent-tools/{list_scope|get_workflow|get_queries|get_system_context|get_connectors}`
  with `Authorization: Bearer <run token>`; the SSE stream is `POST /api/v1/products/{productId}/ask` (event name = type,
  data = the whole event JSON).
