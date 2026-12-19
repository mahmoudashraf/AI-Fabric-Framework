package com.ai.fabric.runtime.mcp;

import ai.fabric.http.OutboundHttpExecutionRequest;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** The ordinary framework executor buffers the entire body. Only the negotiated POST uses this reader. */
final class RuntimeMcpStreamClient {
    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    static final int MAX_RESPONSE_BYTES = 8 * 1024 * 1024;
    private static final int MAX_REQUEST_BYTES = 262_144;
    private static final long UPDATE_INTERVAL = Duration.ofMillis(100).toNanos();
    private static final Logger log = LoggerFactory.getLogger(RuntimeMcpStreamClient.class);

    private static class Transport {
        private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT).followRedirects(HttpClient.Redirect.NEVER)
            .version(HttpClient.Version.HTTP_1_1).build();
    }

    private final ObjectMapper mapper;

    RuntimeMcpStreamClient(ObjectMapper mapper) {
        this.mapper = mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .disable(JsonParser.Feature.INCLUDE_SOURCE_IN_LOCATION);
    }

    record Response(int status, JsonNode body) { }

    Response execute(OutboundHttpExecutionRequest request, Consumer<JsonNode> sink)
        throws IOException, InterruptedException {
        byte[] payload = request.body().getBytes(StandardCharsets.UTF_8);
        if (payload.length > MAX_REQUEST_BYTES) throw new IOException("Managed MCP request exceeds the Platform limit.");
        // Even a JVM configured to retry POSTs must never publish a second copy of this command.
        var sent = new AtomicBoolean();
        var body = HttpRequest.BodyPublishers.ofInputStream(() ->
            sent.compareAndSet(false, true) ? new ByteArrayInputStream(payload) : null);
        var builder = HttpRequest.newBuilder(URI.create(request.url())).timeout(request.readTimeout())
            .header("Accept", MediaType.APPLICATION_NDJSON_VALUE)
            .POST(HttpRequest.BodyPublishers.fromPublisher(body, payload.length));
        request.headers().forEach(builder::header);
        long deadline = System.nanoTime() + request.readTimeout().toNanos();
        var response = Transport.CLIENT.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
        try (var input = response.body()) {
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                // Pre-stream rejections are not action evidence. Never reflect error bodies or follow redirects.
                if (status != 400 && status != 401 && status != 403 && status != 409 && status != 413) {
                    throw new IOException("Managed MCP transport failed.");
                }
                String code = status == 401 || status == 403 ? "MCP_ACCESS_DENIED" : "MCP_EXECUTION_FAILED";
                return new Response(status, mapper.createObjectNode().put("errorCode", code));
            }
            var type = MediaType.parseMediaType(response.headers().firstValue("Content-Type").orElse(""));
            if (!type.equalsTypeAndSubtype(MediaType.APPLICATION_NDJSON)
                || response.headers().firstValueAsLong("Content-Length").orElse(0) > MAX_RESPONSE_BYTES) {
                throw new IOException("Expected a bounded MCP stream.");
            }
            // JDK 21's request timeout ends at headers with ofInputStream. Also bound a stalled body.
            Thread watchdog = Thread.ofVirtual().inheritInheritableThreadLocals(false).start(() -> {
                try {
                    Thread.sleep(Duration.ofNanos(deadline - System.nanoTime()));
                    input.close();
                } catch (InterruptedException finished) {
                    Thread.currentThread().interrupt();
                } catch (IOException closed) {
                    log.debug("Managed MCP stream closed at its deadline.");
                }
            });
            try {
                return new Response(status, new Frames(sink).read(input, deadline));
            } finally {
                watchdog.interrupt();
            }
        }
    }

    private static void checkDeadline(long deadline) throws IOException, InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        if (deadline - System.nanoTime() <= 0) throw new HttpTimeoutException("Managed MCP deadline exceeded.");
    }

    private final class Frames {
        private final Consumer<JsonNode> sink;
        private JsonNode result;
        private JsonNode pending;
        private double last = Double.NEGATIVE_INFINITY;
        private long nextUpdate;
        private int ignored;

        private Frames(Consumer<JsonNode> sink) { this.sink = sink; }

        JsonNode read(InputStream input, long deadline) throws IOException, InterruptedException {
            byte[] buffer = new byte[8192];
            var line = new ByteArrayOutputStream();
            int remaining = MAX_RESPONSE_BYTES;
            for (int n; (n = input.read(buffer)) != -1;) {
                checkDeadline(deadline);
                remaining -= n;
                if (remaining < 0) throw new IOException("Managed MCP response exceeds its limit.");
                int start = 0;
                for (int i = 0; i < n; i++) {
                    if (buffer[i] != '\n') continue;
                    line.write(buffer, start, i - start);
                    if (line.size() > 0) {
                        checkDeadline(deadline);
                        accept(mapper.readTree(line.toByteArray()));
                        line.reset();
                    }
                    start = i + 1;
                }
                line.write(buffer, start, n - start);
            }
            checkDeadline(deadline);
            if (line.size() != 0 || result == null) throw new IOException("Incomplete managed MCP stream.");
            if (ignored > 0) log.debug("Ignored {} invalid or late MCP updates.", ignored);
            return result;
        }

        private void accept(JsonNode frame) throws IOException {
            String type = frame.path("type").asText("");
            if ("error".equals(type)) throw new IOException("Managed MCP execution failed.");
            if ("result".equals(type)) {
                if (result != null || !frame.path("result").isObject()) throw new IOException("Invalid MCP terminal frame.");
                flush();
                result = frame.get("result");
                return;
            }
            var value = frame.path("progress");
            double number = value.doubleValue();
            if (result != null || !"progress".equals(type) || !value.isNumber()
                || !Double.isFinite(number) || number < 0 || number <= last) {
                ignored++;
                return;
            }
            // Numeric projection only. Free-form MCP text can itself contain credentials or tool arguments.
            var update = mapper.createObjectNode().put("type", "progress").put("progress", number);
            var total = frame.path("total");
            if (total.isNumber() && Double.isFinite(total.doubleValue()) && total.doubleValue() > 0
                && total.doubleValue() >= number) update.put("total", total.doubleValue());
            boolean first = last == Double.NEGATIVE_INFINITY;
            last = number;
            pending = update;
            if (first || System.nanoTime() - nextUpdate >= 0) flush();
        }

        private void flush() {
            if (pending == null) return;
            sink.accept(pending);
            pending = null;
            nextUpdate = System.nanoTime() + UPDATE_INTERVAL;
        }
    }
}
