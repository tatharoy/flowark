package com.flowark.api.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowark.model.attributes.DetectedField;
import com.flowark.model.enums.AttributeRole;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class AttributeDetectorTest {

    private final AttributeDetector detector = new AttributeDetector(new ObjectMapper());

    private Map<String, AttributeRole> roles(String sample) {
        return detector.detect(sample).fields().stream()
                .collect(Collectors.toMap(DetectedField::name, f -> f.role() == null ? AttributeRole.OTHER : f.role()));
    }

    @Test
    void shouldReadClusterAndNamespaceWrittenWithUnderscoresAsDatadogDoes() {
        Map<String, AttributeRole> roles = roles(
                "service=payment-svc env=prod kube_cluster_name=payments-aks kube_namespace=payments @correlationId=corr-1");
        assertThat(roles).containsEntry("kube_cluster_name", AttributeRole.CLUSTER)
                .containsEntry("kube_namespace", AttributeRole.NAMESPACE)
                .containsEntry("service", AttributeRole.SERVICE)
                .containsEntry("env", AttributeRole.ENVIRONMENT_TAG)
                .containsEntry("@correlationId", AttributeRole.CORRELATION_ID);
    }

    @Test
    void shouldStillReadTheDottedKubernetesNames() {
        Map<String, AttributeRole> roles = roles("k8s.cluster.name=aks k8s.namespace.name=pay kubernetes.namespace=pay "
                + "cluster=eks orchestrator.cluster.name=gke");
        assertThat(roles).containsEntry("k8s.cluster.name", AttributeRole.CLUSTER)
                .containsEntry("k8s.namespace.name", AttributeRole.NAMESPACE)
                .containsEntry("kubernetes.namespace", AttributeRole.NAMESPACE)
                .containsEntry("cluster", AttributeRole.CLUSTER)
                .containsEntry("orchestrator.cluster.name", AttributeRole.CLUSTER);
    }

    @Test
    void shouldNotTakeAWordThatOnlyEndsLikeClusterForACluster() {
        assertThat(roles("subcluster=x")).doesNotContainEntry("subcluster", AttributeRole.CLUSTER);
    }
}
