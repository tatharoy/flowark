# CLAUDE.md — flowcli

`flowcli` is a Go command line tool that guides a person through setting up Flowark: it asks questions one at a time, checks and
installs what is missing (Java, uv, Node, Docker...), keeps the answers so setup can stop and continue, and (in later phases) installs and
starts Flowark. Plan and phases: the approved plan of 2026-12-05 (see "Status").

## Run

Go is installed with `winget install GoLang.Go`; on this machine it is at `C:\Program Files\Go\bin` (add it to `PATH` in Git Bash).

```bash
cd apps/flowcli
go test ./...                       # every test (add -cover for coverage)
go vet ./... && gofmt -l .          # must print nothing
go build -ldflags "-X main.version=0.1.0-dev" -o bin/flowcli.exe ./cmd/flowcli
FLOWARK_HOME=/tmp/fx ./bin/flowcli.exe setup        # state goes to $FLOWARK_HOME/state.yaml, default ~/.flowark
```

`flowcli setup --answers file.yaml` replays answers from a YAML file keyed by question id (hidden from `--help`; for tests and CI).

## Layout (`internal/`)

- `steps`: the step engine (`Step`, `Engine`, `Context`, `Env`). Each step asks, does its part, and is saved as done; `ErrPaused` ends
  setup quietly after Ctrl+C. `Env` is the machine (tools, secret stores, dialing) so tests fake all of it.
- `setup`: the steps in order: target, prerequisites, version, secrets, database, security, AI Assist, AI prerequisites, review.
- `prereq`: finds Java 21, uv, Node 20, Docker, Compose v2, kubectl, Helm and minikube; `InstallCommand` says how to install one from its
  standard source (winget, Homebrew, apt, dnf; Docker on Linux is never installed). Installation always asks first.
- `secrets`: references (`keychain:flowark/NAME`, `env:NAME`, `file:/path`, `vault:mount/path#field`), the keychain, private `.env` and
  Vault KV v2 stores, and a resolver. `LooksLikeSecret` refuses a token where only a reference belongs.
- `state`: `~/.flowark/state.yaml` (answers, finished steps, secret **references**). It never holds a secret value.
- `prompt`: the `Prompter` interface, the terminal implementation (charmbracelet/huh) and the scripted one used by tests and `--answers`.
- `catalog`: `catalog.json`, embedded in the binary: targets, databases, tools (what AI Assist reads, credential guides), AI services and the
  environment variable each answer sets.
- `cli`: cobra commands: `setup` (with `--restart`; starts with the block-letter banner and a two-line welcome), `secret set NAME`, `doctor`
  (tools, setup progress and which secrets are ready), `config show`, `version`.

## How setup behaves (decisions of 2026-12-05, from trying it)

- **Two-level choice:** first "On this machine" or "On a server or in the cloud" (`places` in the catalog), then the way (`targets` have a
  `group`). Local: processes, Docker Compose, minikube. Cloud: own server, AKS, EKS, GKE, another Kubernetes, ECS. Not-built ones are shown
  and cannot be chosen.
- **The version step names the download source first:** the GitHub release URL for processes, the `ghcr.io/tatharoy/flowark-*` images for
  Docker (`release` in the catalog; the names come from the release pipeline's `release.yml`).
- **flowcli never asks for a secret value.** It records the secret as a label (`env:NAME` or `keychain:flowark/NAME`) and tells the person
  how to add it: `flowcli secret set NAME` (hidden prompt, goes straight to the store) or a line in the private `.env`. The review step and
  `doctor` list which secrets are still missing. Secrets flowcli generates itself (the security key, the compose database password) are
  stored at once.
- **Vault is offered only when `VAULT_ADDR` is set** (the person already has one). Then they give each secret's Vault path; flowcli reads it
  when it starts Flowark.
- **Where to get an AI key:** each AI service has `keyHelp` (the page that creates the key and the provider's own guide) in the catalog.
  Those URLs were fetched on 2026-12-05; re-check them when the provider pages move.
- AI Assist is described as asking in natural language (with examples) in its question's help text.
- **Tools are asked once per kind of information** (`signals` in the catalog: logs, monitoring and APM, traces), each a multi-select that may
  stay empty, because teams use several tools and not the same one for each. A tool lists the signals it is offered for (`offers`), the ones AI
  Assist reads (`aiSignals`) and, where the name differs, how it is called for each (`names`, like "Grafana Loki"). Each chosen tool gets its
  credential guide once, with the kinds it is used for. Only tools Flowark has a dialect for are offered (no New Relic, no Prometheus on its
  own: it is under Grafana dashboards).

## Rules

- **Secrets never touch flowcli's files.** Values go to the keychain or a private `.env` (Vault is read-only for flowcli); only references are saved and printed.
  `TestShouldNeverPutASecretValueInTheStateFile` checks it; keep it passing when adding steps.
- **The catalog is checked against Flowark.** `python docs/site-src/build.py --check` reads `catalog.json` and fails when an environment
  variable is not used in the code or config, a `FLOWARK_AGENT__*` setting is not a field of the agent's `config.py`, or a credential scope or
  setting is not in `apps/flowark-web/src/components/settings/connectorGuides.ts`. A name flowcli chooses itself (it holds a secret and is
  referenced by `key_ref`) is marked `"free": true`. Edit the catalog when the code changes, not the other way round.
- Only the AI services the agent supports are offered (`available: true`). OpenAI and Google are `false` until the agent has them.
- A target that is not built yet is `available: false` and cannot be chosen.
- New steps: write the test first with `prompt.Scripted`, using `setup_test.go` as the model (a `rig` with fake tools and a temp state).
- Use the editor tools for Go files; run `gofmt -w .` before committing. The `bin/` folder is git-ignored.

## Status

Phase 1 (this code): step engine, state and resume, `--help`, prerequisites and installers, secret stores, the catalog and its docs check,
and the questions up to the review. **Installing and starting Flowark is not built yet.** Next phases: the Docker Compose target
(generates `.env`, starts it, first-run setup through Flowark's API), the release pipeline and the process target, minikube and the guided
server and cloud Kubernetes bundles. The agent gains OpenAI, Google and gateway model clients in a separate change.
