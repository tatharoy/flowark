// TypeScript mirror of the flowark-model DTOs (camelCase, lowercase enum wire values).

export type ToolCategory = 'logging' | 'apm' | 'metrics' | 'tracing' | 'other';
export type DeploymentModel = 'cloud' | 'saas' | 'on-prem' | 'other';
export type CloudProvider = 'azure' | 'aws' | 'gcp' | 'other';
/** What kind of platform it is (not the vendor product: that is the name, the provider or metadata.technology). */
export type PlatformType =
  | 'kubernetes' | 'serverless' | 'container_service' | 'app_platform' | 'application_server' | 'virtual_machine'
  | 'bare_metal' | 'mainframe' | 'static_hosting'
  | 'integration' | 'api_gateway' | 'workflow_orchestration'
  | 'event_streaming' | 'message_queue' | 'event_bus'
  | 'relational_database' | 'document_database' | 'key_value_database' | 'cache' | 'search' | 'data_warehouse'
  | 'data_processing' | 'graph_database'
  | 'object_storage' | 'file_storage'
  | 'ai_service'
  | 'crm' | 'erp' | 'payments' | 'identity' | 'communications' | 'itsm' | 'external_api'
  | 'other';
export type Protocol =
  | 'http' | 'grpc' | 'kafka' | 'sqs' | 'sns' | 'kinesis' | 'rabbitmq' | 'ibm_mq' | 'activemq'
  | 'database_write' | 'database_read' | 'service_mesh';
export type HttpMethod = 'GET' | 'POST' | 'PUT' | 'DELETE' | 'PATCH';
export type InvestigationMode = 'links_only' | 'ai_assisted';

