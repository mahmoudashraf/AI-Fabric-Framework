import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

/** Operator-only probe. Credentials arrive on stdin and never appear in output. No model or action endpoint is called. */
public final class AuthorizationProbe {
    public static void main(String[] args) throws Exception {
        var input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        var uri = URI.create(input.readLine());
        if (!uri.getScheme().equals("https") || uri.getQuery() != null
            || !uri.getPath().endsWith("/authz/check")) throw new IllegalArgumentException("HTTPS authorization endpoint required");
        String header = input.readLine();
        String credential = decode(input.readLine());
        String body = decode(input.readLine());
        int connect = Integer.parseInt(input.readLine());
        int total = Integer.parseInt(input.readLine());
        int count = Integer.parseInt(input.readLine());
        if (connect < 100 || connect > 10000 || total < connect || total > 20000 || count < 1 || count > 10)
            throw new IllegalArgumentException("Finite probe bounds required");
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(connect)).build()) {
            for (int i = 0; i < count; i++) {
                var request = HttpRequest.newBuilder(uri).timeout(Duration.ofMillis(total))
                    .header("Content-Type", "application/json").header(header, credential)
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
                long start = System.nanoTime();
                try {
                    var response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                    System.out.println(i + "\t" + response.statusCode() + "\t" + millis(start) + "\tOK\t"
                        + Base64.getEncoder().encodeToString(response.body().getBytes(StandardCharsets.UTF_8)));
                } catch (Exception failure) {
                    System.out.println(i + "\t0\t" + millis(start) + "\t" + failure.getClass().getName() + "\t");
                }
                Thread.sleep(100);
            }
        }
    }
    private static String decode(String value) { return new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8); }
    private static long millis(long start) { return (System.nanoTime() - start) / 1_000_000; }
}
