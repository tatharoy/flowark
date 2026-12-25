import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { PlatformsPage } from './PlatformsPage';
import { SetupPage } from './SetupPage';
import { SystemsPage } from './SystemsPage';
import { WorkflowsPage } from './WorkflowsPage';
import { ENVS, PLATFORMS, SYSTEMS, TOOLS, WORKFLOWS, mockApi, renderPage } from '../test/helpers';

const PROMPTS = [
  { name: 'product-discovery', title: 'Flowark product discovery', description: 'Discover a whole product.', order: 1, runAfter: null,
    copilotFileName: 'product-discovery.prompt.md', skillFileName: 'flowark-product-discovery.zip', copilotBytes: 149679,
    cursorFileName: 'flowark-product-discovery.mdc', cursorBytes: 149686 },
];
const text = (body: string) => new Response(body, { status: 200, headers: { 'Content-Type': 'text/markdown' } });
/** jsdom's Blob has no text(): read it the way a browser would. */
const read = (blob: Blob) => new Promise<string>((resolve) => { const r = new FileReader(); r.onload = () => resolve(String(r.result)); r.readAsText(blob); });
const zip = () => new Response(new Uint8Array([80, 75, 3, 4]), { status: 200, headers: { 'Content-Type': 'application/zip' } });
const SETUP_STATE = { productId: 1, currentStep: 1, completed: false, data: { productName: 'Demo', tools: [] }, updatedAt: '2026-01-01T00:00:00Z' };

type Route = Parameters<typeof mockApi>[0][number];
const api = (extra: Route[] = []) => mockApi([
  ...extra,
  ['GET', /\/setup\/state$/, SETUP_STATE],
  ['GET', /\/environments$/, ENVS], ['GET', /\/tools$/, TOOLS], ['GET', /\/platforms$/, PLATFORMS],
  ['GET', /\/systems(\?|$)/, SYSTEMS], ['GET', /\/workflows(\?|$)/, WORKFLOWS],
  ['GET', /\/onboarding\/prompts$/, PROMPTS],
  ['GET', /\/onboarding\/prompts\/product-discovery\/copilot$/, () => text('---\nmode: agent\n---\n# product')],
  ['GET', /\/onboarding\/prompts\/product-discovery\/cursor$/, () => text('---\nalwaysApply: false\n---\n# product')],
  ['GET', /\/onboarding\/prompts\/product-discovery\/claude$/, () => zip()],
  ['GET', /\/products\/1\/configuration$/, { version: 'flowark/v1', product: 'Demo', systems: [{ name: 'api' }] }],
]);
const openStep = async () => {
  renderPage(<SetupPage />);
  const card = await screen.findByTestId('setup-with-ai');
  await within(card).findByRole('button', { name: 'GitHub Copilot' });
  return card;
};

