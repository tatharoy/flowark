import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from './client';
import type {
  AttributeChange,
  AttributeChangePlan,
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
  PlatformDto,
  PlatformRequest,
  ProductDto,
  ProductRequest,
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
  const done = useInvalidate(productId, 'platforms', 'systems', 'configuration');
  return useMutation({
    mutationFn: ({ id, body }: { id?: number; body: PlatformRequest }) =>
      id ? api.put<PlatformDto>(`${p(productId)}/platforms/${id}`, body) : api.post<PlatformDto>(`${p(productId)}/platforms`, body),
    onSuccess: done,
  });
}

export function useDeletePlatform(productId: number) {
  const done = useInvalidate(productId, 'platforms', 'systems', 'configuration');
  return useMutation({ mutationFn: (id: number) => api.del(`${p(productId)}/platforms/${id}`), onSuccess: done });
}

// ---------------------------------------------------------------- systems
export interface SystemFilter {
  q?: string;
  type?: string;
  platformId?: number;
  environmentId?: number;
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

export const useWorkflowPrompt = (productId: number) =>
  useQuery({
    queryKey: keys.scope(productId, 'workflow-prompt'),
    queryFn: () => api.get<{ prompt: string }>(`${p(productId)}/workflows/ai-prompt-template`),
    staleTime: Infinity,
  });

export function usePreviewWorkflowImport(productId: number) {
  return useMutation({
    mutationFn: (body: WorkflowImportRequest) => api.post<WorkflowImportPreview>(`${p(productId)}/workflows/import/validate`, body),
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
