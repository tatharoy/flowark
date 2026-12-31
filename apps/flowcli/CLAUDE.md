# CLAUDE.md — flowcli

`flowcli` is a Go command line tool that guides a person through setting up Flowark: it asks questions one at a time, checks and
installs what is missing (Java, uv, Node, Docker...), keeps the answers so setup can stop and continue, and (in later phases) installs and
starts Flowark. Plan and phases: the approved plan of 2026-12-05 (see "Status").

## Run

Go is installed with `winget install GoLang.Go` (Windows) or `brew install go` (macOS); on the Windows machine it is at `C:\Program Files\Go\bin` (add it to `PATH` in Git Bash).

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
  `Status.Outdated` (too old, or a JRE where a JDK is needed) is offered an install like a missing tool; a tool that only needs starting is not.
  On macOS: `/usr/bin/java` exists without any Java (a stub, so it counts as missing); Node is `node@24`, which Homebrew keeps apart from an
  older Node (found in `opt/node@24/bin`); a Docker Desktop that Homebrew did not install is updated by the person, never replaced.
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
- **Going back.** Every question except the very first offers a way back: a menu or a yes/no gets a last choice "← Back", a list gets a
  "← Back" item to tick instead of choosing, and a text question accepts `<`. The engine (`steps.Engine`) sets `Question.AllowBack` through a
  counting prompter; steps never do. After a back, a step that already asked something in this run starts over from its first question,
  otherwise setup returns to the nearest earlier step that asked something (`State.Interactive`; steps that only check things are skipped,
  and that survives a stop and continue). Earlier answers are preselected (`remembered`). Tests walk back and forward with
  `prompt.Seq{"<back>", "x"}`. The terminal rendering (`prompt/huh.go`) is not unit-tested: try it by hand after changing it.
- **Keep the screen short.** A choice is a short label, shown by the terminal as `a) ...`, `b) ...` (not-yet-built ones add "(coming soon)");
  long explanations go in the question's help or a line of its own, never beside every option. `Option.Help` is not shown in the terminal.
- New steps: write the test first with `prompt.Scripted`, using `setup_test.go` as the model (a `rig` with fake tools and a temp state).
- Use the editor tools for Go files; run `gofmt -w .` before committing. The `bin/` folder is git-ignored.

## Installing flowcli without Go (`scripts/`)

- **Release files.** The `flowcli` job of `.github/workflows/release.yml` cross-builds with `CGO_ENABLED=0` for windows, darwin and linux on
  amd64 and arm64 and names each `flowcli_<version>_<os>_<arch>` (`.zip` on Windows, `.tar.gz` elsewhere; one file inside: `flowcli` or
  `flowcli.exe`). The version has no `v` and goes in with `-ldflags "-X main.version=<version>"`. The `release` job adds them, `install.sh` and
  `install.ps1` to the release and then writes one `SHA256SUMS` over every file.
- **Scripts.** `scripts/install.sh` (POSIX sh; Linux and macOS) and `scripts/install.ps1` (Windows PowerShell 5.1 and 7) find the system, download
  the file and `SHA256SUMS`, refuse a mismatch or a missing entry, install into `~/.local/bin` or `%LOCALAPPDATA%\flowcli\bin` (override
  `FLOWCLI_INSTALL_DIR`), add it to the user's PATH (shell profile; user registry PATH; `FLOWCLI_NO_MODIFY_PATH=1` skips) and print
  `flowcli setup`. Other settings: `FLOWCLI_VERSION`, `FLOWCLI_REPO`, `FLOWCLI_BASE_URL` (a mirror folder; needs the version), and in the shell
  script `FLOWCLI_OS`/`FLOWCLI_ARCH`.
- **Private repository.** A 404 prints what is needed: a public release, or a token the user sets in their own environment
  (`GITHUB_TOKEN`/`GH_TOKEN`). With a token the scripts use the API and fetch the file by asset id (the token never goes to the redirect target).
  The scripts never ask for, print or store a token.
- **Tests.** `go test ./scripts` runs both scripts against a local fake release server (the PowerShell tests only on Windows) and checks that
  the workflow and the scripts agree on the file names. Change the naming in all three places together.

## Status

Phase 1: step engine, state and resume, `--help`, prerequisites and installers, secret stores, the catalog and its docs check, and the
questions up to the review.

Phase 2 (Docker Compose target): the install step after the review, and `flowcli start|stop|status|logs`. **Not yet run against real
containers**: the released images do not exist until the release pipeline publishes them, and a real start needs the user's go-ahead (no
Docker runs without it). What is checked: the generated files with `docker compose config` (read-only, in `docker_test.go`) and every
command with a fake runner. Still to build: the first-run bootstrap through Flowark's API (organization, environments, tools, product
mode, AI model, connectors with Test read), the process target and `--from-source` downloads, minikube and the guided server and cloud
Kubernetes bundles. The agent gains OpenAI, Google and gateway model clients in a separate change.

## The minikube target (`internal/targets/kube`)

- **Same questions as Docker, different install.** The database is SQLite on a volume (no database question); the mirrors step applies
  (release: image registry only, the PostgreSQL image is Docker-only; source: base images and download sites).
