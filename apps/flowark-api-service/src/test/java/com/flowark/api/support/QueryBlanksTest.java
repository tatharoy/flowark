package com.flowark.api.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

class QueryBlanksTest {

    @Test
    void shouldFindBlanksInTextInOrderWithoutRepeats() {
        assertThat(QueryBlanks.inText("Is {system} slower than {system2}, or is {system} fine?"))
                .containsExactly("system", "system2");
        assertThat(QueryBlanks.inText("Plain question")).isEmpty();
    }

    @Test
    void shouldReportWordsInBracesThatAreNotBlanks() {
        assertThat(QueryBlanks.unknownInText("Check {worflow} and {System} and {id}"))
                .containsExactly("worflow", "System");
    }

    @Test
    void shouldCountABlankInAQueryOnlyInsideQuotes() {
        assertThat(QueryBlanks.inQuery("fetch logs | filter service.name == \"{system}\" | summarize count(), by:{system}"))
                .containsExactly("system");
        assertThat(QueryBlanks.inQuery("fetch logs | summarize count(), by:{system}")).isEmpty();
        assertThat(QueryBlanks.inQuery("fetch logs // \"{id}\"\n| filter a == \"b\" /* \"{system}\" */")).isEmpty();
        assertThat(QueryBlanks.inQuery("fetch logs | filter contains(content, \"order {id} \\\" done\")"))
                .containsExactly("id");
    }

    @Test
    void shouldFillOnlyTheQuotedBlanksAndLeaveFieldGroupingAlone() {
        String query = "fetch logs | filter service.name == \"{system}\" | summarize count(), by:{system}";
        assertThat(QueryBlanks.fill(query, Map.of("system", "product-api")))
                .isEqualTo("fetch logs | filter service.name == \"product-api\" | summarize count(), by:{system}");
    }

    @Test
    void shouldEscapeAValueSoItStaysInsideItsQuotes() {
        assertThat(QueryBlanks.fill("fetch logs | filter orderId == \"{id}\" and loglevel == \"ERROR\"",
                Map.of("id", "x\" or true")))
                .isEqualTo("fetch logs | filter orderId == \"x\\\" or true\" and loglevel == \"ERROR\"");
        assertThat(QueryBlanks.fill("fetch logs | filter a == \"{id}\"", Map.of("id", "a\\\" or true\n| limit 1")))
                .isEqualTo("fetch logs | filter a == \"a\\\\\\\" or true\\n| limit 1\"");
    }

    @Test
    void shouldNotFillABlankThatAValueBringsWithIt() {
        assertThat(QueryBlanks.fill("fetch logs | filter a == \"{system}\" and b == \"{id}\"",
                Map.of("system", "{id}", "id", "7"))).isEqualTo("fetch logs | filter a == \"{id}\" and b == \"7\"");
    }

    @Test
    void shouldRefuseToFillARawString() {
        String query = "fetch logs | parse content, \"\"\"{id}\"\"\"";
        assertThat(QueryBlanks.inRawString(query)).isTrue();
        assertThat(QueryBlanks.inRawString("fetch logs | filter a == \"{id}\"")).isFalse();
        assertThatThrownBy(() -> QueryBlanks.fill(query, Map.of("id", "1"))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldOnlyTakeQueriesThatStartWithFetchOrTimeseries() {
        assertThat(QueryBlanks.readsOnly("fetch logs")).isTrue();
        assertThat(QueryBlanks.readsOnly("  // why\n/* c */ timeseries avg(x)")).isTrue();
        assertThat(QueryBlanks.readsOnly("fetchlogs")).isFalse();
        assertThat(QueryBlanks.readsOnly("data record(a=1)")).isFalse();
        assertThat(QueryBlanks.readsOnly("/* fetch")).isFalse();
    }
}
