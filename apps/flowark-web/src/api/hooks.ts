import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import type { AiModelSettings, ConnectorDto, ConnectorRequest, ConnectorTestResult } from './agentSettingsTypes';
import { api } from './client';
import type { PromptConversion, PromptConvertRequest, PromptDto, PromptRequest, PromptTestRequest, PromptTestResult } from './promptTypes';
import type {
  OnboardingPromptDto,
  ExportContent,
  ExportPreviewDto,
  ExportStatusDto,
  ExportTarget,
  DefinitionPreview,
  DefinitionRequest,
  AttributeChange,
  AttributeChangePlan,
  AttributeAssistRequest,
  AttributeAssistResult,
  AttributeCheckRequest,
  AttributeCheckResult,
  ConfigurationPlan,
  ContextPreview,
  DialectInfo,
  EnvironmentDto,
  EnvironmentRequest,
  EssentialSettings,
  InvestigationRequest,
  InvestigationResult,
  LogSampleRequest,
  LogSampleResult,
  PageResponse,
  OrganizationDto,
  OrganizationRequest,
  PlatformDto,
  PlatformRequest,
  ProductDto,
  ProductRequest,
  ProductScopeDto,
  ScopeItemRequest,
  SetupData,
  SetupStateDto,
  SystemAttributeView,
  SystemDto,
  SystemRequest,
  ToolDto,
  ToolRequest,
  TopologyView,
  ValidationResultDto,
  WorkflowDetailDto,
  WorkflowImportPreview,
  WorkflowImportRequest,
  WorkflowImportResult,
  WorkflowRequest,
  WorkflowSummaryDto,
} from './types';

const p = (productId: number) => `/products/${productId}`;

export const keys = {
  products: ['products'] as const,
  scope: (productId: number, name: string) => ['product', productId, name] as const,
  organizations: ['organizations'] as const,
  org: (organizationId: number, name: string) => ['org', organizationId, name] as const,
  productScope: (productId: number) => ['product', productId, 'scope'] as const,
};

function useInvalidate(productId: number, ...names: string[]) {
  const client = useQueryClient();
  return () => Promise.all(names.map((n) => client.invalidateQueries({ queryKey: keys.scope(productId, n) })));
}

// ---------------------------------------------------------------- products
export const useProducts = () =>
  useQuery({ queryKey: keys.products, queryFn: () => api.get<ProductDto[]>('/products') });

export function useUpdateProduct(productId: number) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: ProductRequest) => api.put<ProductDto>(`/products/${productId}`, body),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.products }),
  });
}

export function useCreateProduct() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: ProductRequest) => api.post<ProductDto>('/products', body),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.products }),
  });
}

// ---------------------------------------------------------------- organizations
export const useOrganizations = () =>
  useQuery({ queryKey: keys.organizations, queryFn: () => api.get<OrganizationDto[]>('/organizations') });

export const useOrganization = (organizationId: number) =>
  useQuery({
    queryKey: keys.org(organizationId, 'self'),
    queryFn: () => api.get<OrganizationDto>(`/organizations/${organizationId}`),
    enabled: !!organizationId,
  });

export function useSaveOrganization() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ id, body }: { id?: number; body: OrganizationRequest }) =>
      id ? api.put<OrganizationDto>(`/organizations/${id}`, body) : api.post<OrganizationDto>('/organizations', body),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.organizations }),
  });
}

export function useDeleteOrganization() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: number) => api.del(`/organizations/${id}`),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.organizations }),
  });
}

export const useOrgEnvironments = (organizationId: number) =>
  useQuery({
    queryKey: keys.org(organizationId, 'environments'),
    queryFn: () => api.get<EnvironmentDto[]>(`/organizations/${organizationId}/environments`),
    enabled: !!organizationId,
    refetchOnMount: 'always',
  });

