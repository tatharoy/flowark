package com.flowark.api.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class TokenScanTest {

    @Test
    void shouldFindATokenAnywhereInTheText() {
        for (String token : List.of("dt0s16.ABCDEFGH.0123456789", "dt0c01.ABCDEFGH.0123456789", "sk-ant-api03-abcdefgh",
                "xoxb-123456-abcdef", "ghp_abcdefghijklmnop", "AKIAIOSFODNN7EXAMPLE")) {
            assertThat(TokenScan.looksLikeToken("fetch logs | filter t == \"" + token + "\"")).as(token).isTrue();
        }
    }

    @Test
    void shouldLetOrdinaryWordsThrough() {
        for (String text : List.of("disk-usage-of-the-payment-service", "task-force-reporting", "Ask sk- things",
                "What is the risk-assessment of {system}?")) {
            assertThat(TokenScan.looksLikeToken(text)).as(text).isFalse();
        }
        assertThat(TokenScan.looksLikeToken(null)).isFalse();
    }
}
