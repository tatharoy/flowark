package com.flowark.api.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * One log line per API call: method, path, status and time. Successful calls are INFO, client errors WARN and server
 * errors ERROR. Every call gets a request id (also returned as {@code X-Request-Id}) that is in the log pattern through
 * the MDC and in the lines the exception handler writes, so a failure seen in the UI can be found in the log.
 * Query strings and bodies are never logged: they can hold identifiers, addresses and secrets.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RequestLoggingFilter extends OncePerRequestFilter {

    /** MDC key of the request id. */
    public static final String REQUEST_ID = "requestId";

    private static final Logger LOG = LoggerFactory.getLogger("flowark.api.request");

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String requestId = UUID.randomUUID().toString().substring(0, 8);
        MDC.put(REQUEST_ID, requestId);
        response.setHeader("X-Request-Id", requestId);
        long start = System.nanoTime();
        Exception failure = null;
        try {
            chain.doFilter(request, response);
        } catch (ServletException | IOException | RuntimeException e) {
            failure = e;
            throw e;
        } finally {
            int status = failure == null ? response.getStatus() : 500;
            if (failure != null) {
                LOG.error("{} {} failed after {} ms", request.getMethod(), path(request), millis(start), failure);
            } else if (status >= 500) {
                LOG.error("{} {} -> {} in {} ms", request.getMethod(), path(request), status, millis(start));
            } else if (status >= 400) {
                LOG.warn("{} {} -> {} in {} ms", request.getMethod(), path(request), status, millis(start));
            } else {
                LOG.info("{} {} -> {} in {} ms", request.getMethod(), path(request), status, millis(start));
            }
            MDC.remove(REQUEST_ID);
        }
    }

    private static long millis(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    /** The path with line breaks and other control characters removed, so a request cannot forge log lines. */
    private static String path(HttpServletRequest request) {
        return request.getRequestURI().replaceAll("[\\p{Cntrl}]", "_");
    }
}
