import java.io.*;
import java.net.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.concurrent.Semaphore;

/** Transport only for a networkless test container; all endpoints are fixed and local. */
public final class PilotPorts {
    static final Path SESS = Path.of("/pilot-session");
    static final Semaphore slots = new Semaphore(16);

    public static void main(String[] args) throws Exception {
        // Forward only the pilot ports. No forwarded destination is taken from the request.
        bind("brain", 18097, true);
        bind("connector", 18099, false);
        if (args[0].equals("produs")) {
            if (NetworkInterface.networkInterfaces().anyMatch(n -> !n.getName().equals("lo"))) {
                throw new IllegalStateException("Expected a disconnected test namespace");
            }
            System.setProperty("javax.net.ssl.trustStore", Path.of("pilot-trust.p12").toAbsolutePath().toString());
            System.setProperty("javax.net.ssl.trustStorePassword", Files.readString(Path.of("pilot-trust.pass")).strip());
            var receiver = InetAddress.getByName("review.test");
            if (NetworkInterface.getByInetAddress(receiver) == null ||
                !InetAddress.getByName("api.openai.com").isLoopbackAddress()) {
                throw new IllegalStateException("Missing isolated pilot transports");
            }
            bind("meter", 443, false);
            bind("mcp", 18100, false);
            bind("receiver", new InetSocketAddress(receiver, 443), false);
        } else bind("meter", 18098, false);
        com.ai.fabric.runtime.AIFabricRuntimeApplication.main(new String[0]);
    }

    private static void bind(String name, int port, boolean incoming) throws Exception {
        bind(name, new InetSocketAddress("127.0.0.1", port), incoming);
    }

    private static void bind(String name, InetSocketAddress local, boolean incoming) throws Exception {
        var socket = SESS.resolve(name + ".sock");
        var unix = UnixDomainSocketAddress.of(socket);
        var listener = incoming ? ServerSocketChannel.open(StandardProtocolFamily.UNIX) : ServerSocketChannel.open();
        if (incoming) Files.deleteIfExists(socket);
        listener.bind(incoming ? unix : local, 16);
        Thread.ofPlatform().daemon().name("pilot-" + name).start(() -> {
            while (listener.isOpen()) {
                try {
                    var client = listener.accept();
                    if (!slots.tryAcquire()) { client.close(); continue; }
                    Thread.startVirtualThread(() -> {
                        try (client; var peer = SocketChannel.open(incoming ? local : unix)) {
                            var upstream = Thread.startVirtualThread(() -> copy(client, peer));
                            copy(peer, client);
                            upstream.join();
                        } catch (Exception ignored) {
                            System.err.println("pilot transport interrupted: " + name);
                        } finally { slots.release(); }
                    });
                } catch (IOException e) { return; }
            }
        });
    }

    private static void copy(SocketChannel from, SocketChannel to) {
        var buffer = java.nio.ByteBuffer.allocate(16384);
        try {
            while (from.read(buffer) >= 0) {
                buffer.flip();
                while (buffer.hasRemaining()) to.write(buffer);
                buffer.clear();
            }
            to.shutdownOutput();
        } catch (IOException ended) {
            try { to.close(); } catch (IOException ignored) {}
        }
    }
}
