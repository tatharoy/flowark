import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { ExportPreviewDto, ExportStatusDto } from '../api/types';
import { ExportPage } from './ExportPage';
import { InvestigatePage } from './InvestigatePage';
import { ENVS, PLATFORMS, SYSTEMS, TOOLS, WORKFLOWS, mockApi, renderPage } from '../test/helpers';

const TABLES = [
  { name: 'organizations', rows: 1 }, { name: 'products', rows: 2 }, { name: 'environments', rows: 3 }, { name: 'tools', rows: 8 },
  { name: 'platforms', rows: 7 }, { name: 'systems', rows: 17 }, { name: 'workflows', rows: 6 },
];

const MEMORY: ExportStatusDto = {
  databaseProduct: 'H2', databaseVersion: '2.3.232', persistence: 'memory', trialDatabase: true, location: 'jdbc:h2:mem:flowark',
  profiles: 'default', schemaVersion: '13', flowarkVersion: '0.1.0-SNAPSHOT', demoData: true, tables: TABLES, totalRows: 44, totalTables: 7,
};
const SERVER: ExportStatusDto = { ...MEMORY, databaseProduct: 'PostgreSQL', databaseVersion: '17.2', persistence: 'server', trialDatabase: false,
  location: 'jdbc:postgresql://db:5432/flowark', profiles: 'postgres', demoData: false };
const FILE: ExportStatusDto = { ...MEMORY, databaseProduct: 'SQLite', persistence: 'file', location: 'jdbc:sqlite:./flowark.db' };

const preview = (target: string, content: string, extra: Partial<ExportPreviewDto> = {}): ExportPreviewDto => ({
  target: target as ExportPreviewDto['target'], content: content as ExportPreviewDto['content'],
  fileName: `flowark-export-2026-11-28-${target}.sql`, rows: 44, tables: 7, bytes: 145_412, checksum: '9f2c41d8e07b3a5c1d6e8f0a2b4c6d8e0f1a3b5c7d9e1f2a4b6c8d0e2f4a6b8',
  head: `-- Flowark data export\n-- Target: ${target} | Content: ${content}\nBEGIN;\n`, tail: 'COMMIT;\n\n-- End of export | Rows: 44\n', truncated: true,
  tableCounts: TABLES, ...extra,
});

const sql = (body: string) => new Response(body, { status: 200, headers: { 'Content-Type': 'application/sql' } });
const read = (blob: Blob) => new Promise<string>((resolve) => { const r = new FileReader(); r.onload = () => resolve(String(r.result)); r.readAsText(blob); });

function api(status: ExportStatusDto = MEMORY) {
  return mockApi([
    ['GET', /\/export\/status$/, status],
    ['GET', /\/export\/preview\?/, (c: { url: string }) => {
      const q = new URL(c.url, 'http://x').searchParams;
      return preview(q.get('target')!, q.get('content') ?? 'data');
    }],
    ['GET', /\/export\/script\?/, (c: { url: string }) => sql(`-- script ${new URL(c.url, 'http://x').search}\nSELECT 1;\n`)],
    ['GET', /\/environments$/, ENVS], ['GET', /\/tools$/, TOOLS], ['GET', /\/platforms$/, PLATFORMS],
    ['GET', /\/systems(\?|$)/, SYSTEMS], ['GET', /\/workflows(\?|$)/, WORKFLOWS],
  ]);
}

