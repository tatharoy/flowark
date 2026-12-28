package com.flowark.api.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowark.api.config.AgentProperties;
import com.flowark.model.agent.AgentMessages.ClarificationAnswer;
import com.flowark.model.agent.AgentMessages.ConnectorTestRequest;
import com.flowark.model.agent.AgentMessages.ConnectorTestResult;
import com.flowark.model.agent.AgentMessages.RunRequest;
import com.flowark.model.agent.AttributesAssistMessages.AttributesAssistRequest;
import com.flowark.model.agent.AttributesAssistMessages.AttributesAssistTurn;
import com.flowark.model.agent.QueryMessages.QueryConvertRequest;
import com.flowark.model.agent.QueryMessages.QueryError;
import com.flowark.model.agent.QueryMessages.QueryTestRequest;
import com.flowark.model.prompt.PromptConversion;
import com.flowark.model.prompt.PromptTestResult;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Iterator;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/** Talks to the agent service over HTTP: POST /v1/runs streams server-sent events (event name = type, data = JSON). */
@Component
public class HttpAgentClient implements AgentClient {

    private static final String JSON = "application/json";
    private static final Duration TEST_TIMEOUT = Duration.ofSeconds(45);
    private static final Duration QUERY_TEST_TIMEOUT = Duration.ofSeconds(45);
    /** One model call, retried once by the agent service when its answer is not valid JSON. */
    private static final Duration ASSIST_TIMEOUT = Duration.ofSeconds(90);

    private final AgentProperties properties;
    private final ObjectMapper mapper;
    private final HttpClient http;

    public HttpAgentClient(AgentProperties properties, ObjectMapper mapper) {
        this.properties = properties;
        this.mapper = mapper;
        this.http = HttpClient.newBuilder().connectTimeout(properties.connectTimeout()).build();
    }

