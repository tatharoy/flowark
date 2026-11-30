package com.flowark.api.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class SuggestionsTest {

    private final List<String> known = List.of("Azure AKS cluster", "Splunk", "Datadog");

    @Test
    void shouldSuggestTheClosestNameForATypo() {
        assertThat(Suggestions.closest("azure aks clustr", known)).contains("Azure AKS cluster");
        assertThat(Suggestions.closest("Splank", known)).contains("Splunk");
    }

    @Test
    void shouldNotSuggestAnythingForAnUnrelatedName() {
        assertThat(Suggestions.closest("Kafka", known)).isEmpty();
        assertThat(Suggestions.closest("x", List.of())).isEmpty();
        assertThat(Suggestions.closest(null, known)).isEmpty();
    }

    @Test
    void shouldFormatAHintOrNothing() {
        assertThat(Suggestions.hint("Splank", known)).isEqualTo(" Did you mean 'Splunk'?");
        assertThat(Suggestions.hint("Kafka", known)).isEmpty();
    }
}