export function useSaveOrgEnvironment(organizationId: number) {
  const client = useQueryClient();
  const done = () => client.invalidateQueries({ queryKey: keys.org(organizationId, 'environments') });
  return useMutation({
    mutationFn: ({ id, body }: { id?: number; body: EnvironmentRequest }) =>
      id
        ? api.put<EnvironmentDto>(`/organizations/${organizationId}/environments/${id}`, body)
        : api.post<EnvironmentDto>(`/organizations/${organizationId}/environments`, body),
    onSuccess: done,
  });
}

export function useDeleteOrgEnvironment(organizationId: number) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: number) => api.del(`/organizations/${organizationId}/environments/${id}`),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.org(organizationId, 'environments') }),
  });
}

export const useOrgTools = (organizationId: number) =>
  useQuery({
    queryKey: keys.org(organizationId, 'tools'),
    queryFn: () => api.get<ToolDto[]>(`/organizations/${organizationId}/tools`),
    enabled: !!organizationId,
    refetchOnMount: 'always',
  });

export function useSaveOrgTool(organizationId: number) {
  const client = useQueryClient();
  const done = () => client.invalidateQueries({ queryKey: keys.org(organizationId, 'tools') });
  return useMutation({
    mutationFn: ({ id, body }: { id?: number; body: ToolRequest }) =>
      id
        ? api.put<ToolDto>(`/organizations/${organizationId}/tools/${id}`, body)
        : api.post<ToolDto>(`/organizations/${organizationId}/tools`, body),
    onSuccess: done,
  });
}

export function useDeleteOrgTool(organizationId: number) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: number) => api.del(`/organizations/${organizationId}/tools/${id}`),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.org(organizationId, 'tools') }),
  });
}

// ---------------------------------------------------------------- product scope (which org environments/tools it uses)
// ---------------------------------------------------------------- platforms of the organization
export const useOrgPlatforms = (organizationId: number) =>
  useQuery({
    queryKey: keys.org(organizationId, 'platforms'),
    queryFn: () => api.get<PlatformDto[]>(`/organizations/${organizationId}/platforms`),
    enabled: !!organizationId,
    refetchOnMount: 'always',
  });

export function useSaveOrgPlatform(organizationId: number) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ id, body }: { id?: number; body: PlatformRequest }) =>
      id
        ? api.put<PlatformDto>(`/organizations/${organizationId}/platforms/${id}`, body)
        : api.post<PlatformDto>(`/organizations/${organizationId}/platforms`, body),
    onSuccess: () => Promise.all([
      client.invalidateQueries({ queryKey: keys.org(organizationId, 'platforms') }),
      client.invalidateQueries({ queryKey: ['product'] }),
    ]),
  });
}

export function useDeleteOrgPlatform(organizationId: number) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: number) => api.del(`/organizations/${organizationId}/platforms/${id}`),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.org(organizationId, 'platforms') }),
  });
}

/** Starts using an organization platform, or replaces the product's own attribute entries on it. */
export function useUsePlatform(productId: number) {
  const done = useScopeInvalidate(productId);
  return useMutation({
    mutationFn: ({ id, body }: { id: number; body?: ScopeItemRequest }) =>
      api.put<ProductScopeDto>(`${p(productId)}/scope/platforms/${id}`, body ?? {}),
    onSuccess: done,
  });
}

export function useStopUsingPlatform(productId: number) {
  const done = useScopeInvalidate(productId);
  return useMutation({
    mutationFn: (id: number) => api.del(`${p(productId)}/scope/platforms/${id}`),
    onSuccess: done,
  });
}

export const useProductScope = (productId: number) =>
  useQuery({
    queryKey: keys.productScope(productId),
    queryFn: () => api.get<ProductScopeDto>(`${p(productId)}/scope`),
    enabled: !!productId,
    refetchOnMount: 'always',
  });

function useScopeInvalidate(productId: number) {
  const client = useQueryClient();
  return () =>
    Promise.all([
      client.invalidateQueries({ queryKey: keys.productScope(productId) }),
      client.invalidateQueries({ queryKey: keys.scope(productId, 'environments') }),
      client.invalidateQueries({ queryKey: keys.scope(productId, 'tools') }),
      client.invalidateQueries({ queryKey: keys.scope(productId, 'platforms') }),
    ]);
}

