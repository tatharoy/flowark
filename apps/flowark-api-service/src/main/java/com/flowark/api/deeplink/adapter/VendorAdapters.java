package com.flowark.api.deeplink.adapter;

import com.flowark.model.enums.ToolVendor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** One adapter bean per supported vendor; templates follow the Technical Architecture, section 8.3. */
@Configuration
public class VendorAdapters {

    private static ToolAdapter adapter(ToolVendor vendor, String template) {
        return new ToolAdapter() {
            @Override
            public ToolVendor vendor() {
                return vendor;
            }

            @Override
            public String defaultSearchTemplate() {
                return template;
            }
        };
    }

    @Bean
    public ToolAdapter splunkAdapter() {
        return adapter(ToolVendor.SPLUNK, "{{base_url}}/en-US/app/search/search?q=search%20index%3D{{index}}%20"
                + "{{identifier_field}}%3D%22{{correlation_id}}%22&earliest={{time_from}}&latest={{time_to}}");
    }

    @Bean
    public ToolAdapter datadogAdapter() {
        return adapter(ToolVendor.DATADOG, "{{base_url}}/logs?query={{identifier_field}}%3A{{correlation_id}}"
                + "&from_ts={{time_from_epoch}}&to_ts={{time_to_epoch}}");
    }

    @Bean
    public ToolAdapter elkAdapter() {
        return adapter(ToolVendor.ELK, "{{base_url}}/app/discover#/?_a=(query:(query_string:"
                + "(query:'{{identifier_field}}:{{correlation_id}}')))");
    }

    @Bean
    public ToolAdapter dynatraceAdapter() {
        return adapter(ToolVendor.DYNATRACE,
                "{{base_url}}/#loganalysis;query={{identifier_field}}%20%3D%20%22{{correlation_id}}%22");
    }

    @Bean
    public ToolAdapter grafanaAdapter() {
        return adapter(ToolVendor.GRAFANA, "{{base_url}}/explore?left=%5B%5B%22{{time_from}}%22,%22{{time_to}}%22,"
                + "%22{{datasource}}%22,%7B%22expr%22:%22{{identifier_field}}%3D{{correlation_id}}%22%7D%5D%5D");
    }

    @Bean
    public ToolAdapter cloudWatchAdapter() {
        return adapter(ToolVendor.CLOUDWATCH, "{{base_url}}/cloudwatch/home?region={{region}}#logsV2:logs-insights"
                + "$3FqueryDetail$3D~(query~'fields*20*40timestamp*2c*20*40message*0a*7c*20filter*20"
                + "{{identifier_field}}*3d*22{{correlation_id}}*22)");
    }

    @Bean
    public ToolAdapter customAdapter() {
        return adapter(ToolVendor.CUSTOM, null);
    }
}
