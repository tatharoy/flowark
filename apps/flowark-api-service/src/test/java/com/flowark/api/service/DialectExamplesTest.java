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
        List<DialectExample> splunk = examples.of("splunk");

        assertThat(splunk).singleElement().satisfies(e -> {
            assertThat(e.kind()).isEqualTo(LinkKind.LOG_SEARCH);
            assertThat(e.address()).isEqualTo("https://splunk.example.com");
            assertThat(e.url()).startsWith("https://splunk.example.com/");
            assertThat(e.query()).startsWith("search index=");
        });
    }

    @Test
    void shouldOfferOneExamplePerKindForAVendorWithSeveralKinds() {
        assertThat(examples.of("datadog")).extracting(DialectExample::kind)
                .containsExactlyInAnyOrder(LinkKind.LOG_SEARCH, LinkKind.SERVICE, LinkKind.TRACE, LinkKind.PROBLEMS);
    }

    @Test
    void shouldReturnNothingForAnUnknownVendorOrAnUnsafeName() {
        assertThat(examples.of("loki-custom")).isEmpty();
        assertThat(examples.of("../application")).isEmpty();
    }
}