export function useUseEnvironment(productId: number) {
  const done = useScopeInvalidate(productId);
  return useMutation({
    mutationFn: ({ id, body }: { id: number; body?: ScopeItemRequest }) =>
      api.put<ProductScopeDto>(`${p(productId)}/scope/environments/${id}`, body ?? {}),
    onSuccess: done,
  });
}

export function useStopUsingEnvironment(productId: number) {
  const done = useScopeInvalidate(productId);
  return useMutation({
    mutationFn: (id: number) => api.del(`${p(productId)}/scope/environments/${id}`),
    onSuccess: done,
  });
}

export function useUseTool(productId: number) {
  const done = useScopeInvalidate(productId);
  return useMutation({
    mutationFn: ({ id, body }: { id: number; body?: ScopeItemRequest }) =>
      api.put<ProductScopeDto>(`${p(productId)}/scope/tools/${id}`, body ?? {}),
    onSuccess: done,
  });
}

export function useStopUsingTool(productId: number) {
  const done = useScopeInvalidate(productId);
  return useMutation({
    mutationFn: (id: number) => api.del(`${p(productId)}/scope/tools/${id}`),
    onSuccess: done,
  });
}

// ---------------------------------------------------------------- environments
export const useEnvironments = (productId: number) =>
  useQuery({
    queryKey: keys.scope(productId, 'environments'),
    queryFn: () => api.get<EnvironmentDto[]>(`${p(productId)}/environments`),
    refetchOnMount: 'always',
  });

export function useSaveEnvironment(productId: number) {
  const done = useInvalidate(productId, 'environments', 'configuration');
  return useMutation({
    mutationFn: ({ id, body }: { id?: number; body: EnvironmentRequest }) =>
      id ? api.put<EnvironmentDto>(`${p(productId)}/environments/${id}`, body) : api.post<EnvironmentDto>(`${p(productId)}/environments`, body),
    onSuccess: done,
  });
}

export function useDeleteEnvironment(productId: number) {
  const done = useInvalidate(productId, 'environments', 'configuration');
  return useMutation({ mutationFn: (id: number) => api.del(`${p(productId)}/environments/${id}`), onSuccess: done });
}

// ---------------------------------------------------------------- tools
export const useTools = (productId: number) =>
  useQuery({
    queryKey: keys.scope(productId, 'tools'),
    queryFn: () => api.get<ToolDto[]>(`${p(productId)}/tools`),
    refetchOnMount: 'always',
  });

export function useSaveTool(productId: number) {
  const done = useInvalidate(productId, 'tools', 'configuration');
  return useMutation({
    mutationFn: ({ id, body }: { id?: number; body: ToolRequest }) =>
      id ? api.put<ToolDto>(`${p(productId)}/tools/${id}`, body) : api.post<ToolDto>(`${p(productId)}/tools`, body),
    onSuccess: done,
  });
}

export function useDeleteTool(productId: number) {
  const done = useInvalidate(productId, 'tools', 'configuration');
  return useMutation({ mutationFn: (id: number) => api.del(`${p(productId)}/tools/${id}`), onSuccess: done });
}

// ---------------------------------------------------------------- platforms
export const usePlatforms = (productId: number) =>
  useQuery({
    queryKey: keys.scope(productId, 'platforms'),
    queryFn: () => api.get<PlatformDto[]>(`${p(productId)}/platforms`),
  });

export function useSavePlatform(productId: number) {
  const done = useInvalidate(productId, 'platforms', 'systems', 'configuration', 'scope');
  return useMutation({
    mutationFn: ({ id, body }: { id?: number; body: PlatformRequest }) =>
      id ? api.put<PlatformDto>(`${p(productId)}/platforms/${id}`, body) : api.post<PlatformDto>(`${p(productId)}/platforms`, body),
    onSuccess: done,
  });
}

