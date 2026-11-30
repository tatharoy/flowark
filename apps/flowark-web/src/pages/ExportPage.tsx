import { useState } from 'react';
import { api } from '../api/client';
import { useExportPreview, useExportStatus } from '../api/hooks';
import type { ExportContent, ExportPreviewDto, ExportStatusDto, ExportTarget } from '../api/types';
import { saveFile } from '../components/DiscoverWithAi';
import { Empty, ErrorAlert, PageHead } from '../components/common';

const TARGETS: Array<{ id: ExportTarget; label: string; text: string }> = [
  { id: 'postgresql', label: 'PostgreSQL', text: 'PostgreSQL 14 or later, including Amazon RDS, Azure Database and Cloud SQL.' },
  { id: 'mysql', label: 'MySQL and variants', text: 'MySQL 8, MariaDB 10.6 or later, Amazon Aurora MySQL, Percona Server.' },
  { id: 'oracle', label: 'Oracle', text: 'Oracle Database 19c or later, including Autonomous Database.' },
];

const SHORT_NAME: Record<ExportTarget, string> = { postgresql: 'PostgreSQL', mysql: 'MySQL', oracle: 'Oracle' };

const COUNTED = [
  ['organizations', 'organization', 'organizations'],
  ['products', 'product', 'products'],
  ['environments', 'environment', 'environments'],
  ['tools', 'tool', 'tools'],
  ['platforms', 'platform', 'platforms'],
  ['systems', 'system', 'systems'],
  ['workflows', 'workflow', 'workflows'],
] as const;

function size(bytes: number) {
  return bytes < 1024 ? `${bytes} B` : bytes < 1024 * 1024 ? `${Math.round(bytes / 1024)} KB` : `${(bytes / 1024 / 1024).toFixed(1)} MB`;
}

const plural = (n: number, one: string, many: string) => `${n} ${n === 1 ? one : many}`;

function persistenceLabel(status: ExportStatusDto) {
  return status.persistence === 'memory' ? 'in memory' : status.persistence === 'file' ? 'file' : '';
}

/** The warning of this page: shown only for a database that is meant for trying Flowark. */
function TrialWarning({ status }: { status: ExportStatusDto }) {
  if (!status.trialDatabase) return null;
  return (
    <div className="alert warn" role="alert" data-testid="trial-warning">
      {status.persistence === 'memory' ? (
        <><strong>Your data is stored in memory.</strong> It is lost when Flowark stops. Export it, then load it into a database that persists.</>
      ) : (
        <><strong>This database is meant for trying Flowark.</strong> Export your data and load it into a production database.</>
      )}
    </div>
  );
}

function WhereNow({ status }: { status: ExportStatusDto }) {
  const rows = (name: string) => status.tables.find((t) => t.name === name)?.rows ?? 0;
  return (
    <div className="card" data-testid="export-status">
      <h2 className="big">Where your data is now</h2>
      <dl className="kv">
        <dt>Database</dt>
        <dd>
          <strong>{status.databaseProduct}{persistenceLabel(status) ? `, ${persistenceLabel(status)}` : ''}</strong>{' '}
          {status.persistence === 'server' ? <span className="badge ok">Persisted</span> : <span className="badge warn">Not persisted</span>}
        </dd>
        <dt>Connection</dt>
        <dd className="mono">{status.location} · profile: {status.profiles}</dd>
        <dt>Schema version</dt>
        <dd>{status.schemaVersion} (Flowark {status.flowarkVersion})</dd>
        <dt>Holds</dt>
        <dd>
          <div className="counts">
            {COUNTED.map(([name, one, many]) => <span key={name}><b>{rows(name)}</b> {rows(name) === 1 ? one : many}</span>)}
            <span><b>{status.totalRows}</b> rows in <b>{status.totalTables}</b> tables</span>
          </div>
        </dd>
        {status.demoData && (
          <>
            <dt>Demo data</dt>
            <dd>Yes: the demo products were loaded at start, and are exported with everything else.</dd>
          </>
        )}
      </dl>
    </div>
  );
}

// ---- screen 1: choose and download -------------------------------------------------------------------------------

