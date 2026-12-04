# Flowark agent service. Build from the repository root:
#   docker build -f apps/flowark-agent/Dockerfile -t flowark-agent .
#
# The Pydantic contracts are generated and committed (src/flowark_agent/contracts), so the image does not need
# docs/schema at runtime.
#
# Vendor CLIs are pinned by version and bundled: dtctl (Dynatrace), pup (Datadog) and splunkctl (Splunk).
# Set DTCTL_SHA256 (from the release's checksums file) for a verified build; the build fails when it is set and does not match.
# PUP_SHA256 is set by default to the checksum of the pinned release; change it together with PUP_VERSION.
# splunkctl (Splunk) publishes no checksum file: SPLUNKCTL_SHA256 is the checksum of the v0.1.2 Linux amd64 archive as downloaded when
# it was first used here; change it together with SPLUNKCTL_VERSION.

FROM python:3.12-slim AS dtctl
ARG DTCTL_VERSION=0.40.0
ARG DTCTL_SHA256=""
ADD https://github.com/Dynatrace/dtctl/releases/download/v${DTCTL_VERSION}/dtctl_${DTCTL_VERSION}_linux_amd64.tar.gz /tmp/dtctl.tar.gz
RUN if [ -n "$DTCTL_SHA256" ]; then echo "$DTCTL_SHA256  /tmp/dtctl.tar.gz" | sha256sum -c -; fi  && tar -xzf /tmp/dtctl.tar.gz -C /usr/local/bin dtctl && chmod 0755 /usr/local/bin/dtctl

FROM python:3.12-slim AS pup
ARG PUP_VERSION=2.7.5
ARG PUP_SHA256=c4674420ca221683dd6a05648d871ecb2675e3eb8bb5f74ca9a46141699de78b
ADD https://github.com/DataDog/pup/releases/download/v${PUP_VERSION}/pup_${PUP_VERSION}_Linux_x86_64.tar.gz /tmp/pup.tar.gz
RUN if [ -n "$PUP_SHA256" ]; then echo "$PUP_SHA256  /tmp/pup.tar.gz" | sha256sum -c -; fi  && tar -xzf /tmp/pup.tar.gz -C /usr/local/bin pup && chmod 0755 /usr/local/bin/pup

FROM python:3.12-slim AS splunkctl
ARG SPLUNKCTL_VERSION=0.1.2
ARG SPLUNKCTL_SHA256=8344a81c33a87c7809655fd02cb93eaed88c7528f6cbf6d03a26f6e9433a592b
ADD https://github.com/splunk/splunkctl/releases/download/v${SPLUNKCTL_VERSION}/splunkctl_${SPLUNKCTL_VERSION}_linux_amd64.tar.gz /tmp/splunkctl.tar.gz
RUN if [ -n "$SPLUNKCTL_SHA256" ]; then echo "$SPLUNKCTL_SHA256  /tmp/splunkctl.tar.gz" | sha256sum -c -; fi  && mkdir /tmp/sc && tar -xzf /tmp/splunkctl.tar.gz -C /tmp/sc && install -m 0755 /tmp/sc/splunkctl /usr/local/bin/splunkctl

FROM python:3.12-slim AS build
COPY --from=ghcr.io/astral-sh/uv:0.11 /uv /usr/local/bin/uv
ENV UV_COMPILE_BYTECODE=1 UV_LINK_MODE=copy UV_PYTHON_DOWNLOADS=never
WORKDIR /app
COPY apps/flowark-agent/pyproject.toml apps/flowark-agent/uv.lock ./
RUN uv sync --frozen --no-dev --no-install-project --extra anthropic
COPY apps/flowark-agent/src ./src
RUN uv sync --frozen --no-dev --extra anthropic

FROM python:3.12-slim
RUN useradd --system --uid 10001 --no-create-home flowark
WORKDIR /app
COPY --from=build /app/.venv /app/.venv
COPY --from=build /app/src /app/src
COPY --from=dtctl /usr/local/bin/dtctl /usr/local/bin/dtctl
COPY --from=pup /usr/local/bin/pup /usr/local/bin/pup
COPY --from=splunkctl /usr/local/bin/splunkctl /usr/local/bin/splunkctl
COPY --chmod=0755 apps/flowark-agent/docker-entrypoint.sh /usr/local/bin/docker-entrypoint.sh
ENV PATH="/app/.venv/bin:$PATH" PYTHONUNBUFFERED=1 PYTHONDONTWRITEBYTECODE=1
USER flowark
EXPOSE 8090
HEALTHCHECK --interval=30s --timeout=3s --start-period=10s \
  CMD python -c "import urllib.request,sys; sys.exit(0 if urllib.request.urlopen('http://127.0.0.1:8090/healthz', timeout=2).status == 200 else 1)"
ENTRYPOINT ["/usr/local/bin/docker-entrypoint.sh"]
CMD ["uvicorn", "flowark_agent.app:create_app", "--factory", "--host", "0.0.0.0", "--port", "8090"]
