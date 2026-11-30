import { readFileSync } from 'node:fs';
import { expect, test, type Page } from '@playwright/test';
import { API, get, open } from './helpers';

interface Status { databaseProduct: string; persistence: string; totalRows: number; totalTables: number; tables: Array<{ name: string; rows: number }> }

async function download(page: Page, _what?: string) {
  const event = page.waitForEvent('download');
  await page.getByRole('button', { name: 'Download .sql' }).click();
  const file = await event;
  return { name: file.suggestedFilename(), text: readFileSync((await file.path())!, 'utf8') };
}

test.describe('Data export', () => {
  test('the page says the data is in memory, warns about it, and lists what it holds', async ({ page, request }) => {
    const status = await get<Status>(request, '/export/status');
    await open(page, '/export');
    await expect(page.getByTestId('trial-warning')).toContainText('Your data is stored in memory');
    const card = page.getByTestId('export-status');
    await expect(card).toContainText('H2, in memory');
    await expect(card).toContainText('Not persisted');
    await expect(card).toContainText(`${status.totalRows} rows in ${status.totalTables} tables`);
    await expect(page.getByRole('link', { name: 'Data export' })).toBeVisible();
  });

  for (const target of ['postgresql', 'mysql', 'oracle'] as const) {
    test(`a ${target} script is downloaded with its name, header and checksum`, async ({ page }) => {
      await open(page, '/export');
      await page.getByRole('radio', { name: new RegExp(target === 'mysql' ? 'MySQL and variants' : target, 'i') }).check();
      await expect(page.getByTestId('summary-bar')).toContainText(new RegExp(`${target === 'postgresql' ? 'PostgreSQL' : target === 'mysql' ? 'MySQL' : 'Oracle'} syntax, data only`));
      const { name, text } = await download(page, target);
      expect(name).toMatch(new RegExp(`^flowark-export-\\d{4}-\\d{2}-\\d{2}-${target}\\.sql$`));
      expect(text.split('\n')[0]).toBe('-- Flowark data export');
      expect(text).toContain(`Target: ${target === 'postgresql' ? 'PostgreSQL' : target === 'mysql' ? 'MySQL' : 'Oracle'}`);
      expect(text).toMatch(/-- Checksum \(SHA-256 of everything above\): [0-9a-f]{64}\n$/);
      expect(text).toContain('INSERT INTO');
      expect(text).not.toContain('CREATE TABLE');
    });
  }

  test('schema and data adds the tables and the migration history; data only does not', async ({ page }) => {
    await open(page, '/export');
    const data = await download(page, 'data');
    await page.getByRole('radio', { name: /Schema and data/ }).check();
    await expect(page.getByTestId('summary-bar')).toContainText('schema and data');
    const full = await download(page, 'full');
    expect(data.text).not.toContain('CREATE TABLE');
    expect(full.text).toContain('CREATE TABLE "organizations"');
    expect(full.text).toContain('flyway_schema_history');
    expect(full.text.length).toBeGreaterThan(data.text.length);
  });

  test('the preview shows the rows per table the API reports and the loading steps follow the database', async ({ page, request }) => {
    const status = await get<Status>(request, '/export/status');
    await open(page, '/export');
    await expect(page.getByRole('button', { name: 'Preview script' })).toBeEnabled();
    await page.getByRole('button', { name: 'Preview script' }).click();
    const script = page.getByLabel('Script preview');
    await expect(script).toContainText('-- Flowark data export');
    await expect(script).toContainText('-- End of export');
    for (const table of status.tables) {
      const row = page.getByRole('row').filter({ has: page.getByRole('cell', { name: table.name, exact: true }) });
      await expect(row).toContainText(String(table.rows));
    }
    await expect(page.getByRole('row').filter({ hasText: 'Total' })).toContainText(String(status.totalRows));

    await page.getByRole('button', { name: 'How do I load it?' }).click();
    await expect(page.getByTestId('loading-title')).toHaveText('Moving to PostgreSQL');
    await expect(page.getByTestId('loading-postgresql')).toContainText('-v ON_ERROR_STOP=1');
    await page.getByRole('tab', { name: 'Oracle' }).click();
    await expect(page.getByTestId('loading-oracle')).toContainText('sqlplus');
    await expect(page.getByTestId('utc-note')).toContainText('time zone UTC');
  });

  test('the API refuses a target that is not postgresql, mysql or oracle', async ({ request }) => {
    const bad = await request.get(`${API}/export/script?target=sqlite`);
    expect(bad.status()).toBe(400);
    expect((await bad.json()).details[0].field).toBe('target');
  });

  test('Investigate and the other screens show no export warning', async ({ page }) => {
    for (const path of ['/investigate', '/systems', '/organizations']) {
      await open(page, path);
      await expect(page.getByTestId('trial-warning')).toHaveCount(0);
      await expect(page.getByText('Your data is stored in memory')).toHaveCount(0);
    }
  });
});
