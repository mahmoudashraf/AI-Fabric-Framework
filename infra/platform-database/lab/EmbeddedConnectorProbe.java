import ai.fabric.intent.action.ActionAccessMode;
import ai.fabric.intent.action.connector.ActionConnectorExecutor;
import com.ai.fabric.embedded.EmbeddedConnectorHost;
import com.ai.fabric.runtime.AIFabricRuntimeApplication;
import com.ai.fabric.runtime.admin.RuntimeConnectorAdminProxyService;
import com.sun.net.httpserver.HttpServer;
import com.ai.infrastructure.connector.rest.service.ConversationChannelConnectorSecurity;
import java.time.Instant;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.SpringApplication;

/** Test-only launcher, injected on the offline lab classpath; never shipped in runtime images. */
public final class EmbeddedConnectorProbe {
    static final AtomicInteger effects = new AtomicInteger();

    static final String CHANNEL_SECRET = "synthetic-provider-channel-secret-not-real";
    static final String CALLBACK_SECRET = "synthetic-runtime-channel-secret-not-real";
    static final AtomicInteger callbacks = new AtomicInteger();

    static void checkChannel(HttpClient client, boolean embedded) throws Exception {
        var url = URI.create("http://127.0.0.1:" + (embedded ? 8097 : 8082) + "/integrations/conversation-channel/events");
        var body = """
            {"eventId":"test","channelBindingId":"check","type":"HANDOVER_CLAIMED","handoverId":"lab",
             "externalConversationRef":"synthetic","expectedControlVersion":1,"occurredAt":"%s"}
            """.formatted(Instant.now());
        var timestamp = String.valueOf(Instant.now().getEpochSecond());
        var signature = ConversationChannelConnectorSecurity.sign(CHANNEL_SECRET, timestamp, "once", body);
        for (int status : new int[]{401, 202, 409}) {
            var post = HttpRequest.newBuilder(url).header("Content-Type", "application/json")
                .header("X-LoomAI-Provider-Timestamp", timestamp).header("X-LoomAI-Provider-Nonce", "once")
                .header("X-LoomAI-Provider-Signature", status == 401 ? "invalid" : signature)
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            var received = client.send(post, HttpResponse.BodyHandlers.ofString());
            require(received.statusCode() == status, "channel expected " + status + ", received " + received.statusCode());
        }
        require(callbacks.get() == 1, "exactly one signed callback");
    }

