import {
  siApachecassandra, siApachekafka, siApachetomcat, siAmazoncloudwatch, siAmazondynamodb, siAmazonec2, siAmazoneks, siAmazonrds,
  siAmazons3, siAmazonsqs, siAngular, siAwslambda, siDatadog, siDocker, siDotnet, siDynatrace, siElasticsearch, siGo,
  siGooglecloud, siGrafana, siKibana, siKubernetes, siMariadb, siMongodb, siMulesoft, siMysql, siNginx, siNextdotjs,
  siNodedotjs, siOpenjdk, siOracle, siPostgresql, siPrometheus, siPython, siQuarkus, siRabbitmq, siReact, siRedis,
  siSalesforce, siSpringboot, siSplunk, siStripe, siTypescript, siVuedotjs,
  type SimpleIcon,
} from 'simple-icons';

/** Curated icon set (simple-icons, CC0 data; the marks belong to their owners). Keys are what `metadata.icon` may hold. */
export const ICONS: Record<string, SimpleIcon> = {
  'spring-boot': siSpringboot, kafka: siApachekafka, lambda: siAwslambda, postgresql: siPostgresql, mysql: siMysql,
  mariadb: siMariadb, oracle: siOracle, mongodb: siMongodb, redis: siRedis, cassandra: siApachecassandra, dynamodb: siAmazondynamodb,
  react: siReact, angular: siAngular, vue: siVuedotjs, nextjs: siNextdotjs, nginx: siNginx, java: siOpenjdk, tomcat: siApachetomcat,
  quarkus: siQuarkus, python: siPython, nodejs: siNodedotjs, typescript: siTypescript, go: siGo, dotnet: siDotnet,
  kubernetes: siKubernetes, eks: siAmazoneks, docker: siDocker, ec2: siAmazonec2, rds: siAmazonrds, s3: siAmazons3, sqs: siAmazonsqs,
  cloudwatch: siAmazoncloudwatch, gcp: siGooglecloud, mulesoft: siMulesoft, rabbitmq: siRabbitmq, elasticsearch: siElasticsearch,
  kibana: siKibana, splunk: siSplunk, datadog: siDatadog, dynatrace: siDynatrace, grafana: siGrafana, prometheus: siPrometheus,
  salesforce: siSalesforce, stripe: siStripe,
};

/** Words found in framework, language, platform or system names, in priority order. */
const KEYWORDS: Array<[RegExp, string]> = [
  [/spring/i, 'spring-boot'], [/quarkus/i, 'quarkus'], [/lambda|function/i, 'lambda'], [/kafka|confluent|\bmsk\b|event hubs/i, 'kafka'],
  [/postgres/i, 'postgresql'], [/mariadb/i, 'mariadb'], [/mysql/i, 'mysql'], [/oracle/i, 'oracle'], [/mongo/i, 'mongodb'],
  [/redis/i, 'redis'], [/cassandra/i, 'cassandra'], [/dynamo/i, 'dynamodb'], [/next\.?js/i, 'nextjs'], [/react/i, 'react'],
  [/angular/i, 'angular'], [/vue/i, 'vue'], [/nginx/i, 'nginx'], [/tomcat/i, 'tomcat'], [/mule/i, 'mulesoft'], [/rabbit/i, 'rabbitmq'],
  [/\bsqs\b/i, 'sqs'], [/elastic/i, 'elasticsearch'], [/kibana/i, 'kibana'], [/splunk/i, 'splunk'], [/datadog/i, 'datadog'],
  [/dynatrace/i, 'dynatrace'], [/grafana/i, 'grafana'], [/prometheus/i, 'prometheus'], [/salesforce/i, 'salesforce'], [/stripe/i, 'stripe'],
  [/\beks\b|kubernetes|aks|gke|k8s/i, 'kubernetes'], [/docker/i, 'docker'], [/\bec2\b/i, 'ec2'], [/\brds\b/i, 'rds'],
  [/typescript/i, 'typescript'], [/node/i, 'nodejs'], [/python/i, 'python'], [/\.net|dotnet|c#/i, 'dotnet'], [/\bgo(lang)?\b/i, 'go'],
  [/java/i, 'java'],
];

export interface IconSource {
  type?: string;
  platformName?: string;
  platformType?: string;
  metadata?: Record<string, unknown> | null;
}

export type ResolvedIcon =
  | { kind: 'brand'; key: string; icon: SimpleIcon }
  | { kind: 'url'; url: string }
  | { kind: 'generic'; type: string };

/** Picks the icon for a system: explicit metadata.icon (key or http URL), then framework, language, platform, type. */
export function iconFor(s: IconSource): ResolvedIcon {
  const meta = s.metadata ?? {};
  const explicit = typeof meta.icon === 'string' ? meta.icon.trim() : '';
  if (/^https?:\/\//i.test(explicit)) return { kind: 'url', url: explicit };
  if (explicit && ICONS[explicit.toLowerCase()]) return { kind: 'brand', key: explicit.toLowerCase(), icon: ICONS[explicit.toLowerCase()] };
  for (const text of [explicit, meta.framework, meta.language, meta.databasetype, s.platformType, s.platformName, meta.kind]) {
    if (typeof text !== 'string' || !text) continue;
    const hit = KEYWORDS.find(([re]) => re.test(text));
    if (hit) return { kind: 'brand', key: hit[1], icon: ICONS[hit[1]] };
  }
  return { kind: 'generic', type: s.type ?? 'application' };
}

const GENERIC: Record<string, string> = {
  application: 'M3 4h18v6H3zM3 14h18v6H3zM6 7h.01M6 17h.01',
  database: 'M4 6c0-1.7 3.6-3 8-3s8 1.3 8 3-3.6 3-8 3-8-1.3-8-3zM4 6v12c0 1.7 3.6 3 8 3s8-1.3 8-3V6M4 12c0 1.7 3.6 3 8 3s8-1.3 8-3',
  messaging: 'M4 8h13l-3-3M20 16H7l3 3',
};

/** An icon as an SVG element; nest it inside another `<svg>` by passing x and y. */
export function Icon({ icon, size = 18, x, y, title }: { icon: ResolvedIcon; size?: number; x?: number; y?: number; title?: string }) {
  if (icon.kind === 'url') {
    return <svg width={size} height={size} x={x} y={y} role="img" aria-label={title}><image href={icon.url} width={size} height={size} /></svg>;
  }
  if (icon.kind === 'brand') {
    return (
      <svg width={size} height={size} x={x} y={y} viewBox="0 0 24 24" role="img" aria-label={title ?? icon.icon.title} data-icon={icon.key}>
        <path d={icon.icon.path} fill={`#${icon.icon.hex}`} />
      </svg>
    );
  }
  const d = GENERIC[icon.type] ?? GENERIC.application;
  return (
    <svg width={size} height={size} x={x} y={y} viewBox="0 0 24 24" role="img" aria-label={title ?? icon.type} data-icon={`generic-${icon.type}`}>
      <path d={d} fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}

/** Inline icon for tables and chips. */
export function SystemIcon({ system, size = 16 }: { system: IconSource; size?: number }) {
  return <span style={{ display: 'inline-flex', verticalAlign: 'middle', marginRight: 6 }}><Icon icon={iconFor(system)} size={size} /></span>;
}
