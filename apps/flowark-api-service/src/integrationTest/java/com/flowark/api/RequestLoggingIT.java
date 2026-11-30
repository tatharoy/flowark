package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.flowark.model.environment.EnvironmentRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** Every API call leaves one log line, so what a user did in the UI can be found in the backend log. */
class RequestLoggingIT extends AbstractApiIT {

    private final Logger logger = (Logger) LoggerFactory.getLogger("flowark.api.request");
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

    @Test
    void shouldLogSuccessfulCallsAtInfoWithMethodPathAndStatus() throws Exception {
        mvc.perform(get("/api/v1/organizations")).andExpect(status().isOk());

        assertThat(lines.list).anySatisfy(e -> {
            assertThat(e.getLevel()).isEqualTo(Level.INFO);
            assertThat(e.getFormattedMessage()).startsWith("GET /api/v1/organizations -> 200 in ");
        });
    }

    @Test
    void shouldLogCreatingAnEnvironmentLikeAnyOtherCall() throws Exception {
        long organizationId = organization("Logging Org");

        postJson("/api/v1/organizations/" + organizationId + "/environments",
                new EnvironmentRequest("stage", "Preprod", false, null, null)).andExpect(status().isCreated());

        assertThat(lines.list).anySatisfy(e -> {
            assertThat(e.getLevel()).isEqualTo(Level.INFO);
            assertThat(e.getFormattedMessage())
                    .startsWith("POST /api/v1/organizations/" + organizationId + "/environments -> 201");
        });
    }

    @Test
    void shouldLogRejectedCallsAtWarn() throws Exception {
        mvc.perform(get("/api/v1/products/999999")).andExpect(status().isNotFound());

        assertThat(lines.list).anySatisfy(e -> {
            assertThat(e.getLevel()).isEqualTo(Level.WARN);
            assertThat(e.getFormattedMessage()).startsWith("GET /api/v1/products/999999 -> 404");
        });
    }

    @Test
    void shouldNeverLogTheQueryString() throws Exception {
        mvc.perform(get("/api/v1/organizations").param("secret", "hunter2")).andExpect(status().isOk());

        assertThat(lines.list).noneMatch(e -> e.getFormattedMessage().contains("hunter2"));
    }

    @Test
    void shouldReturnTheRequestIdSoAUiErrorCanBeFoundInTheLog() throws Exception {
        mvc.perform(get("/api/v1/organizations"))
                .andExpect(header().string("X-Request-Id", org.hamcrest.Matchers.matchesPattern("[0-9a-f]{8}")));
    }

    @Test
    void shouldNotLogOutsideTheApi() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());

        assertThat(lines.list).isEmpty();
    }
}
