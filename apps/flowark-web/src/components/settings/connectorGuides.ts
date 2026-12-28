import type { ConnectorOp } from '../../api/agentSettingsTypes';

/** What one vendor's agent connection needs: which reads Flowark can do, what the credential needs for each, and how to create it. */
export interface VendorGuide {
  name: string;
  /** The reads this vendor's adapter supports, each with what the credential must allow. Reads not listed are not offered. */
  reads: Partial<Record<ConnectorOp, string>>;
  /** Reads Flowark does not do through this vendor (said in one line under the list). */
  notRead?: string;
  /** The secret reference to type, as an example for this vendor. */
  refExample: string;
  /** Exactly how to create the credential, in order. */
  steps: string[];
  /** Settings of the agent service that go with it (environment variables). */
  agentSettings: string[];
}

export const GUIDES: Record<string, VendorGuide> = {
  dynatrace: {
    name: 'Dynatrace',
    reads: {
      search_logs: 'storage:logs:read',
      get_trace: 'storage:spans:read',
      list_problems: 'storage:events:read',
      service_health: 'storage:spans:read, storage:entities:read',
      get_dashboard: 'document:documents:read',
      run_panel_query: 'storage:metrics:read (and the scope of the data the panel reads)',
    },
    refExample: 'env:FLOWARK_DT_READ_TOKEN',
    steps: [
      'In Dynatrace open Account Management, then Identity & access management, then Platform tokens.',
      'Choose Generate new token, name it (for example flowark-read) and set an expiry.',
      'Tick only the read scopes in the list above for the reads you allow. Never tick a scope that ends in :write or :delete.',
      'Copy the token (it starts with dt0s16.) when Dynatrace shows it: it is shown once.',
      'Give the token to the agent service as an environment variable and type the reference here, for example env:FLOWARK_DT_READ_TOKEN. If a read answers "bucket permission denied", also add storage:buckets:read.',
    ],
    agentSettings: [
      'FLOWARK_DT_READ_TOKEN: the platform token',
      'FLOWARK_DT_URL: your environment address, https://<id>.apps.dynatrace.com (the .apps. address, not .live.)',
    ],
  },
  datadog: {
    name: 'Datadog',
    reads: {
      search_logs: 'logs_read_data, logs_read_index_data',
      get_trace: 'apm_read',
      list_problems: 'monitors_read',
      get_dashboard: 'dashboards_read',
      run_panel_query: 'timeseries_query',
    },
    notRead: 'Service health is not read through Datadog yet.',
    refExample: 'env:FLOWARK_DD_API_KEY',
    steps: [
      'In Datadog open Organization Settings, then API Keys, and create a key (for example flowark-read). An API key has no scopes of its own.',
      'Open Organization Settings, then Service Accounts, and create a service account for Flowark.',
      'Under that service account create an application key and tick only the scopes in the list above for the reads you allow (all of them are read scopes).',
      'Copy both keys when Datadog shows them: each is shown once.',
      'Give both to the agent service as environment variables. Type the reference of the API key here (env:FLOWARK_DD_API_KEY); the agent reads the application key from its own setting.',
    ],
    agentSettings: [
      'FLOWARK_DD_API_KEY: the API key (the reference typed here)',
      'FLOWARK_DD_APP_KEY: the application key of the service account',
      'FLOWARK_DD_SITE: your site, for example datadoghq.com or datadoghq.eu',
    ],
  },
  splunk: {
    name: 'Splunk',
    reads: {
      search_logs: 'the search capability on the indexes to read',
      list_problems: 'read access to fired alerts',
      get_dashboard: 'read access to the dashboard\'s app',
      run_panel_query: 'the search capability on the indexes the panel reads',
    },
    notRead: 'Traces and service health are not read through Splunk (traces live in Splunk Observability or Tempo).',
    refExample: 'env:FLOWARK_SPLUNK_TOKEN',
    steps: [
      'In Splunk Web open Settings, then Tokens. If it says token authentication is disabled, enable it there first.',
      'Create a user for Flowark (Settings, Users) whose role can only search the indexes Flowark should read; do not use an admin.',
      'Choose New Token, enter that user, set an expiry and create it.',
      'Copy the token when Splunk shows it: it is shown once.',
      'Give it to the agent service as FLOWARK_SPLUNK_TOKEN and type env:FLOWARK_SPLUNK_TOKEN here. Use the management address (port 8089), not the Splunk Web address.',
    ],
    agentSettings: [
      'FLOWARK_SPLUNK_TOKEN: the Splunk token',
      'FLOWARK_SPLUNK_URL: the management address, https://<host>:8089 (not port 8000)',
      'FLOWARK_SPLUNK_INSECURE: true only for a self-signed certificate; the default verifies it',
    ],
  },
};

export const guideOf = (vendor?: string | null): VendorGuide | undefined => GUIDES[(vendor ?? '').toLowerCase()];

/** Dynatrace's own MCP server for an environment address: `https://<id>.apps.dynatrace.com` (or `.live.`). */
export function dynatraceMcpUrl(baseUrl?: string | null): string | undefined {
  const m = /^https:\/\/([\w-]+)\.(?:apps|live)\.dynatrace\.com/.exec(baseUrl ?? '');
  return m ? `https://${m[1]}.apps.dynatrace.com/platform-reserved/mcp-gateway/v0.1/servers/dynatrace-mcp/mcp` : undefined;
}

