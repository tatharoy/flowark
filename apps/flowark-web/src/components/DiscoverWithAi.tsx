import { useState } from 'react';
import { api } from '../api/client';
import { useOnboardingPrompts } from '../api/hooks';
import type { OnboardingPromptDto } from '../api/types';
import { ErrorAlert } from './common';

/** Saves a file the user asked for: a Blob behind a temporary link, like the schema download. */
export function saveFile(name: string, content: Blob) {
  const url = URL.createObjectURL(content);
  const a = document.createElement('a');
  a.href = url;
  a.download = name;
  a.click();
  URL.revokeObjectURL(url);
}

const HOW_TO = [
  ['GitHub Copilot in the browser', 'Open Copilot Chat on github.com, attach the downloaded file as context and say "follow this prompt for product X". Copilot reads the repositories you can open and moves from repo to repo in the same chat.'],
  ['GitHub Copilot in VS Code', 'Save the file as .github/prompts/<name>.prompt.md, enable the GitHub MCP server (read-only access is enough) and run the prompt in agent mode.'],
  ['Claude Code', 'Unzip the skill into ~/.claude/skills/ (or a repository\'s .claude/skills/), add the GitHub MCP server, then ask for it: "discover the systems of product X in the acme organization".'],
  ['Claude in the browser (claude.ai)', 'Upload the skill folder as a skill and connect GitHub. Claude can also read a repo list you upload as Excel or CSV.'],
  ['Bitbucket', 'Neither assistant has a built-in Bitbucket integration: use a Bitbucket MCP server your company approves, or clone the repositories into one folder and point the assistant at it.'],
] as const;

/**
 * "Discover with AI": the prompt that reads the company's repositories and writes the JSON to upload here, as a
 * Copilot prompt file or a Claude skill, plus this product's own Flowark context so the assistant asks less.
 */
export function DiscoverWithAiCard({ prompt, productId, productName }: { prompt: OnboardingPromptDto; productId: number; productName?: string }) {
  const [copied, setCopied] = useState(false);
  const [busy, setBusy] = useState<string | null>(null);
  const [error, setError] = useState<unknown>(null);
  const base = `/onboarding/prompts/${prompt.name}`;
  const kb = Math.round(prompt.copilotBytes / 1024);

  const run = async (what: string, action: () => Promise<void>) => {
    setBusy(what);
    setError(null);
    try {
      await action();
    } catch (e) {
      setError(e);
    } finally {
      setBusy(null);
    }
  };
  const copy = () => run('copy', async () => {
    await navigator.clipboard.writeText(await api.text(`${base}/copilot`));
    setCopied(true);
    setTimeout(() => setCopied(false), 1500);
  });
  const downloadCopilot = () => run('copilot', async () => saveFile(prompt.copilotFileName, await api.blob(`${base}/copilot`)));
  const downloadSkill = () => run('skill', async () => saveFile(prompt.skillFileName, await api.blob(`${base}/claude`)));
  const downloadContext = () => run('context', async () => {
    const document = await api.get<Record<string, unknown>>(`/products/${productId}/configuration`);
    saveFile('flowark-context.json', new Blob([JSON.stringify(document, null, 2)], { type: 'application/json' }));
  });

  return (
    <div className="card stack" data-testid={`discover-${prompt.name}`}>
      <h2 className="big">{prompt.order === 1 ? 'Discover with AI: ' : 'Then: '}{prompt.title.replace(/^Flowark /, '')}</h2>
      <p className="lead" style={{ margin: 0 }}>
        {prompt.description}
        {prompt.runAfter ? ' Run it after the systems discovery, and upload that output first.' : ''}
      </p>
      <div className="row">
        <button className="primary" onClick={copy} disabled={busy !== null}>{copied ? 'Copied!' : 'Copy for Copilot'}</button>
        <button onClick={downloadCopilot} disabled={busy !== null}>Download for Copilot ({kb} KB)</button>
        <button onClick={downloadSkill} disabled={busy !== null}>Download Claude skill (.zip)</button>
        <button onClick={downloadContext} disabled={busy !== null} title="The environments, tools, platforms, systems and workflows this product has now">
          Download context{productName ? ` of ${productName}` : ''}
        </button>
      </div>
      <ErrorAlert error={error} />
      <details>
        <summary className="small">How to run it</summary>
        <div className="stack small" style={{ marginTop: 8 }}>
          {HOW_TO.map(([title, text]) => <div key={title}><strong>{title}.</strong> <span className="muted">{text}</span></div>)}
          <div className="muted">
            The assistant only reads. It writes {prompt.order === 1 ? <span className="mono">platforms.json</span> : <span className="mono">workflows.json</span>}
            {prompt.order === 1 ? <> and <span className="mono">systems.json</span></> : null}: upload them with the <strong>Upload JSON</strong> button
            ({prompt.order === 1 ? 'on Platforms, then Systems' : 'on Workflows'}), then <strong>Validate</strong>, <strong>Dry run</strong> and <strong>Apply</strong>.
            Give it <span className="mono">flowark-context.json</span> at the start and it asks only what that file does not answer.
          </div>
        </div>
      </details>
    </div>
  );
}

/** One card per prompt (or the one named), in the order to run them; nothing while the list loads. */
export function DiscoverWithAi({ productId, productName, only, collapsed }: { productId: number; productName?: string; only?: string; collapsed?: boolean }) {
  const prompts = useOnboardingPrompts().data ?? [];
  const shown = only ? prompts.filter((p) => p.name === only) : prompts;
  if (shown.length === 0) return null;
  const cards = shown.map((p) => <DiscoverWithAiCard key={p.name} prompt={p} productId={productId} productName={productName} />);
  return collapsed ? (
    <details className="card">
      <summary><strong>Discover with AI</strong> <span className="muted small">read your repositories and write the JSON for you</span></summary>
      <div className="stack" style={{ marginTop: 8 }}>{cards}</div>
    </details>
  ) : <div className="stack">{cards}</div>;
}
