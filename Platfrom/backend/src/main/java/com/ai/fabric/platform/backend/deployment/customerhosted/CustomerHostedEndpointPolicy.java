package com.ai.fabric.platform.backend.deployment.customerhosted;

import com.ai.fabric.platform.backend.mcp.connection.McpSafeHttpTransport;
import java.net.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@Component
public class CustomerHostedEndpointPolicy {
    private final boolean localTests;
    public CustomerHostedEndpointPolicy(Environment environment,
            @Value("${platform.customer-hosted.allow-local-test-endpoints:false}") boolean localTests) {
        this.localTests = localTests && environment.acceptsProfiles(Profiles.of("local", "test"))
            && !environment.acceptsProfiles(Profiles.of("prod", "production", "staging"));
    }
    public URI normalize(String raw) {
        try {
            URI uri = URI.create(raw);
            if (raw.length() > 2048 || uri.getHost() == null || uri.getUserInfo() != null
                || uri.getQuery() != null || uri.getFragment() != null
                || !(uri.getPath().isEmpty() || "/".equals(uri.getPath()))) throw new IllegalArgumentException();
            if (localTests && isLocalHost(uri.getHost()) && "http".equals(uri.getScheme())
                && uri.getPort() > 0 && uri.getPort() <= 65535)
                return URI.create("http://" + uri.getRawAuthority());
            URI publicUrl = McpSafeHttpTransport.validate(raw);
            return URI.create("https://" + publicUrl.getHost());
        } catch (Exception invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "CUSTOMER_HOSTED_PUBLIC_HTTPS_ORIGIN_REQUIRED");
        }
    }
    boolean allowedAddress(URI uri, InetAddress address) {
        if (localTests && isLocalHost(uri.getHost()) && "http".equals(uri.getScheme())) return address.isLoopbackAddress();
        return publicAddress(address);
    }
    private static boolean isLocalHost(String host) {
        return "localhost".equals(host) || "127.0.0.1".equals(host) || "[::1]".equals(host) || "::1".equals(host);
    }
    // Public unicast only: also reject CGNAT, documentation/benchmark ranges, ULA and IPv4 transition ranges.
    static boolean publicAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
            || address.isSiteLocalAddress() || address.isMulticastAddress()) return false;
        byte[] r = address.getAddress();
        if (r.length == 16) return (r[0] & 0xe0) == 0x20
            && !(r[0] == 0x20 && r[1] == 1 && ((r[2] & 0xfe) == 0 || (r[2] == 0x0d && r[3] == (byte) 0xb8)))
            && !(r[0] == 0x20 && r[1] == 2) && !(r[0] == 0x3f && (r[1] == (byte) 0xfe || r[1] == (byte) 0xff));
        int a = r[0] & 255, b = r[1] & 255, c = r[2] & 255, d = r[3] & 255;
        return a != 0 && a != 10 && a != 127 && a < 224 && !(a == 100 && b >= 64 && b <= 127)
            && !(a == 169 && b == 254) && !(a == 172 && b >= 16 && b <= 31)
            && !(a == 192 && (b == 168 || (b == 0 && (c == 0 || c == 2)) || (b == 88 && c == 99)))
            && !(a == 198 && (b == 18 || b == 19 || (b == 51 && c == 100))) && !(a == 203 && b == 0 && c == 113)
            && !(a == 168 && b == 63 && c == 129 && d == 16);
    }
}
