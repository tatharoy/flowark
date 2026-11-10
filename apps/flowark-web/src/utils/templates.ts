/** Starter log samples for the "Template library" of the attributes step. They are only text to analyse. */
export const LOG_TEMPLATES: Array<{ id: string; name: string; description: string; sample: string }> = [
  {
    id: 'spring',
    name: 'Spring Boot',
    description: 'Logback / Spring Boot with MDC',
    sample:
      '2026-10-27T14:23:01.442Z INFO [payment-svc] logger=com.acme.payment correlationId=corr-abc-123 paymentId=PAY-1 msg="Payment request received"\n' +
      '2026-10-27T14:23:01.962Z ERROR [ledger-svc] logger=com.acme.ledger correlationId=corr-abc-123 error="ConnectionTimeout"',
  },
  {
    id: 'log4j',
    name: 'Log4j',
    description: 'Log4j2 pattern layout',
    sample: 'level=INFO logger=com.acme.claims.ClaimService app=claims traceId=trace-9 claimId=CLM-77 message="claim stored"',
  },
  {
    id: 'winston',
    name: 'Winston (Node)',
    description: 'JSON-style key=value output',
    sample: 'level=info service=payments-web requestId=req-42 sessionId=sess-1 message="checkout started"',
  },
  {
    id: 'k8s-splunk',
    name: 'Kubernetes on Splunk',
    description: 'Splunk query with cluster and namespace',
    sample: 'index=payments kubernetes.cluster="payments-eks-prod" kubernetes.namespace="payments" env="prod" correlationId=corr-1',
  },
  {
    id: 'datadog',
    name: 'Datadog',
    description: 'Datadog log search facets',
    sample: 'service=payment-svc env=prod kube_cluster_name=payments-aks kube_namespace=payments @correlationId=corr-1',
  },
];