describe('Set up with AI (Setup step 1)', () => {
  const saved: Array<{ name: string; blob: Blob }> = [];

  beforeEach(() => {
    saved.length = 0;
    vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: (blob: Blob) => { saved.push({ name: '', blob }); return `blob:${saved.length}`; }, revokeObjectURL: () => undefined }));
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      saved[saved.length - 1].name = this.download;
    });
  });
  afterEach(() => vi.restoreAllMocks());

  it('shouldPutTheAiSetupFirstWithTheThreeAssistantsAndTheThreeSteps', async () => {
    api();
    const card = await openStep();
    expect(screen.getByRole('button', { name: '1. Set up with AI' })).toBeInTheDocument();
    expect(within(card).getByText('Let AI set up your product')).toBeInTheDocument();
    const tiles = within(within(card).getByRole('group', { name: 'AI assistant' })).getAllByRole('button');
    expect(tiles.map((t) => t.textContent)).toEqual(['GitHub Copilot', 'Claude Code', 'Cursor']);
    expect(tiles[0]).toHaveAttribute('aria-pressed', 'true');
    for (const title of ['Pick your AI assistant', 'Run it on your repositories', 'Bring the result back']) {
      expect(within(card).getByRole('heading', { name: new RegExp(title) })).toBeInTheDocument();
    }
    // the result comes back through the same Validate, Dry run and Apply as before
    for (const name of ['Validate', 'Dry run', 'Apply']) expect(within(card).getByRole('button', { name })).toBeInTheDocument();
    expect(within(card).getByTestId('how-to-run')).toHaveTextContent('flowark-product.json');
  });

  it('shouldShowTheInstructionsAndTheFilesOfTheAssistantPicked', async () => {
    api();
    const card = await openStep();
    const how = within(card).getByTestId('how-to-run');
    expect(how).toHaveTextContent('GitHub Copilot in the browser');
    expect(how).toHaveTextContent('.github/prompts/product-discovery.prompt.md');
    expect(how).toHaveTextContent('follow this prompt for product Demo');
    expect(how).toHaveTextContent('Bitbucket');
    expect(within(card).getByRole('button', { name: 'Download prompt file (146 KB)' })).toBeInTheDocument();

    await userEvent.click(within(card).getByRole('button', { name: 'Claude Code' }));
    expect(how).toHaveTextContent('~/.claude/skills/');
    expect(how).not.toHaveTextContent('GitHub Copilot in VS Code');
    expect(within(card).getByRole('button', { name: 'Download Claude skill (.zip)' })).toBeInTheDocument();
    expect(within(card).queryByRole('button', { name: /Copy/ })).not.toBeInTheDocument();

    await userEvent.click(within(card).getByRole('button', { name: 'Cursor' }));
    expect(how).toHaveTextContent('.cursor/rules/flowark-product-discovery.mdc');
    expect(how).toHaveTextContent('@flowark-product-discovery');
    expect(within(card).getByRole('button', { name: 'Download Cursor rule (146 KB)' })).toBeInTheDocument();
    expect(within(card).getByRole('button', { name: 'Copy rule' })).toBeInTheDocument();
  });

  it('shouldCopyThePromptForCopilotToTheClipboard', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });
    api();
    const card = await openStep();
    await userEvent.click(within(card).getByRole('button', { name: 'Copy prompt' }));
    await waitFor(() => expect(writeText).toHaveBeenCalledWith('---\nmode: agent\n---\n# product'));
    expect(await within(card).findByRole('button', { name: 'Copied!' })).toBeInTheDocument();
  });

  it('shouldDownloadTheCopilotFileTheClaudeSkillTheCursorRuleAndTheProductContext', async () => {
    const { calls } = api();
    const card = await openStep();
    await userEvent.click(within(card).getByRole('button', { name: /Download prompt file/ }));
    await waitFor(() => expect(saved).toHaveLength(1));
    expect(saved[0].name).toBe('product-discovery.prompt.md');
    expect(await read(saved[0].blob)).toContain('mode: agent');

    await userEvent.click(within(card).getByRole('button', { name: 'Claude Code' }));
    await userEvent.click(within(card).getByRole('button', { name: 'Download Claude skill (.zip)' }));
    await waitFor(() => expect(saved).toHaveLength(2));
    expect(saved[1].name).toBe('flowark-product-discovery.zip');
    expect(calls.some((c) => c.url.endsWith('/onboarding/prompts/product-discovery/claude'))).toBe(true);

    await userEvent.click(within(card).getByRole('button', { name: 'Cursor' }));
    await userEvent.click(within(card).getByRole('button', { name: /Download Cursor rule/ }));
    await waitFor(() => expect(saved).toHaveLength(3));
    expect(saved[2].name).toBe('flowark-product-discovery.mdc');
    expect(await read(saved[2].blob)).toContain('alwaysApply: false');

    await userEvent.click(within(card).getByRole('button', { name: /Download context of/ }));
    await waitFor(() => expect(saved).toHaveLength(4));
    expect(saved[3].name).toBe('flowark-context.json');
    expect(JSON.parse(await read(saved[3].blob))).toMatchObject({ version: 'flowark/v1', systems: [{ name: 'api' }] });
    expect(calls.some((c) => c.url.endsWith('/products/1/configuration'))).toBe(true);
  });

  it('shouldShowTheServerMessageWhenAFileCannotBeDownloaded', async () => {
    api([['GET', /\/claude$/, () => new Response(JSON.stringify({ message: 'The Claude skill is not packaged' }), { status: 404 })]]);
    const card = await openStep();
    await userEvent.click(within(card).getByRole('button', { name: 'Claude Code' }));
    await userEvent.click(within(card).getByRole('button', { name: 'Download Claude skill (.zip)' }));
    expect(await within(card).findByRole('alert')).toHaveTextContent('The Claude skill is not packaged');
    expect(saved).toHaveLength(0);
  });

  it('shouldNotOfferAiDiscoveryOnThePlatformsSystemsAndWorkflowsPages', async () => {
    for (const [page, ready] of [[<PlatformsPage />, 'Platforms'], [<SystemsPage />, 'Systems'], [<WorkflowsPage />, 'Workflows']] as const) {
      const { calls } = api();
      const view = renderPage(page);
      await screen.findByRole('heading', { name: ready, level: 1 });
      await waitFor(() => expect(calls.length).toBeGreaterThan(0));
      expect(screen.queryByText(/Discover with AI/)).not.toBeInTheDocument();
      expect(screen.queryByText('Let AI set up your product')).not.toBeInTheDocument();
      expect(screen.queryByText('Extract a workflow with AI')).not.toBeInTheDocument();
      expect(calls.some((c) => c.url.includes('/onboarding/prompts'))).toBe(false);
      view.unmount();
    }
  });
});
