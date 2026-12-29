# GitHub Actions

Two workflows live in `workflows/`.

## CI (`ci.yml`)

Runs on every pull request and on pushes to `main`, `feature/**` and `feat/**`. Jobs run in parallel:

| Job | What it runs |
|---|---|
| `java` | JDK 21 (Temurin), Python 3 for `onboarding/build.py`, then `./gradlew check` (tests, JaCoCo, Checkstyle, SpotBugs) |
| `web` | Node 24 in `apps/flowark-web`: `npm ci`, `npm test`, `npm run build` |
| `agent` | Python 3.12 and `uv` in `apps/flowark-agent`: `uv sync`, `ruff check`, `ruff format --check`, `mypy src`, `pytest` |
| `helm` | `helm lint` and `helm template` for `deploy/helm/flowark` with the default values and `values-minikube.yaml`, `values-aks.yaml`, `values-eks.yaml` |
| `docs` | `python docs/site-src/build.py --check` |
| `flowcli` | Placeholder: does nothing until `apps/flowcli/go.mod` exists, then runs `go vet` and `go test` |

The docs job creates an empty `.vscode/settings.json` first: the docs check asserts the file exists, but it is
git-ignored, so a clean checkout lacks it.

## Release (`release.yml`)

Runs on a tag `v*` and on every push to `main`.

- **Tag** (stable release): only `vMAJOR.MINOR.PATCH` and `vMAJOR.MINOR.PATCH-suffix` (for example `v1.0.0-rc.1`) are
  accepted; anything else fails the first job. The version is the tag without the `v`.
- **Push to `main`** (pre-release): the version is the next patch after the latest stable tag plus `-main.<run number>`,
  for example `1.0.1-main.42` after `v1.0.0` (`1.0.0-main.N` before any tag). The workflow creates the tag
  `v1.0.1-main.42` on that commit and a pre-release. Pre-releases never move the `latest` image tag. Add `[skip ci]` to a
  commit message to skip a push. These runs are not gated on CI: they build, but do not run the test suites.

1. **build**: the API boot jar (`flowark-api-<version>.jar`), the web build (`flowark-web-<version>.tar.gz`, the contents
   of `dist`), the agent wheel (`flowark_agent-<version>-py3-none-any.whl`) with its pinned dependencies and hashes
   (`flowark-agent-<version>-requirements.txt`; `flowcli` installs both for a run without containers), the Helm chart package
   (`flowark-<version>.tgz`) and `SHA256SUMS` for all of them.
2. **images**: pushes `ghcr.io/<owner>/flowark-api`, `flowark-web` (linux/amd64 and linux/arm64) and `flowark-agent`
   (linux/amd64 only, because it bundles amd64-only vendor CLIs). Tags: `<version>`, plus `latest` unless the tag is a
   pre-release. The owner is lower-cased.
3. **release**: once both are done, creates the GitHub Release (a pre-release when the version has a suffix) with the files
   and generated notes.
4. **flowcli** (runs in parallel with the others, before `release`): cross-builds `apps/flowcli` without cgo for Windows, macOS and
   Linux on amd64 and arm64 as `flowcli_<version>_<os>_<arch>` (`.zip` on Windows, `.tar.gz` elsewhere). The `release` job adds them and
   the install scripts (`install.sh`, `install.ps1`) and writes `SHA256SUMS` over every file. See `apps/flowcli/CLAUDE.md`.

### Secrets and permissions

No secrets need to be created. The jobs use the built-in `GITHUB_TOKEN`:

- CI: `contents: read`.
- `images`: `packages: write` (push to GHCR).
- `release`: `contents: write` (create the Release).

Repository settings: Actions must be allowed to run workflows, and **Settings > Actions > General > Workflow permissions**
must not block the per-job permissions above (the default "read" setting is fine, jobs raise their own). The first
pushed image is created as a private package linked to the repository; make it public in the package settings if the
images should be pulled without credentials.

Optional repository **variables** (Settings > Secrets and variables > Actions > Variables) point the image builds at your
own base images or newer vendor CLI versions. Unset ones keep the Dockerfile defaults, as in the root `CLAUDE.md`
section "Base images": `FLOWARK_JAVA_BUILD_IMAGE`, `FLOWARK_JAVA_RUNTIME_IMAGE`, `FLOWARK_NODE_BUILD_IMAGE`,
`FLOWARK_NGINX_RUNTIME_IMAGE`, and for the agent `FLOWARK_DTCTL_VERSION`, `FLOWARK_DTCTL_SHA256`, `FLOWARK_PUP_VERSION`,
`FLOWARK_PUP_SHA256`, `FLOWARK_SPLUNKCTL_VERSION`, `FLOWARK_SPLUNKCTL_SHA256`. Change a vendor version together with its
checksum.

### Cutting a release

1. Make sure CI is green on `main`. The release workflow builds but does not run the test suites.
2. Tag and push (the tag is the only thing that sets the version):

   ```bash
   git checkout main && git pull
   git tag v1.0.0
   git push origin v1.0.0
   ```

3. Watch the run under the Actions tab, then check the Release page and `ghcr.io/<owner>/flowark-*:1.0.0`.

If a run fails before the Release exists, fix the cause and re-run the failed jobs. If the tag itself was wrong, delete
the tag (and any partial Release), then tag again.

## How the version flows

| Where | How it follows the tag |
|---|---|
| API jar | `./gradlew :apps:flowark-api-service:bootJar -PreleaseVersion=1.0.0`. Without the property the version stays `0.1.0-SNAPSHOT`, so local builds are unchanged. |
| Agent wheel | The workflow sets `version` in `pyproject.toml` in the CI workspace only (nothing is committed). |
| Docker images | Tagged with the version. The image builds do not take the version as a build argument: the API image still builds its jar as `0.1.0-SNAPSHOT` internally (it is renamed `flowark-api.jar`), so `Implementation-Version` inside the image differs from the tag. To fix that, add `ARG RELEASE_VERSION` to the API Dockerfile and pass `-PreleaseVersion=$RELEASE_VERSION` to its `bootJar` call. |
| Helm chart | `appVersion` is the default image tag. The workflow packages the chart with `helm package --version <v> --app-version <v>`; the file in the repository keeps `1.0.0` and should be bumped by hand when the real release version changes, so installs from a checkout match. |

## What only GitHub can prove

These workflows were validated here only as YAML, with the equivalent local commands (`helm lint`/`template`, the docs
check, the Gradle `-PreleaseVersion` build). Not exercised until the first real run: the action versions and inputs,
GHCR login and push permissions, the arm64 image builds under QEMU (the API build is slow there), the build-arg
collection from repository variables, the `gh release create` step, and cache behaviour.
