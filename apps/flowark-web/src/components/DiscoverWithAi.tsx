import { useState, type ReactNode } from 'react';
import { api } from '../api/client';
import { useOnboardingPrompts } from '../api/hooks';
import type { OnboardingPromptDto } from '../api/types';
import { AssistantIcon, type Assistant } from '../icons/assistants';
import { Spark } from './ask/AskPanel';
import { ErrorAlert } from './common';
import { ConfigurationApply } from './ConfigurationApply';

/** Saves a file the user asked for: a Blob behind a temporary link, like the schema download. */
export function saveFile(name: string, content: Blob) {
  const url = URL.createObjectURL(content);
  const a = document.createElement('a');
  a.href = url;
  a.download = name;
  a.click();
  URL.revokeObjectURL(url);
}

const ASSISTANTS: Array<{ id: Assistant; name: string }> = [
  { id: 'copilot', name: 'GitHub Copilot' },
  { id: 'claude', name: 'Claude Code' },
  { id: 'cursor', name: 'Cursor' },
];

/** The file the discovery writes, and the one Flowark gives it to start from. */
const RESULT = 'flowark-product.json';
const CONTEXT = 'flowark-context.json';

/** How to run the discovery, per assistant: a title and what to do, as detailed as the assistant needs. */
function howTo(assistant: Assistant, prompt: OnboardingPromptDto, product: string): Array<[string, ReactNode]> {
  const mono = (text: string) => <span className="mono">{text}</span>;
  if (assistant === 'copilot') {
    return [
      ['GitHub Copilot in the browser', <>Open Copilot Chat on github.com, attach the downloaded file and {mono(CONTEXT)} as context and say
        &ldquo;follow this prompt for product {product}&rdquo;. Copilot reads the repositories you can open and moves from repo to repo in the same chat.</>],
      ['GitHub Copilot in VS Code', <>Save the file as {mono(`.github/prompts/${prompt.copilotFileName}`)}, enable the GitHub MCP server (read-only
        access is enough) and run the prompt in agent mode: type {mono(`/${prompt.name}`)} in Copilot Chat and attach {mono(CONTEXT)}.</>],
    ];
  }
  if (assistant === 'claude') {
    return [
      ['Claude Code', <>Unzip the skill into {mono('~/.claude/skills/')} (or a repository&apos;s {mono('.claude/skills/')}), add the GitHub MCP server
        (or start Claude Code in the folder that holds your cloned repositories), put {mono(CONTEXT)} in that folder, then ask for it:
        &ldquo;discover product {product} in the acme organization, the context is in {CONTEXT}&rdquo;.</>],
    ];
  }
  return [
    ['Cursor', <>Open the folder that holds your cloned repositories in Cursor (or add the GitHub MCP server under Settings, MCP). Save the file as{' '}
      {mono(`.cursor/rules/${prompt.cursorFileName ?? 'flowark-product-discovery.mdc'}`)} and put {mono(CONTEXT)} next to the repositories. In the
      Agent chat, type {mono('@flowark-product-discovery')} and say &ldquo;discover product {product}, the context is in {CONTEXT}&rdquo;.</>],
  ];
}

function Step({ n, title, children }: { n: number; title: string; children: ReactNode }) {
  return (
    <div className="ai-step">
      <span className="ai-step-num" aria-hidden="true">{n}</span>
      <div className="stack" style={{ flex: 1, minWidth: 0, gap: 8 }}>
        <h3 style={{ margin: 0, fontSize: 14 }}>{title}</h3>
        {children}
      </div>
    </div>
  );
}

/**
 * Setup step 1, "Set up with AI": one discovery prompt that reads the company's repositories in the user's own AI
 * assistant (GitHub Copilot, Claude Code or Cursor) and writes the whole product as one file, which is then loaded here
 * with Validate, Dry run and Apply. Nothing runs inside Flowark: the user copies or downloads the prompt and brings the
 * result back.
 */
