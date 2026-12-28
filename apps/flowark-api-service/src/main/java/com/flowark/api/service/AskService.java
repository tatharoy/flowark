package com.flowark.api.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowark.api.agent.AgentClient;
import com.flowark.api.agent.AgentUnavailableException;
import com.flowark.api.agent.EventValidator;
import com.flowark.api.catalog.EnvironmentCatalog;
import com.flowark.api.config.AgentProperties;
import com.flowark.api.domain.model.Environment;
import com.flowark.api.support.RunTokenService;
import com.flowark.api.support.TextSanitizer;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.model.agent.AgentCommon.Window;
import com.flowark.model.agent.AgentEnums;
import com.flowark.model.agent.AgentEnums.FallbackReason;
import com.flowark.model.agent.AgentMessages.ClarificationAnswer;
import com.flowark.model.agent.AgentMessages.Hints;
import com.flowark.model.agent.AgentMessages.RunRequest;
import com.flowark.model.agent.AskRequest;
import com.flowark.model.investigation.InvestigationRequest;
import com.flowark.model.investigation.InvestigationResult;
import com.flowark.model.settings.AiModelSettings.InvestigationLimits;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Natural-language Investigate. The API stays the front door: it checks the kill switch, the monthly cap and the
 * configuration, signs a short-lived run token, starts the run in the agent service and relays its events, each one
 * validated against the contract first. When the agent service fails or is not available it answers with the MVP links
 * and a fallback event. Nothing about the run is stored; only the month's running spend total grows.
 */
@Service
public class AskService {

    private static final Logger LOG = LoggerFactory.getLogger(AskService.class);

    static final String FAILED_MESSAGE = "AI query failed, check directly";

    /** Where the events go (the SSE response); {@code type} is the event name, {@code json} the whole event. */
    public interface EventSink {
        void send(String type, String json);
    }

    private final ProductService products;
    private final EnvironmentCatalog environments;
    private final AiModelSettingsService settings;
    private final InvestigationService investigations;
    private final RunTokenService tokens;
    private final AgentClient agent;
    private final EventValidator validator;
    private final AgentProperties properties;
    private final ConnectorResolver connectors;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final PromptService prompts;
    private final PromptRunService promptRuns;

    public AskService(ProductService products, EnvironmentCatalog environments, AiModelSettingsService settings,
                      InvestigationService investigations, RunTokenService tokens, AgentClient agent,
                      EventValidator validator, AgentProperties properties, ConnectorResolver connectors,
                      ObjectMapper mapper, Clock clock, PromptService prompts,
                      PromptRunService promptRuns) {
        this.products = products;
        this.environments = environments;
        this.settings = settings;
        this.investigations = investigations;
        this.tokens = tokens;
        this.agent = agent;
        this.validator = validator;
        this.properties = properties;
        this.connectors = connectors;
        this.mapper = mapper;
        this.clock = clock;
        this.prompts = prompts;
        this.promptRuns = promptRuns;
    }

    /** A run id for the caller to return in a header before the stream starts. */
    public String newRunId() {
        return "run-" + UUID.randomUUID();
    }

    /**
     * Checks the request (404 for an unknown product, environment or prompt, so the caller can answer before streaming).
     */
    public Environment validate(Long productId, AskRequest request) {
        products.require(productId);
        if (request.promptKey() != null) {
            prompts.get(productId, request.promptKey());
        }
        return environments.require(productId, request.environmentId());
    }

    /** Runs the question, sending events to the sink until the run ends. Never throws for agent failures. */
    public void ask(Long productId, String runId, AskRequest request, EventSink sink) {
        Environment env = validate(productId, request);
        Long organizationId = products.organizationOf(productId);
        long[] seq = {0};
        Instant started = clock.instant();
        FallbackReason gate = gate(productId, organizationId, env.getId());
        if (gate != null) {
            LOG.info("run {} for product {} answered with the links: {}", runId, productId, gate);
            fallback(productId, runId, request, gate, sink, seq);
            trail(sink, seq, runId, started, gate);
            return;
        }
        RunRequest run = runRequest(productId, organizationId, env, runId, request);
        boolean[] gotResult = {false};
        LOG.info("run {} for product {} starts in environment {}", runId, productId, env.getId());
        try {
            agent.run(run, json -> relay(organizationId, runId, json, sink, seq, gotResult));
            LOG.info("run {} for product {} finished after {} events", runId, productId, seq[0]);
        } catch (AgentUnavailableException e) {
            LOG.warn("run {} for product {} failed: {}", runId, productId, e.getMessage());
            if (gotResult[0]) {
                send(sink, seq, runId, "error", mapper.createObjectNode().put("code", "unavailable")
                        .put("message", "The agent service stopped; the rows above are what was checked"));
            } else {
                fallback(productId, runId, request, FallbackReason.AGENT_UNAVAILABLE, sink, seq);
                trail(sink, seq, runId, started, FallbackReason.AGENT_UNAVAILABLE);
            }
        }
    }

    public void answer(String runId, ClarificationAnswer answer) throws AgentUnavailableException {
        String text = TextSanitizer.clean(answer.text());
        String option = answer.optionId() == null || answer.optionId().isBlank() ? null : answer.optionId();
        if (option == null && text == null) {
            throw new BadRequestException("Answer with a button (optionId) or with typed text");
        }
        LOG.info("run {} got a clarification answer{}", runId,
                text == null ? "" : " of " + text.length() + " characters");
        agent.answer(runId, new ClarificationAnswer(AgentEnums.VERSION, runId, option == null ? "other" : option, text));
    }

    public void cancel(String runId) throws AgentUnavailableException {
        agent.cancel(runId);
    }