describe('ExportPage', () => {
  const saved: Array<{ name: string; blob: Blob }> = [];

  beforeEach(() => {
    saved.length = 0;
    vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: (blob: Blob) => { saved.push({ name: '', blob }); return `blob:${saved.length}`; }, revokeObjectURL: () => undefined }));
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      saved[saved.length - 1].name = this.download;
    });
  });
  afterEach(() => vi.restoreAllMocks());

  it('shouldShowWhereTheDataIsNowAndWarnForAnInMemoryDatabase', async () => {
    api();
    renderPage(<ExportPage />);
    const warning = await screen.findByTestId('trial-warning');
    expect(warning).toHaveTextContent('Your data is stored in memory.');
    expect(warning).toHaveTextContent('lost when Flowark stops');
    const card = screen.getByTestId('export-status');
    expect(within(card).getByText('H2, in memory')).toBeInTheDocument();
    expect(within(card).getByText('Not persisted')).toBeInTheDocument();
    expect(card).toHaveTextContent('jdbc:h2:mem:flowark · profile: default');
    expect(card).toHaveTextContent('17 systems');
    expect(card).toHaveTextContent('44 rows in 7 tables');
    expect(card).toHaveTextContent('Yes: the demo products were loaded at start');
  });

  it('shouldWarnForAFileDatabaseThatIsOnlyForTryingFlowark', async () => {
    api(FILE);
    renderPage(<ExportPage />);
    expect(await screen.findByTestId('trial-warning')).toHaveTextContent('meant for trying Flowark');
    expect(screen.getByText('Not persisted')).toBeInTheDocument();
  });

  it('shouldNotWarnForAServerDatabaseAndShowItAsPersisted', async () => {
    api(SERVER);
    renderPage(<ExportPage />);
    const card = await screen.findByTestId('export-status');
    expect(within(card).getByText('Persisted')).toBeInTheDocument();
    expect(within(card).getByText('PostgreSQL')).toBeInTheDocument();
    expect(screen.queryByTestId('trial-warning')).not.toBeInTheDocument();
    expect(card).not.toHaveTextContent('Demo data');
  });

  it('shouldOfferOnlyPostgresqlMysqlAndOracleAndTheTwoContents', async () => {
    api();
    renderPage(<ExportPage />);
    await screen.findByTestId('export-status');
    const targets = within(screen.getByRole('radiogroup', { name: 'Target database' }));
    expect(targets.getAllByRole('radio')).toHaveLength(3);
    expect(targets.getByText('MySQL and variants')).toBeInTheDocument();
    expect(targets.getByText(/MariaDB 10.6 or later/)).toBeInTheDocument();
    expect(targets.queryByText('SQLite')).not.toBeInTheDocument();
    expect(screen.getByLabelText(/Data only/)).toBeChecked();
    expect(screen.getByText(/records Flowark's migration history/)).toBeInTheDocument();
    expect(screen.getByText(/never contains a secret/)).toBeInTheDocument();
  });

  it('shouldAskForANewPreviewWithTheChosenTargetAndContent', async () => {
    const { calls } = api();
    renderPage(<ExportPage />);
    const bar = await screen.findByTestId('summary-bar');
    await waitFor(() => expect(bar).toHaveTextContent('44 rows · 7 tables · about 142 KB'));
    expect(bar).toHaveTextContent('PostgreSQL syntax, data only');
    await userEvent.click(screen.getByLabelText(/Oracle/));
    await userEvent.click(screen.getByLabelText(/Schema and data/));
    await waitFor(() => expect(bar).toHaveTextContent('Oracle syntax, schema and data'));
    const previews = calls.filter((c) => c.url.includes('/export/preview'));
    expect(previews[0].url).toContain('target=postgresql');
    expect(previews[0].url).toContain('content=data');
    expect(previews.some((c) => c.url.includes('target=oracle') && c.url.includes('content=full'))).toBe(true);
  });

  it('shouldDownloadTheScriptForTheChosenTargetAndContentUnderTheNameFromThePreview', async () => {
    const { calls } = api();
    renderPage(<ExportPage />);
    await userEvent.click(await screen.findByLabelText(/MySQL and variants/));
    await userEvent.click(screen.getByLabelText(/Schema and data/));
    await waitFor(() => expect(screen.getByTestId('summary-bar')).toHaveTextContent('MySQL syntax, schema and data'));
    await userEvent.click(screen.getByRole('button', { name: 'Download .sql' }));
    await waitFor(() => expect(saved).toHaveLength(1));
    expect(saved[0].name).toBe('flowark-export-2026-11-28-mysql.sql');
    expect(await read(saved[0].blob)).toContain('SELECT 1;');
    const script = calls.find((c) => c.url.includes('/export/script'))!;
    expect(script.url).toContain('target=mysql');
    expect(script.url).toContain('content=full');
  });

  it('shouldCopyTheScriptToTheClipboard', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });
    api();
    renderPage(<ExportPage />);
    await userEvent.click(await screen.findByRole('button', { name: 'Copy to clipboard' }));
    await waitFor(() => expect(writeText).toHaveBeenCalledWith(expect.stringContaining('SELECT 1;')));
    expect(writeText.mock.calls[0][0]).toContain('target=postgresql');
    expect(await screen.findByRole('button', { name: 'Copied!' })).toBeInTheDocument();
  });

  it('shouldPreviewTheStartAndEndOfTheScriptAndTheRowsPerTable', async () => {
    api();
    renderPage(<ExportPage />);
    await waitFor(() => expect(screen.getByRole('button', { name: 'Preview script' })).toBeEnabled());
    await userEvent.click(screen.getByRole('button', { name: 'Preview script' }));
    const box = await screen.findByTestId('export-preview');
    const script = within(box).getByLabelText('Script preview');
    expect(script).toHaveTextContent('-- Flowark data export');
    expect(script).toHaveTextContent('BEGIN;');
    expect(script).toHaveTextContent('…');
    expect(script).toHaveTextContent('-- End of export | Rows: 44');
    expect(box).toHaveTextContent('flowark-export-2026-11-28-postgresql.sql · 142 KB');
    expect(box).toHaveTextContent('sha256:9f2c41d8');
    const rows = within(screen.getByRole('table'));
    expect(rows.getByText('systems').closest('tr')).toHaveTextContent('17');
    expect(rows.getByText('Total').closest('tr')).toHaveTextContent('44');
    await userEvent.click(screen.getByRole('button', { name: '← Change what to export' }));
    expect(await screen.findByRole('radiogroup', { name: 'Target database' })).toBeInTheDocument();
  });

  it('shouldNotShowAnEllipsisWhenTheWholeScriptIsInThePreview', async () => {
    mockApi([
      ['GET', /\/export\/status$/, MEMORY],
      ['GET', /\/export\/preview\?/, preview('postgresql', 'data', { truncated: false, head: 'A\n', tail: 'B\n' })],
    ]);
    renderPage(<ExportPage />);
    await waitFor(() => expect(screen.getByRole('button', { name: 'Preview script' })).toBeEnabled());
    await userEvent.click(screen.getByRole('button', { name: 'Preview script' }));
    expect(within(await screen.findByLabelText('Script preview')).queryByText(/…/)).not.toBeInTheDocument();
  });

  it('shouldExplainHowToLoadIntoPostgresqlWithoutTheOneTransactionFlagOfPsql', async () => {
    api();
    renderPage(<ExportPage />);
    await waitFor(() => expect(screen.getByRole('button', { name: 'Preview script' })).toBeEnabled());
    await userEvent.click(screen.getByRole('button', { name: 'Preview script' }));
    await userEvent.click(await screen.findByRole('button', { name: 'How do I load it?' }));
    expect(screen.getByTestId('loading-title')).toHaveTextContent('Moving to PostgreSQL');
    const guide = screen.getByTestId('loading-postgresql');
    expect(guide).toHaveTextContent('psql -U flowark -d flowark -v ON_ERROR_STOP=1 < flowark-export-2026-11-28-postgresql.sql');
    expect(guide).toHaveTextContent('-v ON_ERROR_STOP=1 -f flowark-export-2026-11-28-postgresql.sql');
    expect(guide.textContent).not.toMatch(/ -1[ <]/);
    expect(within(guide).getByText('Start Flowark on it once')).toBeInTheDocument();
    expect(guide).toHaveTextContent('profile');
    expect(guide).toHaveTextContent('row counts match the Preview');
    expect(screen.getByTestId('utc-note')).toHaveTextContent('time zone UTC');
  });

  it('shouldShowTheMysqlAndOracleLoadingStepsAndSkipTheFirstStartForSchemaAndData', async () => {
    api();
    renderPage(<ExportPage />);
    await userEvent.click(await screen.findByLabelText(/Schema and data/));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Preview script' })).toBeEnabled());
    await waitFor(() => expect(screen.getByTestId('summary-bar')).toHaveTextContent('schema and data'));
    await userEvent.click(screen.getByRole('button', { name: 'Preview script' }));
    await userEvent.click(await screen.findByRole('button', { name: 'How do I load it?' }));
    await userEvent.click(screen.getByRole('tab', { name: 'MySQL and variants' }));
    const mysql = screen.getByTestId('loading-mysql');
    expect(mysql).toHaveTextContent('mysql --host db.acme.internal -u flowark -p --database flowark < flowark-export-2026-11-28-postgresql.sql');
    expect(mysql).toHaveTextContent('mariadb');
    expect(within(mysql).queryByText('Start Flowark on it once')).not.toBeInTheDocument();
    expect(screen.getByTestId('utc-note')).toHaveTextContent('Flowark stores UTC times');
    await userEvent.click(screen.getByRole('tab', { name: 'Oracle' }));
    const oracle = screen.getByTestId('loading-oracle');
    expect(oracle).toHaveTextContent('sqlplus flowark@//db.acme.internal:1521/FREEPDB1 @flowark-export-2026-11-28-postgresql.sql');
    expect(screen.getByTestId('loading-title')).toHaveTextContent('Moving to Oracle');
    expect(screen.getByTestId('utc-note')).toBeInTheDocument();
  });

  it('shouldStartFlowarkOnTheEmptyDatabaseFirstForDataOnlyOnMysqlAndOracle', async () => {
    api();
    renderPage(<ExportPage />);
    await userEvent.click(await screen.findByLabelText(/MySQL and variants/));
    await waitFor(() => expect(screen.getByTestId('summary-bar')).toHaveTextContent('MySQL syntax'));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Preview script' })).toBeEnabled());
    await userEvent.click(screen.getByRole('button', { name: 'Preview script' }));
    await userEvent.click(await screen.findByRole('button', { name: 'How do I load it?' }));
    expect(screen.getByTestId('loading-title')).toHaveTextContent('Moving to MySQL');
    const mysql = screen.getByTestId('loading-mysql');
    expect(within(mysql).getByText('Start Flowark on it once')).toBeInTheDocument();
    expect(mysql).toHaveTextContent('FLOWARK_DB_URL=jdbc:mariadb://');
    await userEvent.click(screen.getByRole('tab', { name: 'Oracle' }));
    expect(screen.getByTestId('loading-oracle')).toHaveTextContent('FLOWARK_ORACLE_SERVICE');
  });

  it('shouldShowNoExportWarningOnTheInvestigatePage', async () => {
    api();
    renderPage(<InvestigatePage />, '/?mode=fields');
    await screen.findByRole('option', { name: 'Payment Processing' });
    expect(screen.queryByTestId('trial-warning')).not.toBeInTheDocument();
    expect(screen.queryByText(/stored in memory/)).not.toBeInTheDocument();
  });
});
