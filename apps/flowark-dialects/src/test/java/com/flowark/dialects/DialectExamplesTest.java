package com.flowark.dialects;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.flowark.linking.Dialect;
import com.flowark.linking.DialectRegistry;
import com.flowark.linking.golden.GoldenRunner;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Runs the golden examples of every shipped dialect file through the real engine. A changed output fails the build. */
class DialectExamplesTest {

    private static final String BASE = "flowark/dialects/";
    private final DialectRegistry registry = DialectRegistry.load();

    private List<String> indexed() throws IOException {
        List<String> files = new ArrayList<>();
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(BASE + "index.yaml")) {
            JsonNode root = new ObjectMapper(new YAMLFactory()).readTree(in);
            root.path("dialects").forEach(n -> files.add(n.asText()));
        }
        return files;
    }

    @Test
    void shouldLoadEveryIndexedDialect() throws IOException {
        List<String> files = indexed();
        assertThat(files).isNotEmpty();
        assertThat(registry.allVersions()).hasSize(files.size());
        assertThat(registry.all()).extracting(Dialect::vendor).contains("splunk", "datadog", "dynatrace", "elastic",
                "aws-cloudwatch", "grafana-loki", "tempo", "jaeger");
    }

    @Test
    void shouldKeepTheOldVendorKeysAsAliases() {
        assertThat(registry.find("elk").vendor()).isEqualTo("elastic");
        assertThat(registry.find("kibana").vendor()).isEqualTo("elastic");
        assertThat(registry.find("cloudwatch").vendor()).isEqualTo("aws-cloudwatch");
        assertThat(registry.find("grafana").vendor()).isEqualTo("grafana-loki");
        assertThat(registry.find("grafana-tempo").vendor()).isEqualTo("tempo");
        assertThat(registry.find("custom").vendor()).isEqualTo("generic");
        assertThat(registry.find("acme-unknown").vendor()).isEqualTo("generic");
    }

    @Test
    void shouldGiveEveryDialectFileGoldenExamplesThatPass() throws IOException {
        List<GoldenRunner.Failure> failures = new ArrayList<>();
        for (String file : indexed()) {
            String examples = BASE + file.replace(".yaml", ".examples.yaml");
            try (InputStream in = getClass().getClassLoader().getResourceAsStream(examples)) {
                assertThat(in).as("examples file %s", examples).isNotNull();
                failures.addAll(GoldenRunner.run(registry, in));
            }
        }
        assertThat(failures).as("golden examples").isEmpty();
    }

    @Test
    void shouldRecogniseHowEachToolIsHostedFromItsAddress() {
        assertThat(registry.resolve("dynatrace", "https://abc123.apps.dynatrace.com").hosting().label())
                .isEqualTo("Dynatrace SaaS");
        assertThat(registry.resolve("dynatrace", "https://abc123.live.dynatrace.com/").dialect().major()).isEqualTo(2);
        DialectRegistry.Resolved managed = registry.resolve("dynatrace", "https://dynatrace.corp.example/e/abc-123");
        assertThat(managed.dialect().major()).isEqualTo(3);
        assertThat(managed.hosting().note()).contains("not verified");
        assertThat(registry.resolve("dynatrace", "https://dynatrace.corp.example").dialect().major()).isEqualTo(2);
        assertThat(registry.find("dynatrace").major()).isEqualTo(2);
        assertThat(registry.resolve("splunk", "https://acme.splunkcloud.com:8000").hosting().label())
                .isEqualTo("Splunk Cloud");
        assertThat(registry.resolve("splunk", "https://splunk.corp.example:8000").hosting().label())
                .isEqualTo("Splunk Enterprise (self-hosted)");
        assertThat(registry.resolve("datadog", "https://app.datadoghq.eu").hosting().label()).isEqualTo("Datadog SaaS (EU)");
        assertThat(registry.resolve("datadog", "https://us5.datadoghq.com").hosting().label())
                .isEqualTo("Datadog SaaS (US5)");
        assertThat(registry.resolve("datadog", "https://app.datadoghq.com").hosting().label())
                .isEqualTo("Datadog SaaS (US1)");
        assertThat(registry.resolve("elastic", "https://x.kb.us-east-1.aws.elastic-cloud.com").hosting().label())
                .isEqualTo("Elastic Cloud");
        assertThat(registry.resolve("grafana", "https://acme.grafana.net").hosting().label()).isEqualTo("Grafana Cloud");
        assertThat(registry.resolve("tempo", "http://localhost:3200").hosting().label()).isEqualTo("Grafana (self-hosted)");
        assertThat(registry.resolve("jaeger", "http://localhost:16686").hosting()).isNull();
    }

    @Test
    void shouldOfferTheLinkKindsTheVendorsSupport() {
        assertThat(registry.find("splunk").kinds()).extracting(Enum::name).containsExactly("LOG_SEARCH");
        assertThat(registry.find("datadog").kinds()).extracting(Enum::name)
                .containsExactlyInAnyOrder("LOG_SEARCH", "SERVICE", "TRACE", "PROBLEMS");
        assertThat(registry.find("dynatrace").kinds()).hasSize(4);
        assertThat(registry.find("tempo").kinds()).extracting(Enum::name).containsExactly("TRACE");
        assertThat(registry.find("jaeger").kinds()).extracting(Enum::name).containsExactlyInAnyOrder("TRACE", "SERVICE");
    }

    @Test
    void shouldMakeDatadogV2TheDefaultAndKeepV1PinnableWithEachHostingListedOnce() {
        assertThat(registry.find("datadog").major()).isEqualTo(2);
        assertThat(registry.find("datadog@1").major()).isEqualTo(1);
        assertThat(registry.hostings("datadog")).extracting(r -> r.hosting().id()).doesNotHaveDuplicates()
                .contains("us1", "eu");
    }
}