    private FallbackReason gate(Long productId, Long organizationId, Long environmentId) {
        if ("links_only".equals(products.require(productId).getInvestigationModeDefault())) {
            return FallbackReason.MODE_LINKS_ONLY;
        }
        if (!properties.configured()) {
            return FallbackReason.NOT_CONFIGURED;
        }
        if (!settings.isEnabled(organizationId, environmentId)) {
            return FallbackReason.AI_DISABLED;
        }
        return settings.capReached(organizationId) ? FallbackReason.SPEND_CAP_REACHED : null;
    }

    private RunRequest runRequest(Long productId, Long organizationId, Environment env, String runId,
                                  AskRequest request) {
        Instant to = request.timeTo() != null ? request.timeTo() : clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant from = request.timeFrom() != null ? request.timeFrom() : to.minus(Duration.ofHours(1));
        InvestigationLimits limits = settings.limits(organizationId);
        Hints hints = request.identifier() == null && request.workflowId() == null && request.systemId() == null ? null
                : new Hints(request.identifier(), request.workflowId(), request.systemId());
        return new RunRequest(AgentEnums.VERSION, runId, productId, env.getId(), env.getName(), request.question(),
                new Window(from, to), tokens.issue(runId, productId, env.getId()), properties.callbackBaseUrl(),
                new com.flowark.model.agent.AgentCommon.Limits(limits.timeSeconds(), limits.reads(), null, null, null,
                        null), connectors.forProduct(productId), null, hints,
                promptRuns.savedQuery(productId, env.getId(), request));
    }

    private void relay(Long organizationId, String runId, String json, EventSink sink, long[] seq, boolean[] got) {
        JsonNode event = validator.valid(json);
        if (event == null) {
            LOG.warn("run {} dropped an event that does not match the contract", runId);
            return;
        }
        String type = event.path("type").asText();
        if ("system_result".equals(type) || "answer".equals(type)) {
            got[0] = true;
        }
        if ("usage".equals(type)) {
            JsonNode cost = event.path("data").path("cost").path("amount");
            if (cost.isNumber()) {
                settings.addSpend(organizationId, BigDecimal.valueOf(cost.asDouble()));
            }
            LOG.info("run {} used {} tokens in, {} out", runId, event.path("data").path("total").path("input").asLong(),
                    event.path("data").path("total").path("output").asLong());
        }
        seq[0] = Math.max(seq[0], event.path("seq").asLong() + 1);
        sink.send(type, json);
    }

    private void fallback(Long productId, String runId, AskRequest request, FallbackReason reason, EventSink sink, long[] seq) {
        ObjectNode data = mapper.createObjectNode().put("reason", reason.value())
                .put("message", messageFor(reason));
        InvestigationResult links = links(productId, request);
        if (links != null) {
            data.set("result", mapper.valueToTree(links));
        }
        send(sink, seq, runId, "fallback", data);
    }

    /**
     * The agent trail of a run the API answered itself with the links (AI off, Links-Only, not set up, spend cap, agent
     * service down): the request and why no agent ran, so every run has a trail.
     */
    private void trail(EventSink sink, long[] seq, String runId, Instant started, FallbackReason reason) {
        long took = Math.max(0, Duration.between(started, clock.instant()).toMillis());
        ObjectNode data = mapper.createObjectNode().put("status", "fallback").put("reason", messageFor(reason))
                .put("startedAt", started.toString()).put("durationMs", took).put("reads", 0).put("level", "metadata");
        data.putObject("tokens").put("input", 0).put("output", 0);
        ArrayNode spans = data.putArray("spans");
        spans.addObject().put("id", "s1").put("kind", "request").put("name", "Request received").put("startMs", 0)
                .put("durationMs", 0).put("status", "ok");
        spans.addObject().put("id", "s2").put("kind", "attempt").put("name", "No agent ran: " + reason.value())
                .put("startMs", 0).put("durationMs", took).put("status", "skipped").put("error", messageFor(reason));
        send(sink, seq, runId, "trace", data);
    }

    private static String messageFor(FallbackReason reason) {
        return switch (reason) {
            case MODE_LINKS_ONLY -> "This product is in Links-Only mode. Switch it to AI Assisted in Setup to ask "
                    + "in plain words; here are the links.";
            case AI_DISABLED -> "AI is switched off for this environment; here are the links.";
            case NOT_CONFIGURED -> "AI is not set up for this installation; here are the links.";
            case SPEND_CAP_REACHED -> "The monthly AI spend cap is reached; here are the links.";
            default -> FAILED_MESSAGE;
        };
    }

    /** The MVP result for whatever the question already names; null when it names nothing to link. */
    private InvestigationResult links(Long productId, AskRequest request) {
        boolean named = request.identifier() != null && !request.identifier().isBlank()
                || request.workflowId() != null || request.systemId() != null;
        if (!named) {
            return null;
        }
        try {
            return investigations.investigate(productId, new InvestigationRequest(request.identifier(),
                    request.workflowId(), request.systemId(), request.environmentId(), null, null, request.timeFrom(),
                    request.timeTo(), null, null, null));
        } catch (RuntimeException e) {
            LOG.warn("the links fallback for product {} could not be built: {}", productId, e.getMessage());
            return null;
        }
    }

    private void send(EventSink sink, long[] seq, String runId, String type, ObjectNode data) {
        ObjectNode event = mapper.createObjectNode().put("version", AgentEnums.VERSION).put("runId", runId)
                .put("seq", seq[0]++).put("type", type);
        event.set("data", data);
        try {
            sink.send(type, mapper.writeValueAsString(event));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot write the event", e);
        }
    }
}
