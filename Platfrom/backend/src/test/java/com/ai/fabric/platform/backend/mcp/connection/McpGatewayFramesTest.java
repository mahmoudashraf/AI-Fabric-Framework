package com.ai.fabric.platform.backend.mcp.connection;

import com.ai.fabric.platform.backend.mcp.runtime.McpRuntimeConnectionResolver.Progress;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class McpGatewayFramesTest {
    private static final String RESULT = "{\"type\":\"result\",\"result\":{\"success\":false,\"errorCode\":\"MCP_TOOL_ERROR\"}}\n";
    private final ObjectMapper mapper = new ObjectMapper();
    private final List<Progress> ticks = new ArrayList<>();

    @Test void reprojectsOnlyIncreasingNumericProgressAndReturnsOriginalToolFailure() throws Exception {
        String stream = """
            {"type":"progress","progress":"7"}
            {"type":"progress","progress":-1}
            {"type":"progress","progress":0.5,"total":"100","message":"not display safe"}
            {"type":"progress","progress":0.5,"total":1}
            {"type":"progress","progress":0.25}
            {"type":"unknown","progress":88}
            {"type":"progress","progress":1.25,"total":1.75}
            """ + RESULT + "{\"type\":\"progress\",\"progress\":99}\n";
        byte[] bytes = stream.getBytes(StandardCharsets.UTF_8);
        var input = new ByteArrayInputStream(bytes) {
            @Override public synchronized int read(byte[] buffer, int start, int length) {
                return super.read(buffer, start, Math.min(3, length));
            }
        };
        var result = new McpGatewayFrames(mapper, ticks::add).read(input, bytes.length, deadline());
        assertThat(result).isEqualTo(mapper.readTree(RESULT).get("result"));
        assertThat(ticks).containsExactly(new Progress(0.5, null), new Progress(1.25, 1.75));
    }

    @Test void onlyOneCompleteUnambiguousTerminalResultConfirmsAnExecution() {
        for (String bad : List.of("", RESULT.strip(), RESULT + RESULT, RESULT + "partial",
            "{\"type\":\"progress\",\"progress\":1}\n", "{\"type\":\"error\",\"errorCode\":\"private\"}\n",
            "{\"type\":\"result\",\"result\":{}}\n", "{\"type\":\"result\",\"result\":{\"success\":false,\"success\":true}}\n",
            RESULT.strip() + " {}\n", "{\"success\":true}\n")) {
            assertThatThrownBy(() -> read(bad, 1024, deadline())).isInstanceOf(IOException.class);
        }
    }

    @Test void limitAndAbsoluteDeadlineApplyAcrossAllFrames() {
        String stream = "{\"type\":\"progress\",\"progress\":1}\n" + RESULT;
        assertThatThrownBy(() -> read(stream, RESULT.length(), deadline())).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> read(stream, 1024, System.nanoTime() - 1)).isInstanceOf(IOException.class);
        assertThat(ticks).isEmpty();
    }

    private void read(String body, int maxBytes, long deadline) throws IOException {
        new McpGatewayFrames(mapper, ticks::add).read(
            new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)), maxBytes, deadline);
    }

    private long deadline() {
        return System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    }
}