export const TOOL_CATEGORIES: ToolCategory[] = ['logging', 'apm', 'metrics', 'tracing', 'other'];
export const DEPLOYMENT_MODELS: DeploymentModel[] = ['cloud', 'saas', 'on-prem', 'other'];
export const CLOUD_PROVIDERS: CloudProvider[] = ['azure', 'aws', 'gcp', 'other'];
/** Platform types grouped for pickers, each with a label and typical products. */
export const PLATFORM_TYPE_GROUPS: { group: string; types: { value: PlatformType; label: string; examples: string }[] }[] = [
  { group: 'Compute', types: [
    { value: 'kubernetes', label: 'Kubernetes', examples: 'EKS, AKS, GKE, OpenShift, Rancher' },
    { value: 'serverless', label: 'Serverless functions', examples: 'Lambda, Azure Functions, Cloud Functions' },
    { value: 'container_service', label: 'Container service', examples: 'ECS, Fargate, Cloud Run, Container Apps' },
    { value: 'app_platform', label: 'App platform (PaaS)', examples: 'App Service, Elastic Beanstalk, App Engine' },
    { value: 'application_server', label: 'Application server', examples: 'WebLogic, WebSphere, JBoss, Tomcat, IIS' },
    { value: 'virtual_machine', label: 'Virtual machines', examples: 'EC2, Azure VMs, Compute Engine, VMware' },
    { value: 'bare_metal', label: 'Bare metal', examples: 'physical Linux or Windows servers' },
    { value: 'mainframe', label: 'Mainframe', examples: 'z/OS CICS, IMS, batch' },
    { value: 'static_hosting', label: 'Static hosting', examples: 'S3 + CloudFront, Static Web Apps' },
  ] },
  { group: 'Integration and APIs', types: [
    { value: 'integration', label: 'Integration (ESB / iPaaS)', examples: 'MuleSoft, Boomi, TIBCO, IBM ACE' },
    { value: 'api_gateway', label: 'API gateway', examples: 'API Gateway, APIM, Apigee, Kong' },
    { value: 'workflow_orchestration', label: 'Workflow orchestration', examples: 'Step Functions, Logic Apps, Airflow' },
  ] },
  { group: 'Messaging', types: [
    { value: 'event_streaming', label: 'Event streaming', examples: 'MSK, Kafka, Confluent, Event Hubs, Kinesis' },
    { value: 'message_queue', label: 'Message queue', examples: 'SQS, Service Bus, RabbitMQ, IBM MQ' },
    { value: 'event_bus', label: 'Event bus (pub/sub)', examples: 'SNS, EventBridge, Event Grid, Pub/Sub' },
  ] },
  { group: 'Data', types: [
    { value: 'relational_database', label: 'Relational database', examples: 'RDS, Azure SQL / SQL MI, Oracle, DB2' },
    { value: 'document_database', label: 'Document database', examples: 'DocumentDB, Cosmos DB, MongoDB' },
    { value: 'key_value_database', label: 'Key-value / wide-column', examples: 'DynamoDB, Bigtable, Cassandra' },
    { value: 'cache', label: 'Cache', examples: 'ElastiCache, Azure Cache for Redis, Memorystore' },
    { value: 'search', label: 'Search', examples: 'OpenSearch, Elasticsearch, Azure AI Search' },
    { value: 'data_warehouse', label: 'Data warehouse', examples: 'Redshift, Synapse, BigQuery, Snowflake' },
    { value: 'data_processing', label: 'Data processing', examples: 'EMR, Glue, Databricks, Dataflow' },
    { value: 'graph_database', label: 'Graph database', examples: 'Neptune, Neo4j' },
  ] },
  { group: 'Storage', types: [
    { value: 'object_storage', label: 'Object storage', examples: 'S3, Blob Storage, Cloud Storage' },
    { value: 'file_storage', label: 'File storage', examples: 'EFS, Azure Files, NFS, SFTP' },
  ] },
  { group: 'AI', types: [
    { value: 'ai_service', label: 'AI service', examples: 'Bedrock, Azure OpenAI, Vertex AI' },
  ] },
  { group: 'SaaS and external', types: [
    { value: 'crm', label: 'CRM', examples: 'Salesforce, Dynamics 365, HubSpot' },
    { value: 'erp', label: 'ERP', examples: 'SAP, Oracle Fusion, NetSuite, Workday' },
    { value: 'payments', label: 'Payments', examples: 'Stripe, Adyen, PayPal' },
    { value: 'identity', label: 'Identity', examples: 'Okta, Auth0, Entra ID' },
    { value: 'communications', label: 'Communications', examples: 'Twilio, SendGrid, SES' },
    { value: 'itsm', label: 'IT service management', examples: 'ServiceNow, Jira Service Management' },
    { value: 'external_api', label: 'External API', examples: 'partner APIs, other products' },
  ] },
  { group: 'Other', types: [
    { value: 'other', label: 'Other', examples: 'anything else' },
  ] },
];
export const PLATFORM_TYPES: PlatformType[] = PLATFORM_TYPE_GROUPS.flatMap((g) => g.types.map((t) => t.value));
/** Version 1 platform types, still accepted on input, and the type each one now means. */
export const LEGACY_PLATFORM_TYPES: Record<string, PlatformType> = {
  aks: 'kubernetes', eks: 'kubernetes', gke: 'kubernetes', lambda: 'serverless', function: 'serverless',
  ecs: 'container_service', linux: 'virtual_machine', weblogic: 'application_server', tomcat: 'application_server',
  kafka: 'event_streaming',
};
export const platformTypeLabel = (t?: string | null): string =>
  PLATFORM_TYPE_GROUPS.flatMap((g) => g.types).find((x) => x.value === t)?.label ?? t ?? '';
export const PROTOCOLS: Protocol[] = [
  'http', 'grpc', 'kafka', 'sqs', 'sns', 'kinesis', 'rabbitmq', 'ibm_mq', 'activemq',
  'database_write', 'database_read', 'service_mesh',
];
export const HTTP_METHODS: HttpMethod[] = ['GET', 'POST', 'PUT', 'DELETE', 'PATCH'];

export type Metadata = Record<string, unknown>;

export interface AttributeField {
  environmentId?: number | null;
  environment?: string | null;
  region?: string | null;
  name: string;
  value: string;
}

