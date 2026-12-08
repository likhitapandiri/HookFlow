package com.hookflow.support;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Lightweight local HTTP webhook receiver for tests and failure simulation.
 * Supports scripted HTTP status codes (200, 429, 500, 503, etc.), slow responses,
 * and abrupt connection failures.
 */
public class MockWebhookReceiver implements AutoCloseable {

    private final HttpServer server;
    private final Queue<ResponseScript> scriptedResponses = new ConcurrentLinkedQueue<>();
    private final List<RecordedRequest> recordedRequests = new CopyOnWriteArrayList<>();
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition requestArrived = lock.newCondition();

    private volatile ResponseScript defaultResponse = new ResponseScript(
            200,
            "{\"status\":\"ok\"}",
            Map.of("Content-Type", "application/json"),
            Duration.ZERO,
            false
    );

    public MockWebhookReceiver() throws IOException {
        this(0);
    }

    public MockWebhookReceiver(int port) throws IOException {
        this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        this.server.setExecutor(Executors.newCachedThreadPool());
        this.server.createContext("/", this::handleRequest);
        this.server.start();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public String webhookUrl() {
        return baseUrl() + "/webhook";
    }

    public String webhookUrl(String path) {
        String normalized = path.startsWith("/") ? path : "/" + path;
        return baseUrl() + normalized;
    }

    public void setDefaultStatus(int statusCode, String body) {
        this.defaultResponse = new ResponseScript(
                statusCode,
                body,
                Map.of("Content-Type", "application/json"),
                Duration.ZERO,
                false
        );
    }

    public void enqueueStatus(int statusCode, String body) {
        enqueueResponse(statusCode, body, Map.of("Content-Type", "application/json"), Duration.ZERO);
    }

    public void enqueueResponse(
            int statusCode,
            String body,
            Map<String, String> headers,
            Duration delay
    ) {
        scriptedResponses.add(new ResponseScript(
                statusCode,
                body,
                headers == null ? Map.of() : Map.copyOf(headers),
                delay == null ? Duration.ZERO : delay,
                false
        ));
    }

    public void enqueueSlowResponse(int statusCode, Duration delay, String body) {
        enqueueResponse(statusCode, body, Map.of("Content-Type", "application/json"), delay);
    }

    public void enqueueConnectionFailure() {
        scriptedResponses.add(new ResponseScript(
                0,
                null,
                Map.of(),
                Duration.ZERO,
                true
        ));
    }

    public List<RecordedRequest> recordedRequests() {
        return List.copyOf(recordedRequests);
    }

    public void clearRecordedRequests() {
        recordedRequests.clear();
    }

    public boolean awaitRequests(int expectedCount, Duration timeout) throws InterruptedException {
        long deadlineNanos = System.nanoTime() + timeout.toNanos();
        lock.lock();
        try {
            while (recordedRequests.size() < expectedCount) {
                long remainingNanos = deadlineNanos - System.nanoTime();
                if (remainingNanos <= 0) {
                    return false;
                }
                requestArrived.await(remainingNanos, TimeUnit.NANOSECONDS);
            }
            return true;
        } finally {
            lock.unlock();
        }
    }

    private void handleRequest(HttpExchange exchange) throws IOException {
        byte[] requestBytes = exchange.getRequestBody().readAllBytes();
        String body = new String(requestBytes, StandardCharsets.UTF_8);

        Headers requestHeaders = exchange.getRequestHeaders();
        RecordedRequest recorded = new RecordedRequest(
                exchange.getRequestMethod(),
                exchange.getRequestURI().getPath(),
                Map.copyOf(requestHeaders),
                body,
                Instant.now()
        );

        recordedRequests.add(recorded);
        lock.lock();
        try {
            requestArrived.signalAll();
        } finally {
            lock.unlock();
        }

        ResponseScript script = scriptedResponses.poll();
        if (script == null) {
            script = defaultResponse;
        }

        if (!script.delay().isZero() && !script.delay().isNegative()) {
            try {
                Thread.sleep(script.delay().toMillis());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                exchange.close();
                return;
            }
        }

        if (script.dropConnection()) {
            exchange.close();
            return;
        }

        script.headers().forEach((name, value) -> exchange.getResponseHeaders().set(name, value));

        byte[] responseBytes = script.body() == null
                ? new byte[0]
                : script.body().getBytes(StandardCharsets.UTF_8);

        if (responseBytes.length == 0) {
            exchange.sendResponseHeaders(script.statusCode(), -1);
            exchange.close();
            return;
        }

        exchange.sendResponseHeaders(script.statusCode(), responseBytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(responseBytes);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }

    public record RecordedRequest(
            String method,
            String path,
            Map<String, List<String>> headers,
            String body,
            Instant receivedAt
    ) {
        public String firstHeader(String name) {
            for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
                if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name)) {
                    List<String> values = entry.getValue();
                    return (values == null || values.isEmpty()) ? null : values.get(0);
                }
            }
            return null;
        }
    }

    private record ResponseScript(
            int statusCode,
            String body,
            Map<String, String> headers,
            Duration delay,
            boolean dropConnection
    ) {}
}
