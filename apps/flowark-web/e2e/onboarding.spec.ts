import { readFileSync } from 'node:fs';
import { expect, test } from '@playwright/test';
import { API, DEMO, open } from './helpers';

/** A zip's entry names: read from the central directory, so no unzip library is needed. */
function zipEntries(bytes: Buffer): string[] {
  const names: string[] = [];
  let end = bytes.length - 22;
  while (end >= 0 && bytes.readUInt32LE(end) !== 0x06054b50) end--;
  let at = bytes.readUInt32LE(end + 16);
  for (let i = 0; i < bytes.readUInt16LE(end + 10); i++) {
    const length = bytes.readUInt16LE(at + 28);
    names.push(bytes.subarray(at + 46, at + 46 + length).toString('utf8'));
    at += 46 + length + bytes.readUInt16LE(at + 30) + bytes.readUInt16LE(at + 32);
  }
  return names;
}

test.describe('Set up with AI (Setup step 1)', () => {
  test('the step downloads the Claude skill, the Copilot file, the Cursor rule and the product context', async ({ page }) => {
    await open(page, '/setup');
    await page.getByRole('button', { name: '1. Set up with AI' }).click();
    const card = page.getByTestId('setup-with-ai');
    await expect(card.getByText('Let AI set up your product')).toBeVisible();
    await expect(card.getByRole('button', { name: 'Validate', exact: true })).toBeVisible();

    const copilot = page.waitForEvent('download');
    await card.getByRole('button', { name: /Download prompt file/ }).click();
    const file = await copilot;
    expect(file.suggestedFilename()).toBe('product-discovery.prompt.md');
    expect(readFileSync((await file.path())!, 'utf8')).toMatch(/^---\nmode: agent\n/);

    await card.getByRole('button', { name: 'Claude Code', exact: true }).click();
    const skill = page.waitForEvent('download');
    await card.getByRole('button', { name: 'Download Claude skill (.zip)' }).click();
    const download = await skill;
    expect(download.suggestedFilename()).toBe('flowark-product-discovery.zip');
    const names = zipEntries(readFileSync((await download.path())!));
    expect(names).toContain('flowark-product-discovery/SKILL.md');
    expect(names).toContain('flowark-product-discovery/references/common-00-golden-rules.md');
    expect(names).toContain('flowark-product-discovery/references/90-output-contract.md');
    expect(names.every((n) => n.startsWith('flowark-product-discovery/'))).toBe(true);

    await card.getByRole('button', { name: 'Cursor', exact: true }).click();
    await expect(card.getByTestId('how-to-run')).toContainText('.cursor/rules/flowark-product-discovery.mdc');
    const cursor = page.waitForEvent('download');
    await card.getByRole('button', { name: /Download Cursor rule/ }).click();
    const rule = await cursor;
    expect(rule.suggestedFilename()).toBe('flowark-product-discovery.mdc');
    expect(readFileSync((await rule.path())!, 'utf8')).toContain('alwaysApply: false');

    const context = page.waitForEvent('download');
    await card.getByRole('button', { name: /Download context/ }).click();
    const document = JSON.parse(readFileSync((await (await context).path())!, 'utf8'));
    expect(document.version).toBe('flowark/v1');
    expect(document.systems.length).toBeGreaterThan(0);
  });

  test('the API serves the same bytes as the download, and the other pages have no AI card', async ({ page, request }) => {
    await open(page, '/setup');
    await page.getByRole('button', { name: '1. Set up with AI' }).click();
    const clicked = page.waitForEvent('download');
    await page.getByTestId('setup-with-ai').getByRole('button', { name: /Download prompt file/ }).click();
    const downloaded = readFileSync((await (await clicked).path())!);
    const served = await request.get(`${API}/onboarding/prompts/product-discovery/copilot`);
    expect(served.status()).toBe(200);
    expect(downloaded.equals(await served.body())).toBe(true);
    expect((await request.get(`${API}/onboarding/prompts/nothing/claude`)).status()).toBe(404);
    expect((await request.get(`${API}/onboarding/prompts/systems-discovery/copilot`)).status()).toBe(404);

    for (const path of ['/platforms', '/systems', '/workflows']) {
      await open(page, path);
      await expect(page.getByText('Discover with AI')).toHaveCount(0);
      await expect(page.getByText('Extract a workflow with AI')).toHaveCount(0);
    }
    expect(DEMO).toBeTruthy();
  });
});
