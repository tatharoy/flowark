package com.flowark.api.deeplink;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowark.api.deeplink.adapter.VendorAdapters;
import com.flowark.model.enums.ToolVendor;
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
        return vars;
    }

    @Test
    void shouldRenderSplunkSearchUrl() {
        String url = engine.render(ToolVendor.SPLUNK, null, vars()).orElseThrow().url();
        assertThat(url).startsWith("https://obs.example.com/en-US/app/search/search?q=search%20index%3Dpayments%20")
                .contains("correlationId%3D%22ord-2026-7f3a%22")
                .contains("earliest=2026-10-28T10%3A00%3A00Z")
                .contains("latest=2026-10-28T11%3A00%3A00Z");
    }

    @Test
    void shouldRenderDatadogLogUrl() {
        assertThat(engine.render(ToolVendor.DATADOG, null, vars()).orElseThrow().url())
                .isEqualTo("https://obs.example.com/logs?query=correlationId%3Aord-2026-7f3a&from_ts=1000&to_ts=2000");
    }

    @Test
    void shouldRenderKibanaDiscoverUrl() {
        assertThat(engine.render(ToolVendor.ELK, null, vars()).orElseThrow().url())
                .isEqualTo("https://obs.example.com/app/discover#/?_a=(query:(query_string:"
                        + "(query:'correlationId:ord-2026-7f3a')))");
    }

    @Test
    void shouldRenderDynatraceUrl() {
        assertThat(engine.render(ToolVendor.DYNATRACE, null, vars()).orElseThrow().url())
                .isEqualTo("https://obs.example.com/#loganalysis;query=correlationId%20%3D%20%22ord-2026-7f3a%22");
    }

    @Test
    void shouldFlagGrafanaDatasourceAndCloudWatchRegionWhenMissing() {
        assertThat(engine.render(ToolVendor.GRAFANA, null, vars()).orElseThrow().unresolved())
                .containsExactly("datasource");
        assertThat(engine.render(ToolVendor.CLOUDWATCH, null, vars()).orElseThrow().unresolved())
                .containsExactly("region");
    }

    @Test
    void shouldResolveGrafanaWhenToolSuppliesDatasource() {
        Map<String, String> vars = vars();
        vars.put("datasource", "loki");
        assertThat(engine.render(ToolVendor.GRAFANA, null, vars).orElseThrow().unresolved()).isEmpty();
    }

    @Test
    void shouldPreferToolSpecificTemplateOverVendorDefault() {
        String url = engine.render(ToolVendor.SPLUNK, "{{base_url}}/custom?id={{correlation_id}}", vars())
                .orElseThrow().url();
        assertThat(url).isEqualTo("https://obs.example.com/custom?id=ord-2026-7f3a");
    }

    @Test
    void shouldReturnNothingForCustomToolWithoutTemplate() {
        assertThat(engine.render(ToolVendor.CUSTOM, null, vars())).isEmpty();
        assertThat(engine.render(ToolVendor.CUSTOM, "  ", vars())).isEmpty();
    }
}