export interface AttributeEntry {
  type?: ToolCategory | null;
  toolId?: number | null;
  tool?: string | null;
  fields?: AttributeField[];
}

export interface Dashboard {
  name: string;
  url: string;
  description?: string | null;
  toolId?: number | null;
  tool?: string | null;
  environmentId?: number | null;
  environment?: string | null;
  region?: string | null;
  workflow?: string | null;
}

export interface Location {
  name: string;
  label?: string | null;
  default?: boolean;
}

export interface ProductDto {
  id: number;
  name: string;
  description?: string | null;
  defaultEnvironmentId?: number | null;
  defaultToolId?: number | null;
  investigationModeDefault?: InvestigationMode;
  setupCompleted?: boolean;
  attributes?: AttributeEntry[] | null;
  dashboards?: Dashboard[] | null;
  metadata?: Metadata | null;
  /** Organization the product belongs to; its environments and tools come from there. */
  organizationId?: number | null;
  /** Ids of the organization environments this product uses. */
  environmentIds?: number[];
  /** Ids of the organization tools this product uses. */
  toolIds?: number[];
}

export interface ProductRequest {
  name: string;
  description?: string;
  defaultEnvironmentId?: number | null;
  defaultToolId?: number | null;
  investigationModeDefault?: InvestigationMode;
  attributes?: AttributeEntry[];
  dashboards?: Dashboard[];
  metadata?: Metadata;
  /** Organization the new product joins; optional while the deployment has only one organization. */
  organizationId?: number | null;
}

export interface EnvironmentDto {
  id: number;
  name: string;
  label?: string | null;
  multiRegion?: boolean;
  attributes?: AttributeEntry[] | null;
  metadata?: Metadata | null;
  /** Organization that defines the environment. */
  organizationId?: number | null;
  /** Ids of the products that use the environment. */
  productIds?: number[];
}

export interface EnvironmentRequest {
  name: string;
  label?: string;
  multiRegion?: boolean;
}

/** An organization: owns the environments and tools its products share. */
export interface OrganizationDto {
  id: number;
  name: string;
  description?: string | null;
  metadata?: Metadata | null;
  productCount: number;
  environmentCount: number;
  toolCount: number;
  platformCount?: number;
}

export interface OrganizationRequest {
  name: string;
  description?: string;
  metadata?: Metadata;
}

/** One organization environment or tool, and whether a particular product uses it. */
export interface ScopeItemDto {
  id: number;
  name: string;
  used: boolean;
  attributes?: AttributeEntry[];
  productCount: number;
  /** True for a product's own private platform: it cannot be un-used, only deleted. */
  privateToProduct?: boolean;
}

export interface ScopeItemRequest {
  attributes?: AttributeEntry[];
}

export interface ProductScopeDto {
  productId: number;
  organizationId: number;
  environments: ScopeItemDto[];
  tools: ScopeItemDto[];
  platforms?: ScopeItemDto[];
}

export interface ToolEnvironmentDto {
  environmentId: number;
  baseUrl: string;
}

export interface ToolDto {
  id: number;
  name: string;
  category: ToolCategory;
  vendor: string;
  icon?: string | null;
  searchUrlTemplate?: string | null;
  variables?: Record<string, string> | null;
  attributes?: AttributeEntry[] | null;
  metadata?: Metadata | null;
  environments?: ToolEnvironmentDto[];
  baseUrl?: string | null;
  /** Organization that defines the tool. */
  organizationId?: number | null;
  /** Ids of the products that use the tool. */
  productIds?: number[];
}

export interface ToolRequest {
  name: string;
  category: ToolCategory;
  vendor: string;
  icon?: string;
  searchUrlTemplate?: string;
  variables?: Record<string, string>;
  environments?: ToolEnvironmentDto[];
  baseUrl?: string;
  metadata?: Metadata;
}

