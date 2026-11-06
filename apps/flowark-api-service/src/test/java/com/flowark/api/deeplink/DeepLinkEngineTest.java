package com.flowark.api.deeplink;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowark.api.deeplink.adapter.VendorAdapters;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DeepLinkEngineTest {

    private final VendorAdapters adapters = new VendorAdapters();
    private final DeepLinkEngine engine = new DeepLinkEngine(List.of(
            adapters.splunkAdapter(), adapters.datadogAdapter(), adapters.elkAdapter(),
            adapters.dynatraceAdapter(), adapters.grafanaAdapter(), adapters.cloudWatchAdapter(),
            adapters.customAdapter()));

    private Map<String, String> vars() {
        Map<String, String> vars = new HashMap<>();
        vars.put("base_url", "https://obs.example.com");
        vars.put("index", "payments");
        vars.put("identifier_field", "correlationId");
        vars.put("correlation_id", "ord-2026-7f3a");
        vars.put("time_from", "2026-10-28T10:00:00Z");
        vars.put("time_to", "2026-10-28T11:00:00Z");
        vars.put("time_from_epoch", "1000");
        vars.put("time_to_epoch", "2000");
        vars.put("filters", "");
        return vars;
    }

    @Test
    void shouldRenderSplunkSearchUrl() {
        String url = engine.render("splunk", null, vars()).orElseThrow().url();
        assertThat(url).startsWith("https://obs.example.com/en-US/app/search/search?q=search%20index%3Dpayments%20")
                .contains("correlationId%3D%22ord-2026-7f3a%22")
                .contains("earliest=2026-10-28T10%3A00%3A00Z")
                .contains("latest=2026-10-28T11%3A00%3A00Z");
    }

    @Test
    void shouldRenderDatadogLogUrl() {
        assertThat(engine.render("datadog", null, vars()).orElseThrow().url())
                .isEqualTo("https://obs.example.com/logs?query=correlationId%3Aord-2026-7f3a&from_ts=1000&to_ts=2000");
    }

    @Test
    void shouldRenderKibanaDiscoverUrl() {
        assertThat(engine.render("elk", null, vars()).orElseThrow().url())
                .isEqualTo("https://obs.example.com/app/discover#/?_a=(query:(query_string:"
                        + "(query:'correlationId:ord-2026-7f3a')))");
    }

    @Test
    void shouldRenderDynatraceUrl() {
        assertThat(engine.render("dynatrace", null, vars()).orElseThrow().url())
                .isEqualTo("https://obs.example.com/#loganalysis;query=correlationId%20%3D%20%22ord-2026-7f3a%22");
    }

    @Test
    void shouldFlagGrafanaDatasourceAndCloudWatchRegionWhenMissing() {
        assertThat(engine.render("grafana", null, vars()).orElseThrow().unresolved())
                .containsExactly("datasource");
        assertThat(engine.render("cloudwatch", null, vars()).orElseThrow().unresolved())
                .containsExactly("region");
    }

    @Test
    void shouldResolveGrafanaWhenToolSuppliesDatasource() {
        Map<String, String> vars = vars();
        vars.put("datasource", "loki");
        assertThat(engine.render("grafana", null, vars).orElseThrow().unresolved()).isEmpty();
    }

    @Test
    void shouldPreferToolSpecificTemplateOverVendorDefault() {
        String url = engine.render("splunk", "{{base_url}}/custom?id={{correlation_id}}", vars())
                .orElseThrow().url();
        assertThat(url).isEqualTo("https://obs.example.com/custom?id=ord-2026-7f3a");
    }

    @Test
    void shouldReturnNothingForCustomToolWithoutTemplate() {
        assertThat(engine.render("custom", null, vars())).isEmpty();
        assertThat(engine.render("custom", "  ", vars())).isEmpty();
        assertThat(engine.render("unknown-vendor", null, vars())).isEmpty();
    }

    @Test
    void shouldMatchVendorsCaseInsensitively() {
        assertThat(engine.render("Splunk", null, vars())).isPresent();
    }

    @Test
    void shouldBuildFilterClausesInTheVendorSyntax() {
        List<Map.Entry<String, String>> fields = List.of(Map.entry("cluster", "aks-1"), Map.entry("ns", "pay\"ments"));
        assertThat(engine.filters("splunk", fields).display()).isEqualTo("cluster=\"aks-1\" ns=\"pay\\\"ments\"");
        assertThat(engine.filters("datadog", fields).display()).isEqualTo("cluster:\"aks-1\" ns:\"pay\\\"ments\"");
        assertThat(engine.filters("elk", fields).display()).isEqualTo("cluster:\"aks-1\" AND ns:\"pay\\\"ments\"");
        assertThat(engine.filters("dynatrace", fields).token()).startsWith(" AND cluster = \"aks-1\"");
        assertThat(engine.filters("custom", fields).display()).isEqualTo("cluster=\"aks-1\" ns=\"pay\\\"ments\"");
        assertThat(engine.filters("splunk", List.of()).display()).isNull();
        assertThat(engine.filters("splunk", List.of()).token()).isEmpty();
    }

    @Test
    void shouldInsertFiltersIntoTheSplunkAndDatadogQueries() {
        Map<String, String> vars = vars();
        vars.put("filters", engine.filters("splunk", List.of(Map.entry("cluster", "aks-1"))).token());
        assertThat(engine.render("splunk", null, vars).orElseThrow().url())
                .contains("%22ord-2026-7f3a%22%20cluster%3D%22aks-1%22&earliest=");
        vars.put("filters", engine.filters("datadog", List.of(Map.entry("cluster", "aks-1"))).token());
        assertThat(engine.render("datadog", null, vars).orElseThrow().url())
                .contains("query=correlationId%3Aord-2026-7f3a%20cluster%3A%22aks-1%22&from_ts");
    }

    @Test
    void shouldKnowWhichTemplatesTakeFilters() {
        assertThat(engine.supportsFilters("splunk", null)).isTrue();
        assertThat(engine.supportsFilters("grafana", null)).isFalse();
        assertThat(engine.supportsFilters("custom", "{{base_url}}/s?{{filters}}")).isTrue();
        assertThat(engine.supportsFilters("custom", null)).isFalse();
    }

    @Test
    void shouldAcceptAttributeTokensInTemplates() {
        Map<String, String> vars = vars();
        vars.put("attr.kubernetes.cluster", "aks 1");
        String url = engine.render("custom", "{{base_url}}/s?c={{attr.kubernetes.cluster}}", vars).orElseThrow().url();
        assertThat(url).isEqualTo("https://obs.example.com/s?c=aks%201");
    }
}