function Choose({ target, content, setTarget, setContent, preview, onPreview, onDownload, onCopy, busy, copied }: {
  target: ExportTarget;
  content: ExportContent;
  setTarget: (t: ExportTarget) => void;
  setContent: (c: ExportContent) => void;
  preview: ExportPreviewDto | undefined;
  onPreview: () => void;
  onDownload: () => void;
  onCopy: () => void;
  busy: string | null;
  copied: boolean;
}) {
  return (
    <>
      <div className="card stack">
        <h2 className="big">1. Where will you load it?</h2>
        <p className="muted small" style={{ margin: 0 }}>Production-grade relational databases only. The statements follow the chosen database&apos;s syntax.</p>
        <div className="radio-cards" role="radiogroup" aria-label="Target database">
          {TARGETS.map((t) => (
            <label key={t.id} className={`radio-card${target === t.id ? ' selected' : ''}`}>
              <input type="radio" name="target" value={t.id} checked={target === t.id} onChange={() => setTarget(t.id)} />
              <span><strong>{t.label}</strong><small>{t.text}</small></span>
            </label>
          ))}
        </div>
      </div>

      <div className="card stack">
        <h2 className="big">2. What the script contains</h2>
        <div className="radio-cards" role="radiogroup" aria-label="Script content">
          <label className={`radio-card${content === 'data' ? ' selected' : ''}`}>
            <input type="radio" name="content" value="data" checked={content === 'data'} onChange={() => setContent('data')} />
            <span>
              <strong>Data only <span className="badge ok">Recommended</span></strong>
              <small>The target already has Flowark&apos;s tables: start Flowark on it once and it creates them. The script only inserts rows.</small>
            </span>
          </label>
          <label className={`radio-card${content === 'full' ? ' selected' : ''}`}>
            <input type="radio" name="content" value="full" checked={content === 'full'} onChange={() => setContent('full')} />
            <span>
              <strong>Schema and data</strong>
              <small>The script also creates the tables and records Flowark&apos;s migration history, so a completely empty database works and Flowark does not migrate it again. Tied to this Flowark version.</small>
            </span>
          </label>
        </div>
        <div className="note">
          Always included: <b>everything in the current database</b>, every row with its original id, in one transaction (all rows load,
          or none do), and the id counters reset afterwards. The export never contains a secret: secrets belong in your company&apos;s vault,
          not in the database.
        </div>
      </div>

      <div className="summary-bar" data-testid="summary-bar">
        <div>
          <strong>{preview ? `${preview.rows} rows · ${preview.tables} tables · about ${size(preview.bytes)}` : 'Preparing the script…'}</strong>
          <div className="muted small">
            Everything in the database, {SHORT_NAME[target]} syntax, {content === 'data' ? 'data only' : 'schema and data'}
          </div>
        </div>
        <span className="spacer" />
        <button onClick={onPreview} disabled={!preview}>Preview script</button>
        <button onClick={onCopy} disabled={busy !== null}>{copied ? 'Copied!' : 'Copy to clipboard'}</button>
        <button className="primary" onClick={onDownload} disabled={busy !== null}>Download .sql</button>
      </div>
    </>
  );
}

// ---- screen 2: preview -------------------------------------------------------------------------------------------

function Preview({ preview, onBack, onLoad, onDownload, busy }: {
  preview: ExportPreviewDto;
  onBack: () => void;
  onLoad: () => void;
  onDownload: () => void;
  busy: boolean;
}) {
  return (
    <>
      <div className="card stack" data-testid="export-preview">
        <div className="row" style={{ justifyContent: 'space-between' }}>
          <h2 style={{ margin: 0 }}>
            Script <span className="muted small">{SHORT_NAME[preview.target]} · {preview.content === 'data' ? 'data only' : 'schema and data'}</span>
          </h2>
          <button className="primary" onClick={onDownload} disabled={busy}>Download .sql</button>
        </div>
        <pre className="script" aria-label="Script preview">
          {preview.head}
          {preview.truncated && <span className="c">{'\n…\n\n'}</span>}
          {preview.tail}
        </pre>
        <div className="muted small">
          {preview.fileName} · {size(preview.bytes)} · <span className="mono">sha256:{preview.checksum}</span>
        </div>
      </div>

      <div className="card">
        <h2 className="big">Rows per table</h2>
        <p className="muted small" style={{ margin: '0 0 8px' }}>
          After loading, open <b>Data export</b> on the new database: the same counts must appear.
        </p>
        <table>
          <thead><tr><th>Table</th><th className="num">Rows</th></tr></thead>
          <tbody>
            {preview.tableCounts.map((t) => (
              <tr key={t.name}><td className="mono">{t.name}</td><td className="num">{t.rows}</td></tr>
            ))}
          </tbody>
          <tfoot>
            <tr><td><strong>Total</strong> <span className="muted small">{plural(preview.tables, 'table', 'tables')}</span></td><td className="num"><strong>{preview.rows}</strong></td></tr>
          </tfoot>
        </table>
      </div>
      <div className="actions">
        <button onClick={onBack}>Back</button>
        <button className="primary" onClick={onLoad}>How do I load it?</button>
      </div>
    </>
  );
}

