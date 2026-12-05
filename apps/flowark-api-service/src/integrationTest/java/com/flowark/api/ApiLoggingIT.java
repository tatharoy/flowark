package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * What an API call was asked and what it did is in the log: an INFO line when a controller is called, an INFO line
 * when a write succeeded, and a WARN with the reason (no stack trace) when it was rejected.
 */
class ApiLoggingIT extends AbstractApiIT {

    private final Logger logger = (Logger) LoggerFactory.getLogger("com.flowark.api");
    private ListAppender<ILoggingEvent> lines;

    @BeforeEach
    void capture() {
        lines = new ListAppender<>();
        lines.start();
        logger.addAppender(lines);
    }

    @AfterEach
    void release() {
        logger.detachAppender(lines);
    }

    private List<ILoggingEvent> fromControllers() {
        return lines.list.stream().filter(e -> e.getLoggerName().contains(".web.controller.")).toList();
    }

    @Test
    void shouldLogWhenAWriteStartsAndWhenItSucceeds() throws Exception {
        organization("Logged Org");

        assertThat(fromControllers().stream().filter(e -> e.getLevel() == Level.INFO)
                .filter(e -> e.getFormattedMessage().contains("Logged Org")))
                .hasSizeGreaterThanOrEqualTo(2);
    }

    @Test
    void shouldLogARejectedCallAsAWarnWithTheOperationAndTheReasonButNoStackTrace() throws Exception {
        mvc.perform(get("/api/v1/products/999999")).andExpect(status().isNotFound());

        assertThat(lines.list).anySatisfy(e -> {
            assertThat(e.getLevel()).isEqualTo(Level.WARN);
            assertThat(e.getFormattedMessage()).contains("rejected (404)").contains("999999");
            assertThat(e.getThrowableProxy()).isNull();
        });
    }

    @Test
    void shouldNotLogAnInvestigationIdentifier() throws Exception {
        long productId = product("Quiet Product");

        mvc.perform(get("/api/v1/products/" + productId + "/investigations/context")
                .param("identifier", "order-secret-4711"));
        postJson("/api/v1/products/" + productId + "/investigations",
                Map.of("identifier", "order-secret-4711", "environmentId", 1));

        assertThat(lines.list).noneMatch(e -> e.getFormattedMessage().contains("order-secret-4711"));
    }
}
