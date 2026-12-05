import type { InvestigationMode, ProductDto, ProductRequest } from '../api/types';

/** The three ways a product can work (Setup, step 3). The wire values keep their names; the labels are what people read. */
export const MODES: Array<{ id: InvestigationMode; label: string; available: boolean }> = [
  { id: 'links_only', label: 'Links-Only', available: true },
  { id: 'ai_assisted', label: 'AI Assisted', available: true },
  { id: 'ai_assisted_rca', label: 'AI Assisted RCA', available: false },
];

export const modeLabel = (mode?: InvestigationMode): string => MODES.find((m) => m.id === (mode ?? 'links_only'))?.label ?? 'Links-Only';

/** True when Flowark may read the product's tools itself and answer in plain words (everything above Links-Only). */
export const readsTools = (mode?: InvestigationMode): boolean => (mode ?? 'links_only') !== 'links_only';

/** The product as a save request with another mode; everything else stays as it is. */
export function withMode(product: ProductDto, mode: InvestigationMode): ProductRequest {
  return {
    name: product.name,
    description: product.description ?? undefined,
    investigationModeDefault: mode,
    defaultEnvironmentId: product.defaultEnvironmentId ?? null,
    defaultToolId: product.defaultToolId ?? null,
    ...(product.attributes ? { attributes: product.attributes } : {}),
    ...(product.dashboards ? { dashboards: product.dashboards } : {}),
    ...(product.metadata ? { metadata: product.metadata } : {}),
  };
}