export interface PlatformDto {
  id: number;
  name: string;
  description?: string | null;
  deploymentModel: DeploymentModel;
  provider?: CloudProvider | null;
  locations?: Location[];
  type?: PlatformType | null;
  environmentIds?: number[];
  attributes?: AttributeEntry[] | null;
  dashboards?: Dashboard[] | null;
  metadata?: Metadata | null;
  /** Organization that owns the platform. */
  organizationId?: number | null;
  /** Set for a platform that belongs to one product only; empty for an organization (shared) platform. */
  ownerProductId?: number | null;
  /** Ids of the products that use the platform. */
  productIds?: number[];
  /** The product's own attribute entries on an organization platform (the override); empty for a private one. */
  productAttributes?: AttributeEntry[];
}

export interface PlatformRequest {
  name: string;
  description?: string;
  deploymentModel: DeploymentModel;
  provider?: CloudProvider | null;
  locations?: Location[];
  type?: PlatformType | null;
  environmentIds?: number[];
  attributes?: AttributeEntry[];
  dashboards?: Dashboard[];
  metadata?: Metadata;
}

export interface SystemDto {
  id: number;
  name: string;
  description?: string | null;
  platformId: number;
  platformName?: string;
  type: string;
  attributes?: AttributeEntry[] | null;
  dashboards?: Dashboard[] | null;
  metadata?: Metadata | null;
  environmentIds?: number[];
  workflows?: WorkflowRef[];
}

export interface WorkflowRef {
  id: number;
  name: string;
}

export interface SystemRequest {
  name: string;
  description?: string;
  platformId: number;
  type: string;
  attributes?: AttributeEntry[];
  dashboards?: Dashboard[];
  metadata?: Metadata;
}

export interface PageResponse<T> {
  content: T[];
  totalElements: number;
  totalPages: number;
  number: number;
  size: number;
}

export interface EntryPoint {
  systemId: number;
  method: HttpMethod;
  endpoint: string;
}

export interface WorkflowSummaryDto {
  id: number;
  name: string;
  description?: string | null;
  entryPoint?: EntryPoint;
  entrySystemName?: string;
  favorite?: boolean;
  tags?: string[];
  systemCount?: number;
  connectionCount?: number;
}

export interface ConnectionDto {
  id?: number;
  fromSystemId: number;
  fromSystemName?: string;
  toSystemId: number;
  toSystemName?: string;
  protocol: Protocol;
  mode?: 'sync' | 'async';
  label?: string | null;
  request?: { identifierField?: string | null; fields?: string[] | null } | null;
  response?: { successCodes?: number[] | null; errorCodes?: number[] | null; responseFields?: string[] | null } | null;
  correlationMapping?: { upstreamField: string; downstreamField: string } | null;
  logHints?: {
    request?: {
      topic?: string | null;
      consumerGroup?: string | null;
      params?: Array<{ name: string; location?: string | null; ppiCategory?: string | null }> | null;
      headers?: Array<{ name: string; logFieldAlias?: string | null }> | null;
    } | null;
    response?: {
      success?: { statusCodes?: number[] | null; indicators?: Array<{ field: string; value: string }> | null } | null;
      failure?: { statusCodes?: number[] | null; retryable?: boolean | null; indicators?: Array<{ field: string; value: string }> | null } | null;
    } | null;
  } | null;
}

export interface WorkflowSystemRef {
  systemId: number;
  name: string;
  type?: string;
}

export interface WorkflowWarning {
  code?: string;
  message?: string;
}

export interface WorkflowDetailDto {
  id: number;
  name: string;
  description?: string | null;
  entryPoint: EntryPoint;
  entrySystemName?: string;
  favorite?: boolean;
  tags?: string[];
  systems: WorkflowSystemRef[];
  connections: ConnectionDto[];
  warnings?: WorkflowWarning[];
  attributes?: AttributeEntry[] | null;
  dashboards?: Dashboard[] | null;
  metadata?: Metadata | null;
}

export interface WorkflowRequest {
  name: string;
  description?: string;
  entryPoint: EntryPoint;
  favorite?: boolean;
  tags?: string[];
  systemIds: number[];
  connections?: Array<{
    fromSystemId: number;
    toSystemId: number;
    protocol: Protocol;
    mode?: 'sync' | 'async';
    label?: string;
    request?: ConnectionDto['request'];
    response?: ConnectionDto['response'];
    correlationMapping?: ConnectionDto['correlationMapping'];
    logHints?: ConnectionDto['logHints'];
    environmentIds?: number[];
  }>;
}

