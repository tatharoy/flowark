package com.flowark.api.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class HttpAgentClientTest {

    private List<String> read(String... lines) {
        List<String> events = new ArrayList<>();
        HttpAgentClient.readEvents(List.of(lines).iterator(), events::add);
        return events;
    }

    @Test
    void shouldReadOneEventPerBlankLineUsingTheDataLines() {
        assertThat(read("event: plan", "data: {\"a\":1}", "", ": keep-alive", "event: answer",
                "data:{\"b\":2}", "")).containsExactly("{\"a\":1}", "{\"b\":2}");
    }

    @Test
    void shouldKeepAnEventWithoutATrailingBlankLine() {
        assertThat(read("data: {\"a\":1}")).containsExactly("{\"a\":1}");
        assertThat(read("", "event: ping", "")).isEmpty();
    }
}