    @Override
    public void run(RunRequest request, Consumer<String> events) throws AgentUnavailableException {
        HttpRequest call = HttpRequest.newBuilder(uri("/v1/runs")).header("Content-Type", JSON)
                .header("Accept", "text/event-stream").header("X-Flowark-Request", request.runId())
                .POST(HttpRequest.BodyPublishers.ofString(write(request))).build();
        try {
            HttpResponse<Stream<String>> response = http.send(call, HttpResponse.BodyHandlers.ofLines());
            if (response.statusCode() / 100 != 2) {
                response.body().close();
                throw new AgentUnavailableException("The agent service answered " + response.statusCode());
            }
            try (Stream<String> lines = response.body()) {
                readEvents(lines.iterator(), events);
            }
        } catch (IOException e) {
            throw new AgentUnavailableException("The agent service could not be reached", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AgentUnavailableException("The run was interrupted", e);
        }
    }

    /** Collects {@code data:} lines until a blank line, then hands over the event's JSON. */
    static void readEvents(Iterator<String> lines, Consumer<String> events) {
        StringBuilder data = new StringBuilder();
        while (lines.hasNext()) {
            String line = lines.next();
            if (line.isEmpty()) {
                if (data.length() > 0) {
                    events.accept(data.toString());
                    data.setLength(0);
                }
            } else if (line.startsWith("data:")) {
                data.append(line.substring(5).stripLeading());
            }
        }
        if (data.length() > 0) {
            events.accept(data.toString());
        }
    }

    @Override
    public void answer(String runId, ClarificationAnswer answer) throws AgentUnavailableException {
        send(HttpRequest.newBuilder(uri("/v1/runs/" + enc(runId) + "/clarification")).header("Content-Type", JSON)
                .POST(HttpRequest.BodyPublishers.ofString(write(answer))).build());
    }

    @Override
    public void cancel(String runId) throws AgentUnavailableException {
        send(HttpRequest.newBuilder(uri("/v1/runs/" + enc(runId))).DELETE().build());
    }

    @Override
    public ConnectorTestResult testConnector(ConnectorTestRequest request) throws AgentUnavailableException {
        HttpRequest call = HttpRequest.newBuilder(uri("/v1/connectors/test")).header("Content-Type", JSON)
                .header("Accept", JSON).timeout(TEST_TIMEOUT).POST(HttpRequest.BodyPublishers.ofString(write(request))).build();
        try {
            HttpResponse<String> response = http.send(call, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new AgentUnavailableException("The agent service answered " + response.statusCode());
            }
            return mapper.readValue(response.body(), ConnectorTestResult.class);
        } catch (JsonProcessingException e) {
            throw new AgentUnavailableException("The agent service sent an answer that is not valid", e);
        } catch (IOException e) {
            throw new AgentUnavailableException("The agent service could not be reached", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AgentUnavailableException("The test was interrupted", e);
        }
    }

    @Override
    public AttributesAssistTurn assistAttributes(AttributesAssistRequest request) throws AgentUnavailableException {
        HttpRequest call = HttpRequest.newBuilder(uri("/v1/attributes/assist")).header("Content-Type", JSON)
                .header("Accept", JSON).timeout(ASSIST_TIMEOUT).POST(HttpRequest.BodyPublishers.ofString(write(request)))
                .build();
        try {
            HttpResponse<String> response = http.send(call, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new AgentUnavailableException("The agent service answered " + response.statusCode());
            }
            return mapper.readValue(response.body(), AttributesAssistTurn.class);
        } catch (JsonProcessingException e) {
            throw new AgentUnavailableException("The agent service sent an answer that is not valid", e);
        } catch (IOException e) {
            throw new AgentUnavailableException("The agent service could not be reached", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AgentUnavailableException("The assistant was interrupted", e);
        }
    }

    @Override
    public PromptConversion convertQuery(QueryConvertRequest request)
            throws AgentUnavailableException, QueryRefusedException {
        // a read of the tool and a model call
        return query("/v1/queries/convert", request, ASSIST_TIMEOUT, PromptConversion.class);
    }

    @Override
    public PromptTestResult testQuery(QueryTestRequest request) throws AgentUnavailableException, QueryRefusedException {
        return query("/v1/queries/test", request, QUERY_TEST_TIMEOUT, PromptTestResult.class);
    }

    /** A 200 answer is either the result or {@code {"error": "<sentence>"}}. */
    private <T> T query(String path, Object request, Duration timeout, Class<T> type)
            throws AgentUnavailableException, QueryRefusedException {
        HttpRequest call = HttpRequest.newBuilder(uri(path)).header("Content-Type", JSON).header("Accept", JSON)
                .timeout(timeout).POST(HttpRequest.BodyPublishers.ofString(write(request))).build();
        try {
            HttpResponse<String> response = http.send(call, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new AgentUnavailableException("The agent service answered " + response.statusCode());
            }
            JsonNode body = mapper.readTree(response.body());
            if (body.hasNonNull("error")) {
                throw new QueryRefusedException(mapper.treeToValue(body, QueryError.class).error());
            }
            return mapper.treeToValue(body, type);
        } catch (JsonProcessingException e) {
            throw new AgentUnavailableException("The agent service sent an answer that is not valid", e);
        } catch (IOException e) {
            throw new AgentUnavailableException("The agent service could not be reached", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AgentUnavailableException("The query was interrupted", e);
        }
    }

    private void send(HttpRequest request) throws AgentUnavailableException {
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new AgentUnavailableException("The agent service answered " + response.statusCode());
            }
        } catch (IOException e) {
            throw new AgentUnavailableException("The agent service could not be reached", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AgentUnavailableException("The call was interrupted", e);
        }
    }

    private URI uri(String path) {
        return URI.create(properties.url().replaceAll("/+$", "") + path);
    }

    private static String enc(String runId) {
        return URLEncoder.encode(runId, StandardCharsets.UTF_8);
    }

    private String write(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot write the agent request", e);
        }
    }
}