export interface TopologyNode {
  systemId: number;
  name: string;
  type?: string;
  boundary?: string;
  entryPoint?: boolean;
  x?: number;
  y?: number;
}

export interface TopologyEdge {
  connectionId?: number;
  fromSystemId: number;
  toSystemId: number;
  protocol?: Protocol;
  mode?: string;
  label?: string;
  hasCorrelationMapping?: boolean;
}

export interface TopologyView {
  workflowId: number;
  workflowName: string;
  nodes: TopologyNode[];
  edges: TopologyEdge[];
}

export interface ContextField {
  fieldName: string;
  value: string;
  type?: ToolCategory;
  source?: string;
  region?: string;
  usedInQuery?: boolean;
}

export interface SystemLink {
  systemId: number;
  systemName: string;
  systemType?: string;
  toolName?: string;
  toolCategory?: ToolCategory;
  region?: string;
  url?: string;
  loginUrl?: string;
  filters?: string;
  context?: ContextField[];
  unresolvedVariables?: string[];
  warnings?: string[];
}

export interface AggregatedLink {
  toolName?: string;
  toolCategory?: ToolCategory;
  region?: string;
  url?: string;
  loginUrl?: string;
  filters?: string;
  context?: ContextField[];
  warnings?: string[];
}

export interface HealthRow {
  systemId: number;
  systemName: string;
  systemType?: string;
  environment?: string;
  platformName?: string;
  toolName?: string;
  dashboardUrl?: string;
  loginUrl?: string;
  hasDashboard?: boolean;
}

export interface DashboardHit {
  name: string;
  url: string;
  toolName?: string;
  ownerType?: string;
  ownerName?: string;
  environment?: string;
  region?: string;
}

export interface MissingLink {
  systemId: number;
  systemName: string;
  reason: string;
}

export interface InvestigationResult {
  mode: 'A' | 'B' | 'C';
  identifier?: string;
  environmentId: number;
  environmentName?: string;
  workflowId?: number;
  regionUsed?: string;
  links?: SystemLink[];
  aggregatedLink?: AggregatedLink;
  healthRows?: HealthRow[];
  dashboards?: DashboardHit[];
  missingLinks?: MissingLink[];
}

export interface InvestigationRequest {
  identifier?: string;
  workflowId?: number;
  systemId?: number;
  environmentId: number;
  region?: string;
  excludeFields?: string[];
  timeFrom?: string;
  timeTo?: string;
}

export interface ContextPreview {
  systemId: number;
  systemName?: string;
  toolName?: string;
  category?: ToolCategory;
  environmentName?: string;
  region?: string;
  fields?: ContextField[];
  filters?: string;
  warnings?: string[];
}

export interface ToolSelection {
  name: string;
  vendor: string;
  baseUrl: string;
  category?: ToolCategory;
}

export interface SetupData {
  productName: string;
  defaultMode: string;
  tools: ToolSelection[];
}

export interface SetupStateDto {
  currentStep: number;
  completed: boolean;
  data: SetupData;
}

export interface ValidationResultDto {
  valid: boolean;
  message: string;
}

export interface ConfigurationChange {
  kind: string;
  name: string;
  action: 'create' | 'update' | 'unchanged' | 'delete';
  pointer?: string;
}

export interface ConfigurationIssue {
  pointer: string;
  message: string;
  suggestion?: string;
}

export interface ConfigurationPlan {
  valid: boolean;
  mode: 'merge' | 'sync';
  dryRun: boolean;
  applied: boolean;
  changes: ConfigurationChange[];
  errors: ConfigurationIssue[];
  warnings: string[];
}

export interface FieldErrorDetail {
  field?: string;
  message?: string;
}

