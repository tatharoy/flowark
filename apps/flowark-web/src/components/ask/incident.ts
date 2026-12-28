import type { AgentAnswer, AgentFinding } from '../../api/askTypes';

export interface IncidentDraft {
  title: string;
  text: string;
}

const LABEL: Record<AgentFinding['status'], string> = {
  ok: 'OK', failed: 'Failed', affected: 'Affected', unknown: 'Unknown', not_applicable: 'Not read', not_reached: 'Not reached', not_checked: 'Not checked', info: 'Info',
};
const CONF = { confirmed: 'Confirmed', inferred: 'Inferred', unknown: 'Unknown' } as const;

const name = (f: AgentFinding) => f.systemName ?? `System ${f.systemId}`;
const line = (f: AgentFinding) => `- ${name(f)} (${LABEL[f.status]}, ${CONF[f.confidence]}): ${f.reason ?? f.summary}`;

/** Drafts an incident summary from one answer. Text only: Flowark does not post it anywhere. */
export function draftIncident(answer: AgentAnswer): IncidentDraft {
  const rows = answer.systems ?? [];
  const failed = rows.filter((f) => f.status === 'failed' || f.status === 'affected');
  const ok = rows.filter((f) => f.status === 'ok');
  // systems judged from dashboards with none attached: neutral, never a problem and never "not checked"
  const notRead = rows.filter((f) => f.status === 'not_applicable');
  const unchecked = rows.filter((f) => f.status === 'unknown' || f.status === 'not_checked' || f.status === 'not_reached');
  const handed = rows.filter((f) => f.contact);
  const sources = [...new Set(rows.flatMap((f) => (f.sources ?? []).map((s) => `${s.tool} (${s.kind})`)))];
  const parts: string[] = [];
  const found = rows.filter((f) => f.status === 'info');
  if (found.length) parts.push(`Found:\n${found.map((f) => `- ${name(f)}: ${f.summary}`).join('\n')}`);
  if (!failed.length && answer.verdict !== 'unclear' && answer.verdict !== 'info') {
    parts.push('No failure found.');
    if (ok.length) parts.push(`Checked: ${ok.map(name).join(', ')}.`);
  }
  if (answer.impact) parts.push(`Impact: ${answer.impact}`);
  if (failed.length) parts.push(`What failed:\n${failed.map(line).join('\n')}`);
  if (answer.cause) parts.push(`Likely cause${answer.causeConfidence ? ` (${CONF[answer.causeConfidence]})` : ''}: ${answer.cause}`);
  if (sources.length) parts.push(`Evidence: ${sources.join(', ')}.`);
  if (handed.length) {
    parts.push(`Handed over to:\n${handed.map((f) => {
      const c = f.contact!;
      const who = [c.escalationChannel, c.pointOfContact].filter(Boolean).join(', ');
      return `- ${c.ownerTeam ?? 'the owning team'}${who ? ` (${who})` : ''}: ${name(f)}${f.reason ? `, ${f.reason}` : ''}. Flowark did not look inside that system.`;
    }).join('\n')}`);
  }
  if (unchecked.filter((f) => !f.contact).length) parts.push(`Not checked: ${unchecked.filter((f) => !f.contact).map(name).join(', ')}.`);
  if (notRead.length) parts.push(`Not read: ${notRead.map(name).join(', ')} (no logs expected; attach a system dashboard to see their health).`);
  if ((answer.assumptions ?? []).length) parts.push(`Assumed: ${(answer.assumptions ?? []).join(', ')}.`);
  return { title: answer.headline, text: parts.join('\n\n') };
}

export const asMarkdown = (d: IncidentDraft): string => `# ${d.title}\n\n${d.text}\n`;