// ---- screen 3: how to load it ------------------------------------------------------------------------------------

function Cmd({ children }: { children: string }) {
  return <code className="cmd">{children}</code>;
}

function Step({ title, children }: { title: string; children?: React.ReactNode }) {
  return <li><strong>{title}</strong>{children}</li>;
}

function Loading({ preview, tab, setTab, onBack }: {
  preview: ExportPreviewDto;
  tab: ExportTarget;
  setTab: (t: ExportTarget) => void;
  onBack: () => void;
}) {
  const full = preview.content === 'full';
  const file = preview.fileName;
  const sum = `${size(preview.bytes)}. Checksum sha256:${preview.checksum.slice(0, 8)}…${preview.checksum.slice(-4)}`;
  const first = <Step title="Keep the script"><div className="muted small">{file}, {sum}</div></Step>;
  const once = (profile: string, env: string) => (
    <Step title="Start Flowark on it once">
      <div className="muted small">
        With the <span className="mono">{profile}</span> profile ({env}). Flowark creates its tables, then stop it. The database stays empty; demo data is off on this profile.
      </div>
    </Step>
  );
  const last = (name: string) => (
    <Step title="Start Flowark again and check">
      <div className="muted small">Open <b>Data export</b>: it says {name}, and the row counts match the Preview.</div>
    </Step>
  );
  return (
    <>
      <div className="row" style={{ justifyContent: 'space-between' }}>
        <h2 style={{ margin: 0 }} data-testid="loading-title">Moving to {SHORT_NAME[tab]}</h2>
        <button onClick={onBack}>← Data export</button>
      </div>
      <div className="tabs-mini" role="tablist">
        {TARGETS.map((t) => (
          <button key={t.id} role="tab" aria-selected={tab === t.id} className={tab === t.id ? 'on' : ''} onClick={() => setTab(t.id)}>{t.label}</button>
        ))}
      </div>
      <div className="card" data-testid={`loading-${tab}`}>
        <ol className="steps-col">
          {first}
          {tab === 'postgresql' && (
            <>
              <Step title={full ? 'Have an empty PostgreSQL database' : 'Start PostgreSQL'}>
                <div className="muted small">With the repository&apos;s Compose file (no demo data):</div>
                <Cmd>docker compose --profile postgres up -d db</Cmd>
              </Step>
              {!full && once('postgres', 'FLOWARK_PG_HOST, FLOWARK_PG_PORT, FLOWARK_PG_DB, FLOWARK_PG_USER, FLOWARK_PG_PASSWORD or FLOWARK_DB_URL')}
              <Step title="Load the script">
                <div className="muted small">One transaction: if anything fails, nothing is loaded.</div>
                <Cmd>{`docker compose --profile postgres exec -T db psql -U flowark -d flowark -v ON_ERROR_STOP=1 < ${file}`}</Cmd>
                <div className="muted small" style={{ marginTop: 6 }}>
                  Without Docker: <span className="mono">{`psql "postgresql://flowark@localhost:5432/flowark" -v ON_ERROR_STOP=1 -f ${file}`}</span>
                </div>
              </Step>
              {last('PostgreSQL')}
            </>
          )}
          {tab === 'mysql' && (
            <>
              <Step title={full ? 'Create an empty database and a user' : 'Create an empty database and a user, if you have none'}>
                <div className="muted small">On your MySQL, MariaDB or Aurora server:</div>
                <Cmd>{"CREATE DATABASE flowark CHARACTER SET utf8mb4;\nCREATE USER 'flowark'@'%' IDENTIFIED BY '…';\nGRANT ALL ON flowark.* TO 'flowark'@'%';"}</Cmd>
              </Step>
              {!full && once('mysql', 'FLOWARK_MYSQL_HOST, FLOWARK_MYSQL_PORT, FLOWARK_MYSQL_DB, FLOWARK_MYSQL_USER, FLOWARK_MYSQL_PASSWORD; for MariaDB set FLOWARK_DB_URL=jdbc:mariadb://host:3306/flowark')}
              <Step title="Load the script">
                <div className="muted small">Stops at the first error; the rows are in one transaction.</div>
                <Cmd>{`mysql --host db.acme.internal -u flowark -p --database flowark < ${file}`}</Cmd>
                <div className="muted small" style={{ marginTop: 6 }}>On MariaDB use <span className="mono">mariadb</span> in place of <span className="mono">mysql</span>.</div>
              </Step>
              {last('MySQL (or MariaDB)')}
            </>
          )}
          {tab === 'oracle' && (
            <>
              <Step title={full ? 'Create an empty schema user' : 'Create an empty schema user, if you have none'}>
                <div className="muted small">On your Oracle database:</div>
                <Cmd>{'CREATE USER flowark IDENTIFIED BY "…" QUOTA UNLIMITED ON users;\nGRANT CREATE SESSION, CREATE TABLE, CREATE SEQUENCE TO flowark;'}</Cmd>
              </Step>
              {!full && once('oracle', 'FLOWARK_ORACLE_HOST, FLOWARK_ORACLE_PORT, FLOWARK_ORACLE_SERVICE, FLOWARK_ORACLE_USER, FLOWARK_ORACLE_PASSWORD or FLOWARK_DB_URL')}
              <Step title="Load the script">
                <div className="muted small">Rolls back on the first error.</div>
                <Cmd>{`sqlplus flowark@//db.acme.internal:1521/FREEPDB1 @${file}`}</Cmd>
              </Step>
              {last('Oracle')}
            </>
          )}
        </ol>
      </div>
      <div className="note" data-testid="utc-note">
        Run the new Flowark with time zone UTC (<span className="mono">TZ=UTC</span> or <span className="mono">-Duser.timezone=UTC</span>; containers already do).
        Flowark stores UTC times, and a JVM in another zone shows them shifted.
      </div>
      <div className="note" style={{ marginTop: 12 }}>
        The export never contains a secret: keep them in your company&apos;s vault. The script has no demo-data switch: load it into a database with no data.
      </div>
    </>
  );
}

