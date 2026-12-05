package com.flowark.api.support;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowark.api.config.AgentProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Signed, short-lived token that carries one run's permissions to the agent service and back on every tool callback:
 * {@code base64url(claims).base64url(HMAC-SHA256)}. Nothing is stored; the signature and the expiry are the check.
 */
@Component
public class RunTokenService {

    /** What a token says: the run, the product and environment it may read, and when it stops working. */
    public record Claims(String runId, long productId, long environmentId, Instant expires) {
    }

    private record Wire(String runId, long productId, long environmentId, long exp) {
    }

    private final SecretKeySpec key;
    private final ObjectMapper mapper;
    private final AgentProperties properties;
    private final Clock clock;

    public RunTokenService(@Value("${flowark.security.secret}") String secret, ObjectMapper mapper,
                           AgentProperties properties, Clock clock) {
        this.key = new SecretKeySpec(("flowark-run-token:" + secret).getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        this.mapper = mapper;
        this.properties = properties;
        this.clock = clock;
    }

    public String issue(String runId, long productId, long environmentId) {
        Instant exp = clock.instant().plus(properties.tokenTtl());
        try {
            String claims = Base64.getUrlEncoder().withoutPadding().encodeToString(
                    mapper.writeValueAsBytes(new Wire(runId, productId, environmentId, exp.getEpochSecond())));
            return claims + "." + sign(claims);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot write the run token", e);
        }
    }

    /** The claims when the signature matches and the token has not expired, otherwise null. */
    public Claims verify(String token) {
        if (token == null) {
            return null;
        }
        int dot = token.indexOf('.');
        if (dot <= 0 || dot == token.length() - 1) {
            return null;
        }
        String claims = token.substring(0, dot);
        if (!MessageDigest.isEqual(sign(claims).getBytes(StandardCharsets.UTF_8),
                token.substring(dot + 1).getBytes(StandardCharsets.UTF_8))) {
            return null;
        }
        try {
            Wire wire = mapper.readValue(Base64.getUrlDecoder().decode(claims), Wire.class);
            Instant exp = Instant.ofEpochSecond(wire.exp());
            return exp.isBefore(clock.instant()) ? null
                    : new Claims(wire.runId(), wire.productId(), wire.environmentId(), exp);
        } catch (java.io.IOException | IllegalArgumentException e) {
            return null;
        }
    }

    private String sign(String claims) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    mac.doFinal(claims.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is not available", e);
        }
    }
}
