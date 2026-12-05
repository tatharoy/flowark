"""Optional live-model eval runner: the golden cases with a real model, recorded tool outputs still replayed.

    FLOWARK_AGENT_EVAL_LIVE=1 FLOWARK_AGENT__LLM__KEY_REF=env:ANTHROPIC_API_KEY ANTHROPIC_API_KEY=... \
        uv run --extra anthropic python -m evals.run_live [case-name ...]

Never run in CI. Model output is not deterministic, so the checks that depend on scripted replies (token counts, call
counts per purpose) are skipped; the structural ones (statuses, plan systems, the ending events) are reported.
"""

from __future__ import annotations

import asyncio
import sys

from flowark_agent.config import load_settings
from flowark_agent.runs import default_model_factory

from .runner import CASES, check, load_case, run_case

SCRIPT_BOUND = ("model_calls", "prompt_contains", "prompt_excludes", "sleeps", "reads")


async def main(names: list[str]) -> int:
    import os

    if os.environ.get("FLOWARK_AGENT_EVAL_LIVE") != "1":
        print(
            "Live evals are off. Set FLOWARK_AGENT_EVAL_LIVE=1 and agent.llm.key-ref (for example "
            "FLOWARK_AGENT__LLM__KEY_REF=env:ANTHROPIC_API_KEY) to run them. The offline evals run with pytest."
        )
        return 2
    settings = load_settings()
    if not settings.agent.llm.key_ref:
        print("agent.llm.key-ref is not configured: set FLOWARK_AGENT__LLM__KEY_REF to a secret reference.")
        return 2
    model = default_model_factory(settings)
    failed = 0
    for path in CASES:
        if names and path.stem not in names:
            continue
        case = load_case(path)
        case["expect"] = {k: v for k, v in case["expect"].items() if k not in SCRIPT_BOUND}
        outcome, sleeps = await run_case(case, model=model)
        problems = check(case, outcome, sleeps)
        print(("PASS " if not problems else "FAIL ") + path.stem, *problems, sep="\n  " if problems else "")
        failed += bool(problems)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(asyncio.run(main(sys.argv[1:])))
