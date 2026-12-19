package com.ai.fabric.product.mcp.gateway.web;

import com.ai.fabric.product.mcp.gateway.model.McpGatewayContracts.ActionExecuteResponse;
import com.ai.fabric.product.mcp.gateway.model.McpGatewayContracts.Progress;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class McpProgressStreamTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test void blockedFirstFlushCannotBackUpTheSdkOrQueueABurstAheadOfTheResult() throws Exception {
        var offered = new CountDownLatch(1);
        var response = spy(new MockHttpServletResponse());
        var output = spy(response.getOutputStream());
        doReturn(output).when(response).getOutputStream();
        doAnswer(call -> {
            assertThat(offered.await(3, TimeUnit.SECONDS)).isTrue();
            return call.callRealMethod();
        }).when(output).flush();
        new McpProgressStream(mapper).write(response, listener -> {
            for (int i = 0; i <= 10000; i++) listener.accept(new Progress(i, null));
            offered.countDown();
            return new ActionExecuteResponse(true, "done", Map.of(), null, List.of());
        });
        var lines = response.getContentAsString().lines().toList();
        assertThat(lines).hasSize(3);
        assertThat(mapper.readTree(lines.get(0)).get("progress").doubleValue()).isZero();
        assertThat(mapper.readTree(lines.get(1)).get("progress").doubleValue()).isEqualTo(10000);
        assertThat(mapper.readTree(lines.get(2)).path("type").asText()).isEqualTo("result");
    }

    @Test void brokenDownstreamFlushInterruptsTheWorker() throws Exception {
        var response = mock(HttpServletResponse.class);
        var output = mock(ServletOutputStream.class);
        when(response.getOutputStream()).thenReturn(output);
        doThrow(new IOException("client closed")).when(output).flush();
        var interrupted = new CountDownLatch(1);
        assertThatThrownBy(() -> new McpProgressStream(mapper).write(response, listener -> {
            listener.accept(new Progress(0.5, null));
            try {
                Thread.sleep(5000);
            } catch (InterruptedException cancelled) {
                interrupted.countDown();
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("no result");
        })).isInstanceOf(IOException.class);
        assertThat(interrupted.await(2, TimeUnit.SECONDS)).isTrue();
        verify(output, times(1)).flush();
    }
}