export interface ErrorResponse {
  status: number;
  error?: string;
  message: string;
  details?: FieldErrorDetail[];
}

export interface EssentialSettings {
  productName: string;
  teams: string[];
  theme?: string | null;
  teamEmails?: Record<string, string>;
}

export interface WorkflowImportPreviewItem {
  index: number;
  name: string | null;
  method?: HttpMethod | null;
  endpoint?: string | null;
  systemCount: number;
  connectionCount: number;
  missingSystems: string[];
  errors: string[];
}

/** Body of the JSON definition calls: one object or a list, as JSON text. */
export interface DefinitionRequest {
  content: string;
  /** merge (default): keep items the document does not mention. sync: delete them (needs `prune`). */
  mode?: 'merge' | 'sync';
  /** Show what would happen without changing anything. */
  dryRun?: boolean;
  /** Confirms that sync may delete items not in the document. */
  prune?: boolean;
  /** Workflows only: create systems named in the JSON that are not in the inventory yet, on `platformId`. */
  createMissingSystems?: boolean;
  platformId?: number;
}

/** What applying JSON would do (validate) or did (apply). Nothing is changed while `errors` is not empty. */
export interface DefinitionPreview {
  valid: boolean;
  errors: string[];
  items: Array<{ name: string; action: 'create' | 'update' | 'unchanged' | 'delete'; changes: string[] }>;
  missingSystems: string[];
  mode?: 'merge' | 'sync';
  dryRun?: boolean;
  applied?: boolean;
}

export interface WorkflowImportPreview {
  total: number;
  workflows: WorkflowImportPreviewItem[];
}

export interface WorkflowImportResult {
  created: WorkflowSummaryDto[];
  rejected: WorkflowImportPreviewItem[];
  createdSystems: string[];
}

export interface WorkflowImportRequest {
  content: string;
  selectedIndexes?: number[];
  createMissingSystems?: boolean;
  platformId?: number;
}

// ---- Linking engine and Attributes & Tools (decisions.md, "Linking engine review (v0.5)") ----------------------------------
// New fields are declared by interface merging so the original definitions above stay as they were.

export type LinkKind = 'log_search' | 'service' | 'trace' | 'problems';
export type AttributeRole =
  | 'correlation_id' | 'object_id' | 'environment_tag' | 'cluster' | 'namespace' | 'region' | 'account' | 'application'
  | 'index' | 'data_view' | 'logger' | 'stream' | 'log_group' | 'level' | 'message' | 'timestamp' | 'service' | 'other';
export type MissingReason =
  | 'no_tool' | 'no_address_in_environment' | 'needs_attributes' | 'identifier_required' | 'kind_not_supported'
  | 'not_deployed' | 'external_system' | 'logs_from_caller' | 'unresolved_placeholder' | 'no_template';

export const LINK_KINDS: LinkKind[] = ['log_search', 'service', 'trace', 'problems'];
export const LINK_KIND_LABEL: Record<LinkKind, string> = {
  log_search: 'Logs', service: 'Health', trace: 'Trace', problems: 'Problems',
};
export const ATTRIBUTE_ROLES: AttributeRole[] = [
  'correlation_id', 'object_id', 'environment_tag', 'cluster', 'namespace', 'region', 'account', 'application', 'index',
  'data_view', 'logger', 'stream', 'log_group', 'level', 'message', 'timestamp', 'service', 'other',
];
export const ROLE_LABEL: Record<AttributeRole, string> = {
  correlation_id: 'Correlation id', object_id: 'Object id', environment_tag: 'Environment tag', cluster: 'Cluster',
  namespace: 'Namespace', region: 'Region', account: 'Account', application: 'Application', index: 'Index',
  data_view: 'Data view', logger: 'Logger', stream: 'Stream', log_group: 'Log group', level: 'Log level',
  message: 'Message', timestamp: 'Timestamp', service: 'APM service', other: 'Other',
};