export function useDeletePlatform(productId: number) {
  const done = useInvalidate(productId, 'platforms', 'systems', 'configuration', 'scope');
  return useMutation({ mutationFn: (id: number) => api.del(`${p(productId)}/platforms/${id}`), onSuccess: done });
}

// ---------------------------------------------------------------- systems
export interface SystemFilter {
  q?: string;
  type?: string;
  platformId?: number;
  environmentId?: number;
  team?: string;
  page?: number;
  size?: number;
}

export const useSystems = (productId: number, filter: SystemFilter = {}) =>
  useQuery({
    queryKey: [...keys.scope(productId, 'systems'), filter],
    queryFn: () =>
      api.get<PageResponse<SystemDto>>(`${p(productId)}/systems`, { size: 200, sort: 'name,asc', ...filter }),
  });

export function useSaveSystem(productId: number) {
  const done = useInvalidate(productId, 'systems', 'workflows', 'configuration');
  return useMutation({
    mutationFn: ({ id, body }: { id?: number; body: SystemRequest }) =>
      id ? api.put<SystemDto>(`${p(productId)}/systems/${id}`, body) : api.post<SystemDto>(`${p(productId)}/systems`, body),
    onSuccess: done,
  });
}

export function useDeleteSystem(productId: number) {
  const done = useInvalidate(productId, 'systems', 'configuration');
  return useMutation({ mutationFn: (id: number) => api.del(`${p(productId)}/systems/${id}`), onSuccess: done });
}

// ---------------------------------------------------------------- workflows
export const useWorkflows = (productId: number) =>
  useQuery({
    queryKey: keys.scope(productId, 'workflows'),
    queryFn: () => api.get<PageResponse<WorkflowSummaryDto>>(`${p(productId)}/workflows`, { size: 200, sort: 'name,asc' }),
  });

export const useWorkflow = (productId: number, id?: number) =>
  useQuery({
    queryKey: [...keys.scope(productId, 'workflow'), id],
    queryFn: () => api.get<WorkflowDetailDto>(`${p(productId)}/workflows/${id}`),
    enabled: id !== undefined,
  });

export const useTopology = (productId: number, id?: number, environmentId?: number) =>
  useQuery({
    queryKey: [...keys.scope(productId, 'topology'), id, environmentId ?? null],
    queryFn: () => api.get<TopologyView>(`${p(productId)}/workflows/${id}/topology`, environmentId ? { environmentId } : undefined),
    enabled: id !== undefined,
  });

export function useSaveWorkflow(productId: number) {
  const done = useInvalidate(productId, 'workflows', 'workflow', 'topology', 'configuration');
  return useMutation({
    mutationFn: ({ id, body }: { id?: number; body: WorkflowRequest }) =>
      id
        ? api.put<WorkflowDetailDto>(`${p(productId)}/workflows/${id}`, body)
        : api.post<WorkflowDetailDto>(`${p(productId)}/workflows`, body),
    onSuccess: done,
  });
}

export function useDeleteWorkflow(productId: number) {
  const done = useInvalidate(productId, 'workflows', 'configuration');
  return useMutation({ mutationFn: (id: number) => api.del(`${p(productId)}/workflows/${id}`), onSuccess: done });
}

// ---------------------------------------------------------------- investigations
export function useInvestigate(productId: number) {
  return useMutation({
    mutationFn: (body: InvestigationRequest) => api.post<InvestigationResult>(`${p(productId)}/investigations`, body),
  });
}

export function useContextPreview(productId: number) {
  return useMutation({
    mutationFn: (q: { systemId: number; environmentId: number; region?: string; workflowId?: number }) =>
      api.get<ContextPreview>(`${p(productId)}/investigations/context`, q),
  });
}

// ---------------------------------------------------------------- setup wizard
export const useSetupState = (productId: number) =>
  useQuery({ queryKey: keys.scope(productId, 'setup'), queryFn: () => api.get<SetupStateDto>(`${p(productId)}/setup/state`) });

export function useSaveSetupStep(productId: number) {
  const done = useInvalidate(productId, 'setup');
  return useMutation({
    mutationFn: (v: { step: number; data: SetupData }) => api.put<SetupStateDto>(`${p(productId)}/setup/state`, v),
    onSuccess: done,
  });
}

