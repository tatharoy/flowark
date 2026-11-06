package com.flowark.api.deeplink.adapter;

import java.util.function.BinaryOperator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** One adapter bean per supported vendor; templates follow the Technical Architecture, section 8.3. */
@Configuration
public class VendorAdapters {

    private static String quote(String value) {
        return "\"" + value.replace("\"", "\\\"") + "\"";
    }

    private static ToolAdapter adapter(String vendor, String template, BinaryOperator<String> clause,
                                       String separator) {
        return new ToolAdapter() {
            @Override
            public String vendor() {
                return vendor;
            }

            @Override
            public String defaultSearchTemplate() {
                return template;
            }

            @Override
            public String clause(String field, String value) {
                return clause.apply(field, value);
            }

            @Override
            public String separator() {
                return separator;
            }
        };
    }

    private static ToolAdapter adapter(String vendor, String template) {
        return adapter(vendor, template, (f, v) -> f + "=" + quote(v), " ");
    }

    @Bean
    public ToolAdapter splunkAdapter() {
        return adapter("splunk", "{{base_url}}/en-US/app/search/search?q=search%20index%3D{{index}}%20"
                + "{{identifier_field}}%3D%22{{correlation_id}}%22{{filters}}&earliest={{time_from}}&latest={{time_to}}");
    }

    @Bean
    public ToolAdapter datadogAdapter() {
        return adapter("datadog", "{{base_url}}/logs?query={{identifier_field}}%3A{{correlation_id}}{{filters}}"
                + "&from_ts={{time_from_epoch}}&to_ts={{time_to_epoch}}", (f, v) -> f + ":" + quote(v), " ");
    }

    @Bean
    public ToolAdapter elkAdapter() {
        return adapter("elk", "{{base_url}}/app/discover#/?_a=(query:(query_string:"
                + "(query:'{{identifier_field}}:{{correlation_id}}{{filters}}')))", (f, v) -> f + ":" + quote(v),
                " AND ");
    }

    @Bean
    public ToolAdapter dynatraceAdapter() {
        return adapter("dynatrace", "{{base_url}}/#loganalysis;query={{identifier_field}}%20%3D%20%22"
                + "{{correlation_id}}%22{{filters}}", (f, v) -> f + " = " + quote(v), " AND ");
    }

    @Bean
    public ToolAdapter grafanaAdapter() {
        return adapter("grafana", "{{base_url}}/explore?left=%5B%5B%22{{time_from}}%22,%22{{time_to}}%22,"
                + "%22{{datasource}}%22,%7B%22expr%22:%22{{identifier_field}}%3D{{correlation_id}}%22%7D%5D%5D");
    }

    @Bean
    public ToolAdapter cloudWatchAdapter() {
        return adapter("cloudwatch", "{{base_url}}/cloudwatch/home?region={{region}}#logsV2:logs-insights"
                + "$3FqueryDetail$3D~(query~'fields*20*40timestamp*2c*20*40message*0a*7c*20filter*20"
                + "{{identifier_field}}*3d*22{{correlation_id}}*22)");
    }

    @Bean
    public ToolAdapter customAdapter() {
        return adapter("custom", null);
    }
}
