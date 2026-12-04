package com.flowark.api.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowark.api.config.AgentProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class RunTokenServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-05T10:00:00Z");

    private RunTokenService service(String secret, Instant now) {
        return new RunTokenService(secret, new ObjectMapper(), new AgentProperties(null, null,
                Duration.ofMinutes(10), null, null), Clock.fixed(now, ZoneOffset.UTC));
    }

    @Test
    void shouldCarryTheRunAndItsProductAndEnvironment() {
        RunTokenService service = service("secret-a", NOW);
        RunTokenService.Claims claims = service.verify(service.issue("run-1", 7, 3));
        assertThat(claims.runId()).isEqualTo("run-1");
        assertThat(claims.productId()).isEqualTo(7);
        assertThat(claims.environmentId()).isEqualTo(3);
        assertThat(claims.expires()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
    }

    @Test
    void shouldRejectAnExpiredToken() {
        String token = service("secret-a", NOW).issue("run-1", 7, 3);
        assertThat(service("secret-a", NOW.plus(Duration.ofMinutes(11))).verify(token)).isNull();
    }

    @Test
    void shouldRejectATokenSignedWithAnotherSecretOrChanged() {
        String token = service("secret-a", NOW).issue("run-1", 7, 3);
        assertThat(service("secret-b", NOW).verify(token)).isNull();
        String signature = token.split("\\.")[1];
        String other = service("secret-a", NOW).issue("run-2", 7, 3).split("\\.")[0];
        assertThat(service("secret-a", NOW).verify(other + "." + signature)).isNull();
    }

    @Test
    void shouldRejectGarbage() {
        RunTokenService service = service("secret-a", NOW);
        assertThat(service.verify(null)).isNull();
        assertThat(service.verify("")).isNull();
        assertThat(service.verify("abc")).isNull();
        assertThat(service.verify("abc.def")).isNull();
        assertThat(service.verify(".")).isNull();
    }
}