- **Helm chart.** `deploy/helm/flowark` is embedded (`chart/`, a drift test fails when it differs: copy it after changing the chart). Values =
  embedded `values-minikube.yaml` + generated `values-flowark.yaml` (`BuildSpec`); a real `helm template` test renders them. Release: images
  `ghcr.io/tatharoy/flowark-*:latest`, pull policy Always; source: `docker compose build` (project `flowark-build`) + `minikube image load`,
  tag `local`, pull policy Never.
- **Secrets.** Two Kubernetes Secrets (`flowark-security`, `flowark-agent-secrets`) applied from `~/.flowark/minikube/secrets.yaml` (mode
  0600, holds values; rewritten by every `start`). The state file still holds references only.
- **Run.** Context `minikube`, namespace and release `flowark`. `start` asks before `minikube start --cpus 4 --memory 6g`, applies the
  Secrets, `helm upgrade --install --wait`, then a detached `kubectl port-forward svc/flowark-web <port>:8080` (pid in `forward.pid`).
  `stop` kills the forward and runs `helm uninstall`; the data volume claim and the security key Secret stay. `status` and `logs`
  (api, web, agent) use kubectl.
- **Earlier setup.** `HandleExisting` merges Docker and minikube leftovers (Helm release, volume claim `flowark-api-data`).
- **Not yet run against a real cluster**: needs the user's go-ahead. Checked with fake runners, `helm template` and the drift tests.

## An earlier setup on this machine (`setup.HandleExisting`)

Before the first question, `flowcli setup` looks for what an earlier setup left: saved answers (complete or not), the Docker containers of
the `flowark` Compose project, the database volume `flowark_pgdata`, and the stored secrets. If it finds anything beyond an unfinished
setup, it lists it and asks "Keep it" or "Delete it and set up again". `--restart` asks the same question.
- **Keep** changes nothing (a complete setup ends there; an unfinished one carries on where it stopped).
- **Delete**, when the database volume exists, asks "Keep the database data?". Yes removes the containers and the saved answers, keeps the
  volume **and** the database password and the security key (the data needs them: `State.ResetKeeping`), and deletes every other stored secret.
  No asks once more ("cannot be undone") and then removes the volume and every stored secret. Declining that last question changes nothing.
- Stored secrets are deleted with `secrets.Remove`: a keychain entry, or the line in flowcli's private `.env`. Secrets in Vault or a file are
  not flowcli's: they stay, and the message says so.
- Docker is asked through `steps.Compose.Existing()` and `Remove(keepData)`, by the project label, so it works without the compose file and when
  the answers are gone. Docker not being available means nothing was left.

## Company download sites (the `mirrors` step)

Step 4 (Docker target only) asks "Does your company require its own download sites?". No keeps every public site and asks nothing more. Yes
asks which groups to replace (`mirrors` in the catalog: the image registry and PostgreSQL image for a release; base images and package
repositories for a source build) and then one optional question per site: empty keeps the public one, so nothing is saved for it. Answers are
`mirrors.<ENV>` and go straight into the `.env` (`BuildEnv`); `mirrors.registry` changes the prefix of the released image names. The variable
names must exist in the compose file and Dockerfiles: `build.py --check` verifies every `env` of the catalog, mirrors included. Logins for a
registry are not asked: the person runs `docker login` (the question says so), and Docker build arguments never carry a password.

## The Docker target (`internal/targets/docker`)

- **One source for the compose file.** `docker-compose.yml` at the repository root is embedded (`go:embed`) from the copy next to the code;
  `TestShouldKeepTheEmbeddedComposeFileTheSameAsTheRepositorys` fails when they differ: copy the root file here after changing it.
- **What the `.env` holds.** `BuildEnv` turns the answers into the variables the compose file reads (public address and web port, demo data,
  the released image names `ghcr.io/tatharoy/flowark-*:latest` unless building from source, the AI answers, and the secrets read back from the
  keychain, the private `.env` or Vault). A secret that is not stored yet is left out, never written empty, and reported as missing.
  This file holds secret **values** because Compose can read them nowhere else: it lives in `~/.flowark/docker/.env` (mode 0600), never
  in a repository, and `flowcli start` rewrites it from the current secrets, so a key added later is picked up.
  `TestShouldOnlyUseVariablesTheComposeFileReads` fails if a variable is written that the compose file never reads.
- **Commands.** Released images: `docker compose pull` then `up -d`; from source: `up -d --build`, run in the folder the person gave (`version.sourcepath`, asked in the version step: it must hold `docker-compose.yml` and
  `settings.gradle`; the folder found by looking upward from where flowcli was started is suggested, `setup.FindSource`). `start`, `stop`, `status` and
  `logs` use the saved folder, so they work from any folder.
  Always `--project-name flowark ... --profile postgres`. `WaitHealthy` polls the API readiness and the web app and ends with a hint to run
  `flowcli logs`. `stop` keeps the data.
- **Ports.** On the first install a port another program holds is moved for the API and the database (remembered in the state); the web
  port belongs to the address the person chose, so it must be free. Later starts skip the check, because the containers hold the ports.
- **Compose changes made for flowcli** (all backward compatible): the three images can be named with `FLOWARK_API_IMAGE`,
  `FLOWARK_WEB_IMAGE`, `FLOWARK_AGENT_IMAGE`; the PostgreSQL profile reads `FLOWARK_SEED_ENABLED` (default `false`, as before); the agent takes
  `FLOWARK_AGENT__LLM__KEY_REF`, `..__ROUTE`, `..__GATEWAY__URL` and `FLOWARK_AGENT_GATEWAY_KEY` from the `.env`.
