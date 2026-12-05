"""Google provider through `langchain-google-genai`: the Gemini API (key) or Vertex AI (project, region, credentials file).

Lazy import like the others. For Vertex the credentials file is a service-account JSON path; without one the platform's default
credentials are used.
"""

from __future__ import annotations

from typing import Any

from .chat import MAX_TOKENS, ChatClient


class GoogleModel(ChatClient):
    extra = "google"

    def _default_chat(self, kwargs: dict[str, Any]) -> Any:  # pragma: no cover - needs the provider library
        from langchain_google_genai import ChatGoogleGenerativeAI  # noqa: PLC0415 - lazy on purpose

        args = dict(kwargs)
        path = args.pop("credentials_file", None)
        if path:
            from google.oauth2 import service_account  # noqa: PLC0415

            args["credentials"] = service_account.Credentials.from_service_account_file(
                path, scopes=["https://www.googleapis.com/auth/cloud-platform"]
            )
        return ChatGoogleGenerativeAI(**args)

    def _kwargs(self, model: str, secrets: list[str]) -> dict[str, Any]:
        settings = self._llm.google
        kwargs: dict[str, Any] = {"model": model, "max_output_tokens": MAX_TOKENS}
        if settings.vertex:
            kwargs.update(vertexai=True, project=settings.project, location=settings.region)
            if settings.credentials_file:
                kwargs["credentials_file"] = settings.credentials_file
        else:
            kwargs["google_api_key"] = self._key(secrets)
        return kwargs
