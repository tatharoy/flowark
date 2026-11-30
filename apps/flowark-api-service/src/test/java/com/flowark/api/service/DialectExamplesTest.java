package com.flowark.api.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowark.model.catalog.DialectExample;
import com.flowark.model.enums.LinkKind;
import java.util.List;
import org.junit.jupiter.api.Test;

class DialectExamplesTest {

    private final DialectExamples examples = new DialectExamples();

    @Test
    void shouldOfferTheFirstExampleWithAUrlForSplunkLogSearch() {
        List<DialectExample> splunk = examples.of("splunk", 1);

        assertThat(splunk).singleElement().satisfies(e -> {
            assertThat(e.kind()).isEqualTo(LinkKind.LOG_SEARCH);
            assertThat(e.address()).isEqualTo("https://splunk.example.com");
            assertThat(e.url()).startsWith("https://splunk.example.com/");
            assertThat(e.query()).startsWith("search index=");
        });
    }

    @Test
    void shouldOfferOneExamplePerKindForAVendorWithSeveralKinds() {
        assertThat(examples.of("datadog", 1)).extracting(DialectExample::kind)
                .containsExactlyInAnyOrder(LinkKind.LOG_SEARCH, LinkKind.SERVICE, LinkKind.TRACE, LinkKind.PROBLEMS);
    }

    @Test
    void shouldReadTheExamplesOfTheRequestedDialectFile() {
        assertThat(examples.of("dynatrace", 2)).filteredOn(e -> e.kind() == LinkKind.LOG_SEARCH).singleElement()
                .satisfies(e -> assertThat(e.url()).contains("/ui/apps/dynatrace.logs/intent/view_query"));
        assertThat(examples.of("dynatrace", 3)).singleElement()
                .satisfies(e -> assertThat(e.url()).contains("/e/abc-123/ui/log-monitoring"));
        assertThat(examples.of("dynatrace", 9)).isEmpty();
    }

    @Test
    void shouldReturnNothingForAnUnknownVendorOrAnUnsafeName() {
        assertThat(examples.of("loki-custom", 1)).isEmpty();
        assertThat(examples.of("../application", 1)).isEmpty();
    }
}
