import type { AttributeCheckItem, AttributeCheckResult, AttributeCheckStatus } from '../../api/types';

/** What the page knows about the check of one system: not asked yet (no entry), in a queue, running, answered or failed to ask. */
export type CheckRow = { state: 'waiting' | 'checking' | 'done' | 'error'; result?: AttributeCheckResult; error?: unknown };

export const WINDOWS: Array<[number, string]> = [[60, 'Last hour'], [1440, 'Last 24 hours'], [10080, 'Last 7 days']];
export const CHECK_LABEL: Record<AttributeCheckStatus, string> = { found: 'Logs found', none: 'Nothing found', failed: 'Failed', not_checked: 'Not checked' };
export const CHECK_BADGE: Record<AttributeCheckStatus, string> = { found: 'ok', none: 'warn', failed: 'err', not_checked: '' };
/** How many systems are checked at the same time: enough to feel quick, few enough not to load the tool. */
export const AT_A_TIME = 3;

export const checkText = (c: AttributeCheckItem): string =>
  `${CHECK_LABEL[c.status]}${c.status === 'found' && c.count != null ? ` (${c.count.toLocaleString()})` : ''}`;

/** A search that ran and found nothing, or that the tool refused: the attributes need attention. */
export const isProblem = (row?: CheckRow): boolean =>
  !!row && (row.state === 'error' || (row.result?.checks ?? []).some((c) => c.status === 'none' || c.status === 'failed'));

/** The first tool whose search found nothing or failed: the one a sample should be pasted for. */
export const problemTool = (row?: CheckRow): AttributeCheckItem | undefined =>
  (row?.result?.checks ?? []).find((c) => c.status === 'none' || c.status === 'failed');
