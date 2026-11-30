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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;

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

    private final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/products/7/workflows");

    @Test
    void shouldLogUnexpectedErrorsAtErrorWithTheStackTraceButReturnNoInternals() {
        var response = handler.unexpected(new IllegalStateException("db password is hunter2"), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody().message()).isEqualTo("An unexpected error occurred");
        assertThat(lines.list).singleElement().satisfies(e -> {
            assertThat(e.getLevel()).isEqualTo(Level.ERROR);
            assertThat(e.getThrowableProxy().getClassName()).isEqualTo(IllegalStateException.class.getName());
            assertThat(e.getThrowableProxy().getStackTraceElementProxyArray()).isNotEmpty();
        });
    }

    @Test
    void shouldLogRejectedRequestsAtWarnWithTheReasonAndNoStackTrace() {
        handler.notFound(new ResourceNotFoundException("Product 7 not found"), request);
        handler.badRequest(new BadRequestException("Name is required"), request);

        assertThat(lines.list).hasSize(2).allSatisfy(e -> {
            assertThat(e.getLevel()).isEqualTo(Level.WARN);
            assertThat(e.getThrowableProxy()).isNull();
        });
        assertThat(lines.list.get(0).getFormattedMessage()).endsWith("rejected (404): Product 7 not found");
        assertThat(lines.list.get(1).getFormattedMessage()).endsWith("rejected (400): Name is required");
    }

    @Test
    void shouldNameTheOperationOfTheControllerMethodThatFailed() throws Exception {
        var method = new org.springframework.web.method.HandlerMethod(new SampleController(),
                SampleController.class.getMethod("create"));
        request.setAttribute(org.springframework.web.servlet.HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE, method);

        handler.notFound(new ResourceNotFoundException("Product 7 not found"), request);

        assertThat(lines.list.get(0).getFormattedMessage())
                .isEqualTo("createWorkflow rejected (404): Product 7 not found");
    }

    @Test
    void shouldFallBackToTheMethodAndPathWhenNoControllerWasReached() {
        handler.notFound(new ResourceNotFoundException("gone"), request);

        assertThat(lines.list.get(0).getFormattedMessage())
                .startsWith("POST /api/v1/products/7/workflows rejected (404)");
    }

    @Test
    void shouldLogAnIntegrityViolationAtErrorWithTheStackButAnswerConflict() {
        var response = handler.integrity(new DataIntegrityViolationException("duplicate key"), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(lines.list).singleElement().satisfies(e -> {
            assertThat(e.getLevel()).isEqualTo(Level.ERROR);
            assertThat(e.getThrowableProxy()).isNotNull();
        });
    }

    static class SampleController {
        @io.swagger.v3.oas.annotations.Operation(operationId = "createWorkflow")
        public void create() {
        }
    }

    @Test
    void shouldKeepALogLineOnOneLineWhenTheMessageEchoesRequestInput() {
        handler.badRequest(new BadRequestException("bad\nFAKE LOG LINE"), request);

        assertThat(lines.list.get(0).getFormattedMessage()).doesNotContain("\n");
    }
}