export function useValidateTool(productId: number) {
  return useMutation({
    mutationFn: (baseUrl: string) => api.post<ValidationResultDto>(`${p(productId)}/setup/validate-tool`, { baseUrl }),
  });
}

export function useCompleteSetup(productId: number) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: () => api.post<SetupStateDto>(`${p(productId)}/setup/complete`),
    onSuccess: () => client.invalidateQueries(),
  });
}

// ---------------------------------------------------------------- configuration (product definition)
export const useConfiguration = (productId: number) =>
  useQuery({
    queryKey: keys.scope(productId, 'configuration'),
    queryFn: () => api.get<Record<string, unknown>>(`${p(productId)}/configuration`),
  });

export function useValidateConfiguration(productId: number) {
  return useMutation({
    mutationFn: (v: { document: string; mode: 'merge' | 'sync' }) =>
      api.post<ConfigurationPlan>(`${p(productId)}/configuration/validate`, v.document, { mode: v.mode }),
  });
}

export function useApplyConfiguration(productId: number) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (v: { document: string; mode: 'merge' | 'sync'; dryRun: boolean; prune: boolean }) =>
      api.put<ConfigurationPlan>(`${p(productId)}/configuration`, v.document, {
        mode: v.mode,
        dryRun: v.dryRun,
        prune: v.prune,
      }),
    onSuccess: (plan) => (plan.applied ? client.invalidateQueries() : undefined),
  });
}

// ---------------------------------------------------------------- settings (teams)
export const useEssentialSettings = (productId: number) =>
  useQuery({
    queryKey: keys.scope(productId, 'essential'),
    queryFn: () => api.get<EssentialSettings>(`${p(productId)}/settings/essential`),
  });

export function useSaveEssentialSettings(productId: number) {
  const done = useInvalidate(productId, 'essential');
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: EssentialSettings) => api.put<EssentialSettings>(`${p(productId)}/settings/essential`, body),
    onSuccess: () => Promise.all([done(), client.invalidateQueries({ queryKey: keys.products })]),
  });
}

// ---------------------------------------------------------------- schema, AI prompt, workflow import
export const useProductSchema = () =>
  useQuery({ queryKey: ['schema', 'product-definition'], queryFn: async () => {
      const response = await fetch('/api/v1/schemas/product-definition', { headers: { Accept: 'application/schema+json' } });
      if (!response.ok) throw new Error(`Could not load the schema (${response.status})`);
      return (await response.json()) as Record<string, unknown>;
    },
    staleTime: Infinity,
  });

/** The onboarding prompts, in the order to run them. The files are fetched on click, not cached. */
export const useOnboardingPrompts = () =>
  useQuery({
    queryKey: ['onboarding', 'prompts'],
    queryFn: () => api.get<OnboardingPromptDto[]>('/onboarding/prompts'),
    staleTime: Infinity,
  });

/** Where the data is now and what it holds (Data export page). */
export const useExportStatus = () =>
  useQuery({ queryKey: ['export', 'status'], queryFn: () => api.get<ExportStatusDto>('/export/status') });

/** The first and last lines of the script for a database and content; the previous one stays while the next loads. */
export const useExportPreview = (target: ExportTarget, content: ExportContent) =>
  useQuery({
    queryKey: ['export', 'preview', target, content],
    queryFn: () => api.get<ExportPreviewDto>('/export/preview', { target, content }),
    placeholderData: keepPreviousData,
    staleTime: 0,
  });

export function usePreviewWorkflowImport(productId: number) {
  return useMutation({
    mutationFn: (body: WorkflowImportRequest) => api.post<WorkflowImportPreview>(`${p(productId)}/workflows/import/validate`, body),
  });
}

// ---------------------------------------------------------------- JSON definitions (Upload JSON / Edit as JSON)
// `base` is the collection path, for example `/products/1/systems` or `/organizations/1/platforms`. `scope` is the query
// key prefix to refresh after a change: ['product', id] or ['org', id].

