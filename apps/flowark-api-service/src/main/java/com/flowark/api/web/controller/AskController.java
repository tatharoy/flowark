package com.flowark.api.web.controller;

import com.flowark.api.agent.AgentUnavailableException;
import com.flowark.api.config.AskExecutor;
import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.AskService;
import com.flowark.model.agent.AgentMessages.ClarificationAnswer;
import com.flowark.model.agent.AskRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.io.IOException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Natural-language Investigate: ask a question and read the answer as it streams in. */
@Slf4j
@RestController
@RequestMapping("/api/v1/products/{productId}/ask")
@Tag(name = "Ask")
public class AskController {

    private static final long TIMEOUT_MS = 10 * 60 * 1000L;

    private final AskService service;
    private final AskExecutor executor;

    public AskController(AskService service, AskExecutor executor) {
        this.service = service;
        this.executor = executor;
    }

    @PostMapping(produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(operationId = "ask", summary = "Ask a question in plain words (server-sent events)",
            description = "Natural-language Investigate. Send the question and the environment; optionally the "
                    + "identifier, workflow and system to pre-fill. The response is a stream of server-sent events, "
                    + "each named by its type with the JSON event as data: `plan`, `progress`, `system_result` (one "
                    + "typed finding per system, as soon as it is checked), `clarify` (a question with "
                    + "buttons; there may be several in one run, at most four; answer each at "
                    + "`/ask/{runId}/clarification`), `answer`, `usage` (tokens and cost), "
                    + "`fallback` and `error`. Every event has `version`, `runId` and an increasing `seq`, and was "
                    + "validated against the `flowark/v1` contract before it was sent.\n\n"
                    + "The run id is returned in the `X-Flowark-Request` header and appears in every log line of "
                    + "the run. If the agent service is not set up, AI is switched off for the environment, the "
                    + "monthly spend cap is reached, or the agent service fails before any result, the stream is one "
                    + "`fallback` event with the message (\"AI query failed, check directly\" for failures) and the "
                    + "MVP links under `data.result` when the question names an identifier, workflow or system. "
                    + "Nothing about the run is stored.")
    @Errors({400, 404})
    public ResponseEntity<SseEmitter> ask(@PathVariable Long productId, @Valid @RequestBody AskRequest request) {
        service.validate(productId, request);
        String runId = service.newRunId();
        log.info("ask for product {} in environment {} as run {}", productId, request.environmentId(), runId);
        SseEmitter emitter = new SseEmitter(TIMEOUT_MS);
        executor.run(() -> {
            try {
                service.ask(productId, runId, request, (type, json) -> {
                    try {
                        emitter.send(SseEmitter.event().name(type).data(json, MediaType.APPLICATION_JSON));
                    } catch (IOException | IllegalStateException e) {
                        throw new ClientGone(e);
                    }
                });
                emitter.complete();
            } catch (ClientGone e) {
                log.info("run {} stopped: the client went away", runId);
                try {
                    service.cancel(runId);
                } catch (AgentUnavailableException ignored) {
                    log.debug("run {} could not be cancelled in the agent service", runId);
                }
            } catch (RuntimeException e) {
                log.error("run {} failed", runId, e);
                emitter.completeWithError(e);
            }
        });
        return ResponseEntity.ok().header("X-Flowark-Request", runId).header(HttpHeaders.CACHE_CONTROL, "no-cache")
                // a proxy in front (nginx) must pass each event on at once: a buffered stream shows nothing until it ends
                .header("X-Accel-Buffering", "no")
                .contentType(MediaType.TEXT_EVENT_STREAM).body(emitter);
    }

    @PostMapping("/{runId}/clarification")
    @Operation(operationId = "answerClarification", summary = "Answer a clarifying question",
            description = "Sends the id of the button the user chose, or typed text (up to 300 characters, HTML removed, "
                    + "never logged), to the run that asked, and the run continues on its open stream. A run may ask "
                    + "several questions (at most four): call this once per question. An answer with neither a "
                    + "button nor text is refused with 400.")
    @Errors({400, 404})
    public ResponseEntity<Void> answer(@PathVariable Long productId, @PathVariable String runId,
                                       @Valid @RequestBody ClarificationAnswer answer) throws AgentUnavailableException {
        log.info("clarification answered for run {} of product {}", runId, productId);
        service.answer(runId, answer);
        return ResponseEntity.accepted().build();
    }

    @DeleteMapping("/{runId}")
    @Operation(operationId = "cancelAsk", summary = "Cancel a run",
            description = "Stops the run: the agent service stops reading tools and the stream ends. The unchecked "
                    + "systems stay Unknown with their links.")
    @Errors({404})
    public ResponseEntity<Void> cancel(@PathVariable Long productId, @PathVariable String runId)
            throws AgentUnavailableException {
        log.info("cancel run {} of product {}", runId, productId);
        service.cancel(runId);
        return ResponseEntity.noContent().build();
    }

    /** The browser closed the stream. */
    private static final class ClientGone extends RuntimeException {
        private static final long serialVersionUID = 1L;

        ClientGone(Throwable cause) {
            super(cause);
        }
    }
}
