package com.flowark.api.web;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.GlobalExceptionHandler;
import com.flowark.api.web.exception.ResourceNotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;

class GlobalExceptionHandlerTest {

    private final Logger logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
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
    void shouldLogUnexpectedErrorsAtErrorWithTheStackTraceButReturnNoInternals() {
        var response = handler.unexpected(new IllegalStateException("db password is hunter2"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody().message()).isEqualTo("An unexpected error occurred");
        assertThat(lines.list).singleElement().satisfies(e -> {
            assertThat(e.getLevel()).isEqualTo(Level.ERROR);
            assertThat(e.getThrowableProxy().getClassName()).isEqualTo(IllegalStateException.class.getName());
            assertThat(e.getThrowableProxy().getStackTraceElementProxyArray()).isNotEmpty();
        });
    }

    @Test
    void shouldLogRejectedRequestsAtWarnWithTheReason() {
        handler.notFound(new ResourceNotFoundException("Product 7 not found"));
        handler.badRequest(new BadRequestException("Name is required"));

        assertThat(lines.list).hasSize(2).allSatisfy(e -> assertThat(e.getLevel()).isEqualTo(Level.WARN));
        assertThat(lines.list.get(0).getFormattedMessage()).contains("Product 7 not found");
        assertThat(lines.list.get(1).getFormattedMessage()).contains("Name is required");
    }

    @Test
    void shouldKeepALogLineOnOneLineWhenTheMessageEchoesRequestInput() {
        handler.badRequest(new BadRequestException("bad\nFAKE LOG LINE"));

        assertThat(lines.list.get(0).getFormattedMessage()).doesNotContain("\n");
    }
}