/** One item as deterministic JSON (names, not ids). */
export const useItemDefinition = (base: string, id?: number) =>
  useQuery({
    queryKey: ['definition', base, id],
    queryFn: () => api.get<unknown>(`${base}/${id}/definition`),
    enabled: id !== undefined,
    refetchOnMount: 'always',
    gcTime: 0,
  });

/** Every item of the collection as deterministic JSON (Load current definition). Fetched on demand. */
export const useAllDefinitions = (base: string) =>
  useQuery({
    queryKey: ['definition', base, 'all'],
    queryFn: () => api.get<unknown[]>(`${base}/definitions`),
    enabled: false,
    gcTime: 0,
  });

const definitionPath = (base: string, id?: number) => (id === undefined ? `${base}/definitions` : `${base}/${id}/definition`);

/** Checks JSON (one object or a list; with `id`, one object replacing that item) without changing anything. */
export function useValidateDefinition(base: string, id?: number) {
  return useMutation({
    mutationFn: (body: DefinitionRequest) => api.post<DefinitionPreview>(`${definitionPath(base, id)}/validate`, body),
  });
}

/** Applies JSON: upserts by name, or replaces the item `id`. The API validates again and changes nothing on error. */
export function useApplyDefinition(base: string, scope: readonly unknown[], id?: number) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: DefinitionRequest) => api.put<DefinitionPreview>(definitionPath(base, id), body),
    onSuccess: () => Promise.all([
      client.invalidateQueries({ queryKey: scope }),
      client.invalidateQueries({ queryKey: ['definition', base] }),
      ...(scope[0] === 'org' ? [client.invalidateQueries({ queryKey: ['product'] })] : []),
    ]),
  });
}

export function useImportWorkflows(productId: number) {
  const done = useInvalidate(productId, 'workflows', 'systems', 'platforms', 'configuration');
  return useMutation({
    mutationFn: (body: WorkflowImportRequest) => api.post<WorkflowImportResult>(`${p(productId)}/workflows/import`, body),
    onSuccess: done,
  });
}

/** Vendors the link engine knows, with the link kinds each offers (drives the Tools step). */
export const useDialects = () =>
  useQuery({ queryKey: ['catalog', 'dialects'], queryFn: () => api.get<DialectInfo[]>('/catalog/dialects'), staleTime: 300_000 });

export const useSystemAttributes = (
  productId: number,
  q: { systemId?: number; environmentId?: number; region?: string; toolId?: number; workflowId?: number; identifierRole?: string; identifier?: string },
) =>
  useQuery({
    queryKey: [...keys.scope(productId, 'attributes'), 'system', q],
    queryFn: () => {
      const { systemId, ...rest } = q;
      return api.get<SystemAttributeView>(`${p(productId)}/systems/${systemId}/attributes`, rest);
    },
    enabled: !!q.systemId && !!q.environmentId,
    retry: false,
    placeholderData: keepPreviousData,
  });

export const useProductAttributes = (productId: number, q: { environmentId?: number; region?: string; toolId?: number }) =>
  useQuery({
    queryKey: [...keys.scope(productId, 'attributes'), 'product', q],
    queryFn: () => api.get<SystemAttributeView>(`${p(productId)}/attributes`, q),
    enabled: !!q.environmentId,
    retry: false,
    placeholderData: keepPreviousData,
  });

/** Runs one system's own log search in its tools (read-only) and says whether logs were found. Shown once, never cached. */
export const checkSystemAttributes = (productId: number, systemId: number, body: AttributeCheckRequest) =>
  api.post<AttributeCheckResult>(`${p(productId)}/systems/${systemId}/attributes/check`, body);

/** One turn of the attributes assistant (a small AI model reads a pasted sample). Nothing is saved; never cached. */
export const assistAttributes = (productId: number, body: AttributeAssistRequest) =>
  api.post<AttributeAssistResult>(`${p(productId)}/attributes/assist`, body);

