import { useRef, useState } from 'react';
import { checkSystemAttributes, useEnvironments, useSystems } from '../api/hooks';
import { PageHead } from '../components/common';
import { useProduct } from '../product';
import { readsTools } from '../utils/investigationMode';
import { SystemDetail } from './attributes/SystemDetail';
import { SystemList } from './attributes/SystemList';
import { AT_A_TIME, isProblem, type CheckRow } from './attributes/checks';

/**
 * Attributes & Tools, one page: every system with what the check found for it, and below it the system that is open: its
 * attributes, the search Flowark runs, and a paste box for one sample log that opens when nothing was found. The discovery
 * prompt has normally filled the attributes already; this page confirms them and fixes the few that are wrong.
 */
export function AttributesPage() {
  const { productId, product } = useProduct();
  const systems = useSystems(productId, { size: 200 }).data?.content ?? [];
  const environments = useEnvironments(productId).data ?? [];
  const reads = readsTools(product.investigationModeDefault);
  const [chosenEnvironment, setEnvironment] = useState<number | undefined>();
  const [windowMinutes, setWindowMinutes] = useState(1440);
  const [rows, setRows] = useState<Record<number, CheckRow>>({});
  const [running, setRunning] = useState(false);
  const [selected, setSelected] = useState<number | 'common'>('common');
  const run = useRef(0);
  const environmentId = chosenEnvironment ?? product.defaultEnvironmentId ?? environments[0]?.id;
  const open = typeof selected === 'number' ? systems.find((s) => s.id === selected) : undefined;
  // a system that is gone (another product was chosen) falls back to the common values
  const current: number | 'common' = typeof selected === 'number' && !open ? 'common' : selected;

  const ask = async (id: number, mine: number) => {
    if (!environmentId) return;
    setRows((r) => ({ ...r, [id]: { ...r[id], state: 'checking' } }));
    try {
      const result = await checkSystemAttributes(productId, id, { environmentId, windowMinutes });
      if (run.current === mine) setRows((r) => ({ ...r, [id]: { state: 'done', result } }));
    } catch (error) {
      if (run.current === mine) setRows((r) => ({ ...r, [id]: { state: 'error', error } }));
    }
  };

  const checkAll = async () => {
    if (!environmentId) return;
    const mine = ++run.current;
    const queue = systems.map((s) => s.id);
    setRows(Object.fromEntries(queue.map((id) => [id, { state: 'waiting' } as CheckRow])));
    setRunning(true);
    const results: Record<number, CheckRow> = {};
    const worker = async () => {
      for (;;) {
        const id = queue.shift();
        if (id === undefined || run.current !== mine) return;
        setRows((r) => ({ ...r, [id]: { state: 'checking' } }));
        try {
          const result = await checkSystemAttributes(productId, id, { environmentId, windowMinutes });
          results[id] = { state: 'done', result };
        } catch (error) {
          results[id] = { state: 'error', error };
        }
        if (run.current === mine) setRows((r) => ({ ...r, [id]: results[id] }));
      }
    };
    await Promise.all(Array.from({ length: AT_A_TIME }, worker));
    if (run.current !== mine) return;
    setRunning(false);
    // open the first system that needs attention, so the user lands where the work is
    const first = systems.find((s) => isProblem(results[s.id]));
    if (first) setSelected(first.id);
  };
  const stop = () => {
    run.current++;
    setRunning(false);
    setRows((r) => Object.fromEntries(Object.entries(r).filter(([, v]) => v.state === 'done' || v.state === 'error')));
  };
  const changeEnvironment = (id: number) => { stop(); setRows({}); setEnvironment(id); };
  const stale = (id: number) => setRows((r) => { const { [id]: _gone, ...rest } = r; return rest; });

  return (
    <div className="stack">
      <PageHead title="Attributes & Tools" />
      <p className="muted" style={{ marginTop: -8 }}>
        The fields each tool needs to find a system&apos;s logs. Setting up with AI fills them in; here you confirm them. Check all systems runs
        each system&apos;s search in your tool, read-only, and shows where nothing comes back. Fix those by pasting one sample log.
      </p>
      <SystemList
        systems={systems}
        environments={environments}
        environmentId={environmentId}
        onEnvironment={changeEnvironment}
        windowMinutes={windowMinutes}
        onWindow={(m) => { setWindowMinutes(m); setRows({}); }}
        rows={rows}
        running={running}
        reads={reads}
        onCheckAll={checkAll}
        onStop={stop}
        selected={current}
        onSelect={setSelected}
      />
      {environmentId ? (
        <SystemDetail
          key={`${String(current)}-${environmentId}`}
          systemId={current}
          systemName={open?.name}
          environmentId={environmentId}
          row={typeof current === 'number' ? rows[current] : undefined}
          reads={reads}
          checking={typeof current === 'number' && rows[current]?.state === 'checking'}
          onCheck={() => { if (typeof current === 'number') void ask(current, ++run.current); }}
          onCheckAll={() => { if (reads) void checkAll(); }}
          onChanged={() => { if (typeof current === 'number') stale(current); }}
        />
      ) : (
        <div className="empty">This product has no environment yet. Add one in Setup to see its attributes.</div>
      )}
    </div>
  );
}
