package com.ai.fabric.platform.backend.mcp.connection;

import com.ai.fabric.platform.backend.mcp.runtime.McpRuntimeConnectionResolver.Progress;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Decode one bounded gateway response, not raw MCP or an open-ended subscription. */
final class McpGatewayFrames {
    private static final Logger log = LoggerFactory.getLogger(McpGatewayFrames.class);
    private final ObjectReader reader;
    private final Consumer<Progress> listener;
    private double last = -1;
    private int ignored;
    private JsonNode result;

    McpGatewayFrames(ObjectMapper mapper, Consumer<Progress> listener) {
        this.reader = mapper.reader().with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.listener = listener;
    }

    JsonNode read(InputStream input, int remaining, long deadline) throws IOException {
        var line = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int count; (count = input.read(buffer, 0, Math.min(buffer.length, remaining + 1))) != -1;) {
            remaining -= count;
            if (remaining < 0 || System.nanoTime() > deadline) throw invalid();
            int start = 0;
            for (int i = 0; i < count; i++) {
                if (buffer[i] != '\n') continue;
                line.write(buffer, start, i - start);
                if (line.size() == 0 || System.nanoTime() > deadline) throw invalid();
                accept(reader.readTree(line.toByteArray()));
                line.reset();
                start = i + 1;
            }
            line.write(buffer, start, count - start);
        }
        // Only a unique, complete terminal record at EOF can confirm an execution outcome.
        if (line.size() != 0 || result == null || System.nanoTime() > deadline) throw invalid();
        if (ignored > 0) log.debug("Ignored {} invalid or late gateway updates.", ignored);
        return result;
    }

    private void accept(JsonNode frame) throws IOException {
        String type = frame.path("type").textValue();
        if ("result".equals(type)) {
            if (result != null) throw invalid();
            result = frame.path("result");
            if (!result.isObject() || !result.path("success").isBoolean()) throw invalid();
        } else if ("error".equals(type)) {
            throw invalid();
        } else {
            double value = frame.path("progress").isNumber() ? frame.get("progress").doubleValue() : Double.NaN;
            if (result != null || !"progress".equals(type) || !Double.isFinite(value) || value < 0 || value <= last) {
                ignored++;
                return;
            }
            last = value;
            double total = frame.path("total").isNumber() ? frame.get("total").doubleValue() : Double.NaN;
            listener.accept(new Progress(value, Double.isFinite(total) && total > 0 && total >= value ? total : null));
        }
    }

    private static IOException invalid() {
        return new IOException("Invalid or incomplete managed MCP execution stream.");
    }
}