// ---- the page ----------------------------------------------------------------------------------------------------

export function ExportPage() {
  const status = useExportStatus();
  const [target, setTarget] = useState<ExportTarget>('postgresql');
  const [content, setContent] = useState<ExportContent>('data');
  const [view, setView] = useState<'choose' | 'preview' | 'loading'>('choose');
  const [loadTab, setLoadTab] = useState<ExportTarget>('postgresql');
  const preview = useExportPreview(target, content);
  const [busy, setBusy] = useState<string | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [copied, setCopied] = useState(false);

  const path = `/export/script?target=${target}&content=${content}`;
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
  const fileName = preview.data?.fileName ?? `flowark-export-${target}.sql`;
  const download = () => run('download', async () => saveFile(fileName, await api.blob(path)));
  const copy = () => run('copy', async () => {
    await navigator.clipboard.writeText(await api.text(path));
    setCopied(true);
    setTimeout(() => setCopied(false), 1500);
  });
  const choose = <T,>(set: (v: T) => void) => (v: T) => { set(v); setCopied(false); };

  if (status.isLoading) return <Empty>Loading…</Empty>;
  const current = preview.data;
  return (
    <div className="stack">
      {status.data && <TrialWarning status={status.data} />}
      <PageHead title="Data export" />
      <p className="muted">
        Export everything Flowark holds as a SQL script, to load into a database that keeps it. This is a one-time move of everything
        Flowark holds. Flowark only writes the script: it never connects to the database you load it into.
      </p>
      <ErrorAlert error={status.error ?? error ?? preview.error} />
      {view === 'choose' && (
        <>
          {status.data && <WhereNow status={status.data} />}
          <Choose
            target={target} content={content} setTarget={choose(setTarget)} setContent={choose(setContent)} preview={current}
            onPreview={() => setView('preview')} onDownload={download} onCopy={copy} busy={busy} copied={copied}
          />
        </>
      )}
      {view === 'preview' && current && (
        <>
          <div className="row"><button onClick={() => setView('choose')}>← Change what to export</button></div>
          <Preview
            preview={current} onBack={() => setView('choose')} onDownload={download} busy={busy !== null}
            onLoad={() => { setLoadTab(current.target); setView('loading'); }}
          />
        </>
      )}
      {view === 'loading' && current && <Loading preview={current} tab={loadTab} setTab={setLoadTab} onBack={() => setView('choose')} />}
    </div>
  );
}
