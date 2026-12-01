import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Timer;
import java.util.TimerTask;

/** Temporary loopback-only failure injection: always denies, never authorizes or calls a model. */
public final class AuthorizationDelayProbe {
    public static void main(String[] args) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 18099), 0);
        server.createContext("/api/authz/check", exchange -> {
            exchange.getRequestBody().readNBytes(32768);
            try { Thread.sleep(1500); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            byte[] body = "{\"granted\":false}".getBytes(StandardCharsets.UTF_8);
            try {
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            } catch (java.io.IOException closedRequest) {
                // The expected client timeout may close the socket before the denial is written.
            } finally { exchange.close(); }
        });
        server.start();
        new Timer(true).schedule(new TimerTask() {
            @Override public void run() { server.stop(0); }
        }, 120000);
    }
}