export function SetupWithAi({ productId, productName, onApplied }: { productId: number; productName?: string; onApplied?: () => void }) {
  const prompt = (useOnboardingPrompts().data ?? [])[0];
  const [assistant, setAssistant] = useState<Assistant>('copilot');
  const [copied, setCopied] = useState(false);
  const [busy, setBusy] = useState<string | null>(null);
  const [error, setError] = useState<unknown>(null);
  const product = productName ?? 'X';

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
  const base = prompt ? `/onboarding/prompts/${prompt.name}` : '';
  const copy = (form: 'copilot' | 'cursor') => run('copy', async () => {
    await navigator.clipboard.writeText(await api.text(`${base}/${form}`));
    setCopied(true);
    setTimeout(() => setCopied(false), 1500);
  });
  const download = (form: 'copilot' | 'cursor' | 'claude', fileName: string) => run(form, async () => saveFile(fileName, await api.blob(`${base}/${form}`)));
  const downloadContext = () => run('context', async () => {
    const document = await api.get<Record<string, unknown>>(`/products/${productId}/configuration`);
    saveFile(CONTEXT, new Blob([JSON.stringify(document, null, 2)], { type: 'application/json' }));
  });
  const pick = (a: Assistant) => { setAssistant(a); setCopied(false); setError(null); };
  const kb = (bytes?: number | null) => (bytes ? ` (${Math.round(bytes / 1024)} KB)` : '');
  const off = busy !== null;

  return (
    <div className="stack" data-testid="setup-with-ai">
      <div className="card stack">
        <div className="row" style={{ gap: 10 }}>
          <Spark size={22} />
          <h2 className="big" style={{ margin: 0 }}>Let AI set up your product</h2>
          <span className="badge info">Recommended</span>
        </div>
        <p className="lead" style={{ margin: 0 }}>
          One discovery reads your repositories in your own AI assistant and writes the whole product as one file: its platforms, its systems,
          its workflows and the log fields it finds. It only reads. Everything can still be added or corrected by hand afterwards.
        </p>
        {!prompt ? <div className="muted small">Loading the discovery prompt…</div> : (
          <>
            <Step n={1} title="Pick your AI assistant">
              <div className="assistant-tiles" role="group" aria-label="AI assistant">
                {ASSISTANTS.map((a) => (
                  <button key={a.id} type="button" className={`assistant-tile${assistant === a.id ? ' selected' : ''}`} aria-pressed={assistant === a.id} onClick={() => pick(a.id)}>
                    <AssistantIcon assistant={a.id} />
                    {a.name}
                  </button>
                ))}
              </div>
              <div className="row">
                {assistant === 'copilot' && (
                  <>
                    <button className="primary" onClick={() => copy('copilot')} disabled={off}>{copied ? 'Copied!' : 'Copy prompt'}</button>
                    <button onClick={() => download('copilot', prompt.copilotFileName)} disabled={off}>Download prompt file{kb(prompt.copilotBytes)}</button>
                  </>
                )}
                {assistant === 'claude' && (
                  <button className="primary" onClick={() => download('claude', prompt.skillFileName)} disabled={off}>Download Claude skill (.zip)</button>
                )}
                {assistant === 'cursor' && (
                  <>
                    <button className="primary" onClick={() => download('cursor', prompt.cursorFileName ?? 'flowark-product-discovery.mdc')} disabled={off}>Download Cursor rule{kb(prompt.cursorBytes)}</button>
                    <button onClick={() => copy('cursor')} disabled={off}>{copied ? 'Copied!' : 'Copy rule'}</button>
                  </>
                )}
                <button onClick={downloadContext} disabled={off} title="The environments, tools, platforms, systems and workflows this product has now">
                  Download context{productName ? ` of ${productName}` : ''}
                </button>
              </div>
              <ErrorAlert error={error} />
            </Step>
            <Step n={2} title="Run it on your repositories">
              <div className="stack small" style={{ gap: 6 }} data-testid="how-to-run">
                {howTo(assistant, prompt, product).map(([title, text]) => <div key={title}><strong>{title}.</strong> <span className="muted">{text}</span></div>)}
                <div><strong>Bitbucket.</strong> <span className="muted">No assistant has a built-in Bitbucket integration: use a Bitbucket MCP server your
                  company approves, or clone the repositories into one folder and point the assistant at it.</span></div>
                <div className="muted">
                  The assistant only reads. Give it <span className="mono">{CONTEXT}</span> at the start and it asks only what that file does not answer:
                  which repositories are yours, how your environments are named in them, your log field names. It works in batches and prints a
                  checkpoint you can paste back to continue later. At the end it writes <span className="mono">{RESULT}</span> (platforms, systems,
                  workflows and log fields together) and <span className="mono">discovery-report.md</span> (the evidence and the open questions).
                </div>
              </div>
            </Step>
          </>
        )}
      </div>
      <ConfigurationApply
        productId={productId}
        title={<span className="row" style={{ gap: 10 }}><span className="ai-step-num" aria-hidden="true">3</span>Bring the result back</span>}
        lead={<>Upload or paste <span className="mono">{RESULT}</span>, then <strong>Validate</strong>, <strong>Dry run</strong> to read what would
          change, and <strong>Apply</strong>. Applying is one transaction: the whole product loads or nothing does. No file from an assistant? Load
          the current definition and edit it by hand, or skip this step.</>}
        onApplied={onApplied}
      />
    </div>
  );
}