    public static void main(String[] args) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 17991), 32);
        server.createContext("/api/private/conversation-channel-dispatches/claim", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.createContext("/api/private/conversation-channel-bindings/check/events", exchange -> {
            var headers = exchange.getRequestHeaders();
            var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            boolean signed = "synthetic-runtime".equals(headers.getFirst("X-AIFABRIC-INTEGRATION-KEY"))
                && ConversationChannelConnectorSecurity.verify(CALLBACK_SECRET, headers.getFirst("X-LoomAI-Channel-Timestamp"),
                    headers.getFirst("X-LoomAI-Channel-Nonce"), body, headers.getFirst("X-LoomAI-Channel-Signature"));
            if (signed) callbacks.incrementAndGet();
            exchange.sendResponseHeaders(signed ? 200 : 401, 2);
            try (var stream = exchange.getResponseBody()) { stream.write("{}".getBytes(StandardCharsets.UTF_8)); }
        });
        server.createContext("/catalogue", exchange -> {
            effects.incrementAndGet();
            byte[] body = "{\"price\":119,\"stock\":23}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var stream = exchange.getResponseBody()) { stream.write(body); }
        });
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            server.setExecutor(executor);
            server.start();
            try (var context = SpringApplication.run(AIFabricRuntimeApplication.class)) {
                boolean embedded = "EMBEDDED".equals(System.getenv("LOOMAI_CONNECTOR_PLACEMENT"));
                require(context.getBeansOfType(EmbeddedConnectorHost.class).size() == (embedded ? 1 : 0), "placement");
                var actions = context.getBean(ActionConnectorExecutor.class);
                var proxy = context.getBean(RuntimeConnectorAdminProxyService.class);
                for (int i = 0; i < 60 && proxy.forwardGet("/actuator/health").status() != 200; i++) Thread.sleep(1000);
                require(proxy.forwardGet("/api/admin/overview").body().contains("read_catalogue"), "admin proxy");
                require(proxy.forwardGet("/actuator/health").body().contains("UP"), "private health");
                try (var client = HttpClient.newHttpClient()) {
                    if (System.getenv("LAB_DURABLE") != null) checkChannel(client, embedded);
                    var ready = HttpRequest.newBuilder(URI.create("http://127.0.0.1:8097/actuator/health/readiness")).GET().build();
                    require(client.send(ready, HttpResponse.BodyHandlers.discarding()).statusCode() == 200, "runtime readiness");
                    var policy = HttpRequest.newBuilder(URI.create("http://127.0.0.1:8082/api/authz/check"))
                        .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString("{}")).build();
                    require(client.send(policy, HttpResponse.BodyHandlers.discarding()).statusCode() == 401, "policy denial");
                    var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:8082/api/admin/overview")).GET().build();
                    require(client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() == 401, "admin denial");
                    var post = HttpRequest.newBuilder(URI.create("http://127.0.0.1:8097/actions/execute"))
                        .POST(HttpRequest.BodyPublishers.ofString("{}")).build();
                    require(client.send(post, HttpResponse.BodyHandlers.discarding()).statusCode() != 200, "public action route");
                }
                read(actions);
                System.out.println("LAB_READY " + embedded);
                Thread.sleep(2000);
                for (int i = 0; i < 16; i++) read(actions);
                for (int width : new int[]{1,4,8,4,8,1,8,1,4}) {
                    long[] ms = pulse(actions, width);
                    System.out.println("LAB_TIMES " + width + " " + Arrays.toString(ms));
                }
                require(effects.get() == 1457, "exactly one upstream call per read");
                System.out.println("LAB_DONE " + effects.get());
                int minutes = Integer.parseInt(System.getenv().getOrDefault("LAB_MINUTES", "0"));
                long start = System.nanoTime();
                for (int i = 1; i <= minutes * 4; i++) {
                    TimeUnit.NANOSECONDS.sleep(start + TimeUnit.SECONDS.toNanos(15L * i) - System.nanoTime());
                    pulse(actions, new int[]{1, 4, 8}[(i - 1) % 3]);
                    require(effects.get() == 1457 + i * 160, "unexpected upstream count");
                    if (i % 4 == 0) System.out.println("LAB_PULSE " + i / 4 + " " + effects.get());
                }
                Thread.sleep(Duration.ofSeconds(Long.parseLong(System.getenv().getOrDefault("LAB_IDLE", "40"))));
            } finally {
                server.stop(0);
            }
        } catch (Throwable failed) {
            failed.printStackTrace();
            System.exit(1);
        }
    }

    private static long[] pulse(ActionConnectorExecutor actions, int width) throws Exception {
        long[] ms = new long[160];
        var barrier = new CyclicBarrier(width);
        try (var pool = Executors.newFixedThreadPool(width)) {
            var futures = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for (int j = 0; j < width; j++) {
                int lane = j;
                futures.add(pool.submit(() -> {
                    barrier.await(15, TimeUnit.SECONDS);
                    for (int i = lane; i < ms.length; i += width) {
                        long start = System.nanoTime();
                        read(actions);
                        ms[i] = (System.nanoTime() - start) / 1000;
                    }
                    return null;
                }));
            }
            for (var f : futures) f.get(90, TimeUnit.SECONDS);
        }
        return ms;
    }

    private static void read(ActionConnectorExecutor executor) {
        var result = executor.execute("read_catalogue", ActionAccessMode.READ, Map.of(), null);
        require(result.isSuccess() && result.getData() != null
            && Integer.valueOf(119).equals(result.getData().toMap().get("price")), "action contract " + result.getErrorCode());
    }

    private static void require(boolean condition, String label) {
        if (!condition) throw new IllegalStateException(label);
    }
}