export interface AttributeField { role?: AttributeRole | null }
export interface ToolDto { links?: LinkKind[] }
export interface ToolRequest { baseUrl?: string; environments?: ToolEnvironmentDto[]; links?: LinkKind[] }
export interface SystemDto { ownEnvironmentIds?: number[]; excludedToolIds?: number[] }
export interface SystemRequest { environmentIds?: number[]; excludedToolIds?: number[] }
export interface ConnectionDto { environmentIds?: number[] }
export interface TopologyNode { deployed?: boolean | null }
export interface ContextField { role?: AttributeRole | null; owner?: string | null }
export interface SystemLink { kind?: LinkKind; query?: string }
export interface MissingLink { code?: MissingReason; kind?: LinkKind; toolName?: string }
export interface InvestigationRequest {
  identifierRole?: AttributeRole;
  errorsOnly?: boolean;
  showUndeployed?: boolean;
}
export interface InvestigationResult { systems?: SystemRow[]; workflowLinks?: WorkflowLink[] }

export interface SystemRow {
  systemId: number;
  systemName: string;
  systemType?: string;
  platformName?: string;
  deployed: boolean;
  deployedIn?: string[];
  external?: boolean;
  logsFromSystemIds?: number[];
  warnings?: string[];
}

export interface WorkflowLink {
  kind: LinkKind;
  toolName?: string;
  toolCategory?: ToolCategory;
  url?: string;
  loginUrl?: string;
  query?: string;
  systemIds?: number[];
  services?: string[];
  warnings?: string[];
  missing?: MissingReason;
  detail?: string;
}

export interface DialectInfo {
  vendor: string;
  label: string;
  version: string;
  aliases?: string[];
  links: LinkKind[];
}

export interface LayerOwner { layer: string; ownerId: number; ownerName: string }

export interface AttributeRow {
  layer: string;
  ownerType: string;
  ownerId: number;
  ownerName: string;
  binding: 'any' | 'type' | 'tool';
  toolId?: number | null;
  type?: ToolCategory | null;
  name: string;
  value: string;
  role?: AttributeRole | null;
  environmentId?: number | null;
  region?: string | null;
  status: 'used' | 'overridden' | 'other_environment' | 'from_metadata';
}

export interface EffectiveRow {
  name: string;
  value: string;
  role?: AttributeRole | null;
  layer: string;
  owner?: string;
  overridden?: string[];
  usedInQuery: boolean;
}

export interface ToolQuery {
  toolId: number;
  toolName: string;
  kind: LinkKind;
  query?: string;
  url?: string;
  missing?: MissingReason;
  detail?: string;
  warnings?: string[];
}

export interface SystemAttributeView {
  systemId?: number;
  systemName?: string;
  environmentId: number;
  region?: string;
  layers: LayerOwner[];
  rows: AttributeRow[];
  effective: EffectiveRow[];
  queries: ToolQuery[];
  hiddenTools?: string[];
  warnings?: string[];
}

export interface LogSampleRequest {
  sample: string;
  systemId?: number;
  workflowId?: number;
  toolId?: number;
  environmentId?: number;
  region?: string;
}

export interface DetectedField {
  name: string;
  value: string;
  role?: AttributeRole | null;
  confidence: 'auto' | 'confirm' | 'ignored';
  reason?: string;
  valueToSave?: string;
  targetType?: string;
  targetId?: number;
  targetName?: string;
  binding?: 'any' | 'type' | 'tool';
  environmentId?: number | null;
}

export interface LogSampleResult { format: string; fields: DetectedField[]; warnings?: string[] }

export interface AttributeChange {
  action: 'set' | 'remove';
  ownerType: string;
  ownerId: number;
  binding?: 'any' | 'type' | 'tool';
  toolId?: number | null;
  type?: ToolCategory | null;
  name: string;
  value?: string;
  role?: AttributeRole | null;
  environmentId?: number | null;
  region?: string | null;
}

export interface AttributeChangePlan {
  valid: boolean;
  applied: boolean;
  items: Array<{ change: AttributeChange; outcome: 'create' | 'update' | 'unchanged' | 'delete'; ownerName?: string }>;
  errors: Array<{ path: string; message: string }>;
}
