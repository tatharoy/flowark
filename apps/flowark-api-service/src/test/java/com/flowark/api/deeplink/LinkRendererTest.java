package com.flowark.api.deeplink;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class LinkRendererTest {

    @Test
    void shouldResolveCorrelationIdVariable() {
        LinkRenderer.Rendered rendered = LinkRenderer.render("{{base_url}}/s?q={{correlation_id}}",
                Map.of("base_url", "https://x.example.com/", "correlation_id", "ord-1"));
        assertThat(rendered.url()).isEqualTo("https://x.example.com/s?q=ord-1");
        assertThat(rendered.unresolved()).isEmpty();
    }

    @Test
    void shouldUrlEncodeVariableValuesButNotBaseUrl() {
        LinkRenderer.Rendered rendered = LinkRenderer.render("{{base_url}}/s?q={{correlation_id}}",
                Map.of("base_url", "https://x.example.com", "correlation_id", "a b&c=\"d\""));
        assertThat(rendered.url()).isEqualTo("https://x.example.com/s?q=a%20b%26c%3D%22d%22");
    }

    @Test
    void shouldFlagUnresolvedVariablesAndLeaveThemLiteral() {
        LinkRenderer.Rendered rendered = LinkRenderer.render("{{base_url}}/s?r={{region}}&r2={{region}}&d={{datasource}}",
                Map.of("base_url", "https://x"));
        assertThat(rendered.url()).isEqualTo("https://x/s?r={{region}}&r2={{region}}&d={{datasource}}");
        assertThat(rendered.unresolved()).containsExactly("region", "datasource");
    }

    @Test
    void shouldNotTreatReplacementTextAsRegexReferences() {
        LinkRenderer.Rendered rendered = LinkRenderer.render("{{correlation_id}}", Map.of("correlation_id", "$1\\x"));
        assertThat(rendered.url()).isEqualTo("%241%5Cx");
    }

    @Test
    void shouldNotResolveVariablesInjectedThroughValues() {
        LinkRenderer.Rendered rendered = LinkRenderer.render("{{correlation_id}}|{{index}}",
                Map.of("correlation_id", "{{index}}", "index", "secret"));
        assertThat(rendered.url()).isEqualTo("%7B%7Bindex%7D%7D|secret");
    }
}
