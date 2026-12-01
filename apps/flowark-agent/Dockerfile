# Flowark agent service. Build from the repository root:
#   docker build -f apps/flowark-agent/Dockerfile -t flowark-agent .
#
# The Pydantic contracts are generated and committed (src/flowark_agent/contracts), so the image does not need
# docs/schema at runtime.
#
# M2 note: the vendor CLIs (dtctl, pup, ...) are added in a later stage, pinned by version and checksum, and copied
# into /usr/local/bin of the final image. M1 ships no CLI and no real adapter.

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
ENV PATH="/app/.venv/bin:$PATH" PYTHONUNBUFFERED=1 PYTHONDONTWRITEBYTECODE=1
USER flowark
EXPOSE 8090
HEALTHCHECK --interval=30s --timeout=3s --start-period=10s \
  CMD python -c "import urllib.request,sys; sys.exit(0 if urllib.request.urlopen('http://127.0.0.1:8090/healthz', timeout=2).status == 200 else 1)"
CMD ["uvicorn", "flowark_agent.app:create_app", "--factory", "--host", "0.0.0.0", "--port", "8090"]
