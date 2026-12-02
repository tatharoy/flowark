package com.flowark.api.support;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class DashboardReferencesTest {

    private static String ref(String vendor, String url) {
        return DashboardReferences.ref(vendor, url);
    }

    @Test
    void shouldReadTheDynatraceDashboardIdFromTheDashboardsAppPath() {
        assertThat(ref("dynatrace", "https://abc12345.apps.dynatrace.com/ui/apps/dynatrace.dashboards/dashboard/"
                + "3f2b8c1e-aaaa-4bbb-8ccc-1234567890ab")).isEqualTo("3f2b8c1e-aaaa-4bbb-8ccc-1234567890ab");
        assertThat(ref("dynatrace", "https://abc12345.apps.dynatrace.com/ui/apps/dynatrace.dashboards/dashboard/abc-1/"))
                .isEqualTo("abc-1");
        assertThat(ref("dynatrace", "https://abc12345.apps.dynatrace.com/ui/apps/dynatrace.dashboards/dashboard/abc-1"
                + "?gtf=-2h&gf=all")).isEqualTo("abc-1");
    }

    @Test
    void shouldReadTheDynatraceIdFromAQueryOrAClassicFragment() {
        assertThat(ref("dynatrace", "https://abc12345.apps.dynatrace.com/ui/apps/dynatrace.dashboards/dashboards?id=xyz-9&gtf=-1h"))
                .isEqualTo("xyz-9");
        assertThat(ref("dynatrace", "https://env.live.dynatrace.com/#dashboard;gtf=-2h;id=11111111-2222-3333-4444-555555555555"))
                .isEqualTo("11111111-2222-3333-4444-555555555555");
        assertThat(ref("Dynatrace", "https://abc12345.apps.dynatrace.com/ui/apps/dynatrace.dashboards/dashboards")).isNull();
    }

    @Test
    void shouldReadTheGrafanaUid() {
        assertThat(ref("grafana", "https://grafana.example.com/d/kafka-lag-uid/kafka-lag?orgId=1&from=now-6h"))
                .isEqualTo("kafka-lag-uid");
        assertThat(ref("grafana", "http://localhost:3200/d/AbC123xyz/")).isEqualTo("AbC123xyz");
        assertThat(ref("grafana", "http://localhost:3200/d-solo/panelUid/slug?panelId=2")).isEqualTo("panelUid");
        assertThat(ref("grafana", "https://grafana.example.com/dashboards")).isNull();
    }

    @Test
    void shouldReadTheDatadogDashboardId() {
        assertThat(ref("datadog", "https://app.datadoghq.com/dashboard/abc-def-ghi/service-overview?from_ts=1&live=true"))
                .isEqualTo("abc-def-ghi");
        assertThat(ref("datadog", "https://app.datadoghq.eu/dashboard/xyz-123-456/")).isEqualTo("xyz-123-456");
        assertThat(ref("datadog", "https://app.datadoghq.com/dashboard/lists")).isNull();
    }

    @Test
    void shouldReadTheSplunkDashboardNameAndDecodeIt() {
        assertThat(ref("splunk", "https://splunk.example.com/en-US/app/search/payments_overview")).isEqualTo("payments_overview");
        assertThat(ref("splunk", "https://splunk.example.com/en-US/app/shopflark/Order%20Funnel?earliest=-4h"))
                .isEqualTo("Order Funnel");
        assertThat(ref("splunk", "https://splunk.example.com/en-US/dashboards/kafka_consumers/")).isEqualTo("kafka_consumers");
        assertThat(ref("splunk", "https://splunk.example.com/en-US/app/search/search?q=index%3Dx")).isNull();
        assertThat(ref("splunk", "https://splunk.example.com/en-US/app/search/")).isNull();
    }

    @Test
    void shouldReturnNullForAnUnknownVendorOrAnEmptyUrl() {
        assertThat(ref("kibana", "https://kibana.example.com/app/dashboards#/view/abc")).isNull();
        assertThat(ref(null, "https://x/d/abc")).isNull();
        assertThat(ref("grafana", null)).isNull();
        assertThat(ref("grafana", "  ")).isNull();
    }
}
