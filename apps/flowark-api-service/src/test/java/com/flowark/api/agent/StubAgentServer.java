package com.flowark.api.agent;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A stand-in for the agent service on a real socket, for the tests of the real HTTP client: it serves the server-sent events of
 * {@code POST /v1/runs} (each event cut in two flushes), the clarification, the cancel and {@code POST /v1/connectors/test}, and
 * records what it was asked.
 */
public final class StubAgentServer implements AutoCloseable {

    private final HttpServer server;
    /** HTTP status of {@code POST /v1/runs}; anything but 2xx is a failure for the client. */
    private volatile int runStatus = 200;
    /** The events to stream, each the full StreamEvent JSON (or any text, to try a broken event). */
    public volatile List<String> runEvents = List.of();
    private volatile int testStatus = 200;
    public volatile String testBody = "";
    private volatile int otherStatus = 202;
    public final List<String> requests = Collections.synchronizedList(new ArrayList<>());
    public volatile String lastRunBody;
    public volatile String lastRunRequestId;
    public volatile String lastTestBody;
    public volatile String lastQueryBody;
    public volatile String lastClarificationBody;

    private StubAgentServer(HttpServer server) {
        this.server = server;
    }

    public static StubAgentServer start() {
        try {
            HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            StubAgentServer stub = new StubAgentServer(http);
            http.createContext("/v1/runs", stub::runs);
            http.createContext("/v1/connectors/test", stub::connectorTest);
            http.createContext("/v1/queries", stub::queries);
            http.start();
            return stub;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public void runStatus(int status) {
        runStatus = status;
    }

    public void testStatus(int status) {
        testStatus = status;
    }

    public void otherStatus(int status) {
        otherStatus = status;
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public void reset() {
        runStatus = 200;
        runEvents = List.of();
        testStatus = 200;
        testBody = "";
        otherStatus = 202;
        requests.clear();
        lastRunBody = null;
        lastRunRequestId = null;
        lastTestBody = null;
        lastQueryBody = null;
        lastClarificationBody = null;
    }

    private void runs(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        requests.add(exchange.getRequestMethod() + " " + path);
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        if ("/v1/runs".equals(path) && "POST".equals(exchange.getRequestMethod())) {
            lastRunBody = body;
            lastRunRequestId = exchange.getRequestHeaders().getFirst("X-Flowark-Request");
            if (runStatus / 100 != 2) {
                reply(exchange, runStatus, "failed");
                return;
            }
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                for (String event : runEvents) {
                    String frame = "event: x\ndata: " + event + "\n\n";
                    int cut = frame.length() / 2;
                    out.write(frame.substring(0, cut).getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    out.write(frame.substring(cut).getBytes(StandardCharsets.UTF_8));
                    out.flush();
                }
            }
            return;
        }
        if (path.endsWith("/clarification")) {
            lastClarificationBody = body;
        }
        reply(exchange, otherStatus, "{}");
    }

    private void queries(HttpExchange exchange) throws IOException {
        requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
        lastQueryBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        reply(exchange, testStatus, testBody);
    }

    private void connectorTest(HttpExchange exchange) throws IOException {
        requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
        lastTestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        reply(exchange, testStatus, testBody);
    }

    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }
        exchange.close();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
