import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { PlatformsPage } from './PlatformsPage';
import { SystemsPage } from './SystemsPage';
import { WorkflowsPage } from './WorkflowsPage';
import { ENVS, PLATFORMS, SYSTEMS, TOOLS, WORKFLOWS, mockApi, renderPage } from '../test/helpers';

const PROMPTS = [
  { name: 'systems-discovery', title: 'Flowark systems discovery', description: 'Discover systems and platforms.', order: 1, runAfter: null,
    copilotFileName: 'systems-discovery.prompt.md', skillFileName: 'flowark-systems-discovery.zip', copilotBytes: 105833 },
  { name: 'workflows-discovery', title: 'Flowark workflows discovery', description: 'Discover workflows.', order: 2, runAfter: 'systems-discovery',
    copilotFileName: 'workflows-discovery.prompt.md', skillFileName: 'flowark-workflows-discovery.zip', copilotBytes: 56901 },
];
const text = (body: string) => new Response(body, { status: 200, headers: { 'Content-Type': 'text/markdown' } });
/** jsdom's Blob has no text(): read it the way a browser would. */
const read = (blob: Blob) => new Promise<string>((resolve) => { const r = new FileReader(); r.onload = () => resolve(String(r.result)); r.readAsText(blob); });
const zip = () => new Response(new Uint8Array([80, 75, 3, 4]), { status: 200, headers: { 'Content-Type': 'application/zip' } });

const api = () => mockApi([
  ['GET', /\/environments$/, ENVS], ['GET', /\/tools$/, TOOLS], ['GET', /\/platforms$/, PLATFORMS],
  ['GET', /\/systems(\?|$)/, SYSTEMS], ['GET', /\/workflows(\?|$)/, WORKFLOWS],
  ['GET', /\/onboarding\/prompts$/, PROMPTS],
  ['GET', /\/onboarding\/prompts\/systems-discovery\/copilot$/, () => text('---\nmode: agent\n---\n# systems')],
  ['GET', /\/onboarding\/prompts\/systems-discovery\/claude$/, () => zip()],
  ['GET', /\/onboarding\/prompts\/workflows-discovery\/copilot$/, () => text('# workflows')],
  ['GET', /\/onboarding\/prompts\/workflows-discovery\/claude$/, () => zip()],
  ['GET', /\/products\/1\/configuration$/, { version: 'flowark/v1', product: 'Demo', systems: [{ name: 'api' }] }],
]);

describe('Discover with AI', () => {
  const saved: Array<{ name: string; blob: Blob }> = [];

  beforeEach(() => {
    saved.length = 0;
    vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: (blob: Blob) => { saved.push({ name: '', blob }); return `blob:${saved.length}`; }, revokeObjectURL: () => undefined }));
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      saved[saved.length - 1].name = this.download;
    });
  });
  afterEach(() => vi.restoreAllMocks());

  it('shouldCopyThePromptForCopilotToTheClipboard', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });
    api();
    renderPage(<SystemsPage />);
    await userEvent.click(await screen.findByText('Discover with AI'));
    const card = await screen.findByTestId('discover-systems-discovery');
    await userEvent.click(within(card).getByRole('button', { name: 'Copy for Copilot' }));
    await waitFor(() => expect(writeText).toHaveBeenCalledWith('---\nmode: agent\n---\n# systems'));
    expect(await within(card).findByRole('button', { name: 'Copied!' })).toBeInTheDocument();
  });

  it('shouldDownloadTheCopilotFileTheClaudeSkillAndTheProductContext', async () => {
    const { calls } = api();
    renderPage(<SystemsPage />);
    await userEvent.click(await screen.findByText('Discover with AI'));
    const card = await screen.findByTestId('discover-systems-discovery');
    await userEvent.click(within(card).getByRole('button', { name: /Download for Copilot \(103 KB\)/ }));
    await waitFor(() => expect(saved).toHaveLength(1));
    expect(saved[0].name).toBe('systems-discovery.prompt.md');
    expect(await read(saved[0].blob)).toContain('mode: agent');

    await userEvent.click(within(card).getByRole('button', { name: 'Download Claude skill (.zip)' }));
    await waitFor(() => expect(saved).toHaveLength(2));
    expect(saved[1].name).toBe('flowark-systems-discovery.zip');
    expect(calls.some((c) => c.url.endsWith('/onboarding/prompts/systems-discovery/claude'))).toBe(true);

    await userEvent.click(within(card).getByRole('button', { name: /Download context of/ }));
    await waitFor(() => expect(saved).toHaveLength(3));
    expect(saved[2].name).toBe('flowark-context.json');
    expect(JSON.parse(await read(saved[2].blob))).toMatchObject({ version: 'flowark/v1', systems: [{ name: 'api' }] });
    expect(calls.some((c) => c.url.endsWith('/products/1/configuration'))).toBe(true);
  });

  it('shouldOfferTheSystemsPromptOnPlatformsAndTheWorkflowsPromptOnWorkflowsInsteadOfTheOldCard', async () => {
    api();
    const platforms = renderPage(<PlatformsPage />);
    await userEvent.click(await screen.findByText('Discover with AI'));
    expect(await screen.findByTestId('discover-systems-discovery')).toBeInTheDocument();
    expect(screen.queryByTestId('discover-workflows-discovery')).not.toBeInTheDocument();
    platforms.unmount();

    renderPage(<WorkflowsPage />);
    const card = await screen.findByTestId('discover-workflows-discovery');
    expect(card).toHaveTextContent('Run it after the systems discovery');
    expect(screen.queryByTestId('discover-systems-discovery')).not.toBeInTheDocument();
    expect(screen.queryByText('Extract a workflow with AI')).not.toBeInTheDocument();
  });

  it('shouldShowTheServerMessageWhenAFileCannotBeDownloaded', async () => {
    mockApi([
      ['GET', /\/environments$/, ENVS], ['GET', /\/tools$/, TOOLS], ['GET', /\/platforms$/, PLATFORMS],
      ['GET', /\/systems(\?|$)/, SYSTEMS], ['GET', /\/onboarding\/prompts$/, PROMPTS],
      ['GET', /\/claude$/, () => new Response(JSON.stringify({ message: 'The Claude skill is not packaged' }), { status: 404 })],
    ]);
    renderPage(<SystemsPage />);
    await userEvent.click(await screen.findByText('Discover with AI'));
    await userEvent.click(await screen.findByRole('button', { name: 'Download Claude skill (.zip)' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('The Claude skill is not packaged');
    expect(saved).toHaveLength(0);
  });
});
