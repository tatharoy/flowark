---
name: update-docs
description: Update the Flowark product documentation site (docs/site-src → docs/site) after Flowark changed. Use when the user asks to update, refresh, regenerate or check the docs, the documentation site or the screenshots, or after MVP features land.
---

# Update the Flowark documentation

The site is generated from `docs/site-src` (chapters, nav, diagrams, images) into `docs/site` by `build.py`.
Read `docs/site-src/chapters/maintaining-the-docs.html` once for the conventions. Never commit unless the user asks.

## 1. Find what changed

1. The footer of `docs/site/index.html` names the commit the docs were last built from
   (`docs built from commit <sha>`). If there is no site yet, treat everything as changed.
2. `git log --oneline <sha>..HEAD` and `git diff --stat <sha>..HEAD`; read new sections of `docs/decisions.md`.
3. Map changes to chapters (`docs/site-src/nav.json` lists them):
   - model enums, schema → `concepts`, `schema`, `platforms`, `workflows` (enum lists regenerate by themselves)
   - controllers, OpenAPI → `api`, `json-definitions`, `first-investigation`
   - web pages, labels, flows → the Part 3 chapters and `docs-capture/capture.spec.ts`
   - `application*.yml`, Dockerfiles, compose, `.run`, `.vscode` → Part 5
   - dialects, linking → `add-a-tool-vendor`, `tools-and-dialects`
   - `onboarding/` → `discover-with-ai`
   - anything user-visible → `features`, `release-notes`; planned items → `roadmap`

## 2. Update the chapters

- Edit the HTML fragments in `docs/site-src/chapters`. Keep the voice: short sentences, UI names exactly as the app
  shows them in `<span class="ui">`, steps as `<ol class="steps">`, `planned` callouts for what is not built.
- New feature with screens: add its steps to `apps/flowark-web/docs-capture/capture.spec.ts` (each step performs the
  action, then `shot(...)` or `tallShot(...)`), and reference the image with `<figure data-shot="name">`.
- New command: put it in `<pre data-lang="bash" data-verify="run">` (or `serve` with `data-ready`, `docker`).
- Prefer generated lists (`{{enum:Name}}`, `{{dialects}}`, `{{prompts}}`) over hand-written ones.

## 3. Refresh the facts and screenshots

Start a fresh API with demo data on 8091 and the web app on 5191 (see `apps/flowark-web/playwright.docs.config.ts`),
then:

```bash
cd apps/flowark-web && npm run docs:capture
cd ../.. && python docs/site-src/build.py --refresh-facts http://localhost:8091 --check
```

A failing capture step means the app changed under the guide: fix the guide and the step (or report a real bug).
Stop the servers you started.

## 4. Verify and review

1. Ports 8080 and 5173 must be free (stop dev servers you started; tell the user about ones you did not start).
   `python docs/site-src/verify.py`, then `python docs/site-src/build.py --check` again for the badges.
   Docker blocks are skipped where Docker is missing; say so.
2. `./gradlew :apps:flowark-dialects:checkDialects -PdialectsDir=docs/site-src/downloads/dialects` still passes.
3. Open `docs/site/index.html` over a local static server in the browser pane; look at changed pages in light and dark
   at desktop and phone width (no horizontal scroll, images swap with the theme, search finds new terms).

## 5. Report

What changed in the docs, which screenshots were re-captured, the verify summary (passed, failed, skipped and why),
and anything you could not check. Leave committing to the user.
