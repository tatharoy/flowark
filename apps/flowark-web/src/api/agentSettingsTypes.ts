/** Settings → AI model and Settings → Connectors (organization level). Mirrors the flowark-model DTOs. */

export interface AiEnvironmentSwitch {
  environmentId: number;
  /** Read-only: ignored on update. */
  environmentName?: string;
  enabled: boolean;
}

export interface AiModelSettings {
  environments: AiEnvironmentSwitch[];
  limits: { timeSeconds: number; reads: number };
  /** Absent or null: no cap. */
  monthlySpendCap?: number | null;
  /** Read-only running total of this month. */
  spentThisMonth?: number | null;
  /** Read-only, yyyy-MM (UTC). */
  month?: string;
}

export type ConnectorTransport = 'cli' | 'mcp';

/** The read operations an agent may be allowed on a tool. */
export type ConnectorOp = 'search_logs' | 'get_trace' | 'list_problems' | 'service_health' | 'get_dashboard' | 'run_panel_query';

export interface ConnectorDto {
  toolId: number;
  toolName: string;
  vendor?: string | null;
  transport?: ConnectorTransport | null;
  capabilities: ConnectorOp[];
  maxConcurrent?: number | null;
  rateLimitPerMinute?: number | null;
  cliVersion?: string | null;
  mcpUrl?: string | null;
  /** App mock only so far: the address of the vendor's own MCP server, derived from the tool's address. */
  mcpUrlDefault?: string | null;
  /** A reference into the secret store, never the secret. */
  secretRef?: string | null;
  configured: boolean;
}

export interface ConnectorRequest {
  transport: ConnectorTransport;
  capabilities: ConnectorOp[];
  maxConcurrent?: number | null;
  rateLimitPerMinute?: number | null;
  cliVersion?: string | null;
  mcpUrl?: string | null;
  secretRef: string;
}

/** Shown once in the drawer, never stored. */
export interface ConnectorTestResult {
  ok: boolean;
  message: string;
  durationMs: number;
}