export function useDetectAttributes(productId: number) {
  return useMutation({ mutationFn: (body: LogSampleRequest) => api.post<LogSampleResult>(`${p(productId)}/attributes/detect`, body) });
}

export function useSaveAttributeChanges(productId: number) {
  const done = useInvalidate(productId, 'attributes', 'systems', 'tools', 'platforms', 'workflows', 'environments', 'product', 'configuration');
  return useMutation({
    mutationFn: ({ changes, dryRun }: { changes: AttributeChange[]; dryRun?: boolean }) =>
      api.post<AttributeChangePlan>(`${p(productId)}/attributes/changes${dryRun ? '?dryRun=true' : ''}`, { changes }),
    onSuccess: (plan, vars) => { if (!vars.dryRun && plan.applied) done(); },
  });
}

// ---------------------------------------------------------------- Settings → AI model and Connectors (organization level)
export const useAiModelSettings = (organizationId: number) =>
  useQuery({
    queryKey: keys.org(organizationId, 'ai-model'),
    queryFn: () => api.get<AiModelSettings>(`/organizations/${organizationId}/ai-model`),
    enabled: !!organizationId,
  });

export function useUpdateAiModelSettings(organizationId: number) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: AiModelSettings) => api.put<AiModelSettings>(`/organizations/${organizationId}/ai-model`, body),
    onSuccess: (saved) => client.setQueryData(keys.org(organizationId, 'ai-model'), saved),
  });
}

export const useConnectors = (organizationId: number) =>
  useQuery({
    queryKey: keys.org(organizationId, 'connectors'),
    queryFn: () => api.get<ConnectorDto[]>(`/organizations/${organizationId}/connectors`),
    enabled: !!organizationId,
  });

export function useSaveConnector(organizationId: number) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (v: { toolId: number; body: ConnectorRequest }) =>
      api.put<ConnectorDto>(`/organizations/${organizationId}/connectors/${v.toolId}`, v.body),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.org(organizationId, 'connectors') }),
  });
}

export function useDeleteConnector(organizationId: number) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (toolId: number) => api.del(`/organizations/${organizationId}/connectors/${toolId}`),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.org(organizationId, 'connectors') }),
  });
}

/** "Test read": runs now, nothing is stored, so there is nothing to invalidate. */
export const useTestConnector = (organizationId: number) =>
  useMutation({
    mutationFn: (toolId: number) => api.post<ConnectorTestResult>(`/organizations/${organizationId}/connectors/${toolId}/test`),
  });

// ---- Prompt library. A prompt is addressed by its string key.
const promptPath = (productId: number, key?: string) => `${p(productId)}/prompts${key ? `/${encodeURIComponent(key)}` : ''}`;

export const usePrompts = (productId: number, enabled = true) =>
  useQuery({ queryKey: keys.scope(productId, 'prompts'), queryFn: () => api.get<PromptDto[]>(promptPath(productId)), enabled });

/** Adds a prompt, or changes the one with `key`. */
export function useSavePrompt(productId: number) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ key, body }: { key?: string; body: PromptRequest }) =>
      key ? api.put<PromptDto>(promptPath(productId, key), body) : api.post<PromptDto>(promptPath(productId), body),
    // also after a failure: a 409 means the list on screen is old
    onSettled: () => client.invalidateQueries({ queryKey: keys.scope(productId, 'prompts') }),
  });
}

/** Deletes a saved prompt, or brings a default's name and text back. */
export function useDeletePrompt(productId: number) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (key: string) => api.del(promptPath(productId, key)),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.scope(productId, 'prompts') }),
  });
}

/** Runs a query once and gets its steps, values, name and words. Nothing is saved. */
export const useConvertQuery = (productId: number) =>
  useMutation({ mutationFn: (body: PromptConvertRequest) => api.post<PromptConversion>(`${p(productId)}/prompts/convert`, body) });

export const useTestQuery = (productId: number) =>
  useMutation({ mutationFn: (body: PromptTestRequest) => api.post<PromptTestResult>(`${p(productId)}/prompts/test`, body) });

