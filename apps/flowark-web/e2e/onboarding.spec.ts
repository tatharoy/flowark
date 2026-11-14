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

test.describe('Discover with AI', () => {
  test('the Workflows page downloads the workflows skill, the Copilot file and the product context', async ({ page }) => {
    await open(page, '/workflows');
    await expect(page.getByText('Extract a workflow with AI')).toHaveCount(0);
    const card = page.getByTestId('discover-workflows-discovery');
    await expect(card).toContainText('Run it after the systems discovery');

    const skill = page.waitForEvent('download');
    await card.getByRole('button', { name: 'Download Claude skill (.zip)' }).click();
    const download = await skill;
    expect(download.suggestedFilename()).toBe('flowark-workflows-discovery.zip');
    const names = zipEntries(readFileSync((await download.path())!));
    expect(names).toContain('flowark-workflows-discovery/SKILL.md');
    expect(names).toContain('flowark-workflows-discovery/references/common-00-golden-rules.md');
    expect(names.every((n) => n.startsWith('flowark-workflows-discovery/'))).toBe(true);

    const copilot = page.waitForEvent('download');
    await card.getByRole('button', { name: /Download for Copilot/ }).click();
    const file = await copilot;
    expect(file.suggestedFilename()).toBe('workflows-discovery.prompt.md');
    expect(readFileSync((await file.path())!, 'utf8')).toMatch(/^---\nmode: agent\n/);

    const context = page.waitForEvent('download');
    await card.getByRole('button', { name: /Download context/ }).click();
    const document = JSON.parse(readFileSync((await (await context).path())!, 'utf8'));
    expect(document.version).toBe('flowark/v1');
    expect(document.systems.length).toBeGreaterThan(0);
  });

  test('the Systems page offers the systems prompt, and the API serves the same bytes as the download', async ({ page, request }) => {
    await open(page, '/systems');
    await page.getByText('Discover with AI').first().click();
    const card = page.getByTestId('discover-systems-discovery');
    await expect(card).toBeVisible();
    await expect(page.getByTestId('discover-workflows-discovery')).toHaveCount(0);
    const clicked = page.waitForEvent('download');
    await card.getByRole('button', { name: /Download for Copilot/ }).click();
    const downloaded = readFileSync((await (await clicked).path())!);
    const served = await request.get(`${API}/onboarding/prompts/systems-discovery/copilot`);
    expect(served.status()).toBe(200);
    expect(downloaded.equals(await served.body())).toBe(true);
    expect((await request.get(`${API}/onboarding/prompts/nothing/claude`)).status()).toBe(404);
    expect(DEMO).toBeTruthy();
  });
});
