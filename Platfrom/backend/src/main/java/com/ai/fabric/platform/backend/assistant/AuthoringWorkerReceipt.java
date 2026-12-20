package com.ai.fabric.platform.backend.assistant;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;

import static com.ai.fabric.platform.backend.assistant.AuthoringRecovery.require;

/** One-use challenge on the existing private production listener, never a request-supplied address. */
final class AuthoringWorkerReceipt {
    private AuthoringWorkerReceipt() {}

    static String requireInstalled(String key, String app, String image, String release) {
        byte[] nonce = new byte[32];
        new SecureRandom().nextBytes(nonce);
        try (var socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1",8097),3000);
            socket.setSoTimeout(10000);
            socket.getOutputStream().write(0);
            socket.getOutputStream().write(nonce);
            var proof = socket.getInputStream().readNBytes(33);
            verify(key,app,image,release,nonce,proof);
            return release;
        } catch (IOException unavailable) {
            throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,"Authoring worker proof unavailable");
        }
    }

    static void verify(String key, String app, String image, String release, byte[] nonce, byte[] proof) {
        require(key != null && key.matches("[0-9a-f]{64}") && nonce.length == 32 && proof.length == 32
            && app.matches("[a-z0-9]{24}") && image.matches("sha256:[a-f0-9]{64}")
            && release != null && release.matches("rel-[a-f0-9]{8}"));
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(HexFormat.of().parseHex(key),"HmacSHA256"));
            String header = "authoring-worker-v1|" + app + "|" + image + "|" + release + "|" + AuthoringRecovery.MODEL + "|";
            mac.update(header.getBytes(StandardCharsets.US_ASCII));
            require(MessageDigest.isEqual(mac.doFinal(nonce),proof));
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException("Worker receipt verification unavailable");
        }
    }
}
