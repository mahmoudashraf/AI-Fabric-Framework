package com.ai.fabric.product.mcp.gateway.client;

import com.ai.fabric.product.mcp.gateway.config.McpGatewayProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import javax.net.ssl.SSLContext;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Set;

/** A separate, qualification-only SDK client. No production destination is reachable from this instance. */
public final class ReviewClient extends McpStreamableHttpClient {
    // The action service requires an HTTPS binding. TEST-NET-1 is a symbolic identity, never a network target.
    public static final URI IDENTITY = URI.create("https://192.0.2.1/mcp");
    private final URI receiver;

    public ReviewClient(ObjectMapper mapper, McpGatewayProperties properties, int port, SSLContext ssl) {
        this(mapper, properties, URI.create("https://127.0.0.1:" + port + "/mcp"), ssl);
    }

    private ReviewClient(ObjectMapper mapper, McpGatewayProperties properties, URI receiver, SSLContext ssl) {
        super(mapper, properties, new PinnedDnsHttpClient(properties, new OnlyReceiver(receiver), ssl));
        this.receiver = receiver;
    }

    static final class OnlyReceiver extends PublicMcpAddressPolicy {
        private final URI receiver;
        OnlyReceiver(URI receiver) { this.receiver = receiver; }

        @Override public void validateUri(URI uri) throws DestinationRejectedException {
            if (!receiver.equals(uri)) throw new DestinationRejectedException("Not the isolated review receiver.");
        }

        @Override public InetAddress[] resolve(String host) throws UnknownHostException {
            if (!"127.0.0.1".equals(host)) throw new UnknownHostException();
            return new InetAddress[]{InetAddress.getByAddress(new byte[]{127,0,0,1})};
        }
    }

    @Override public McpSession initialize(URI endpoint, McpRequestOptions options) {
        if (!IDENTITY.equals(endpoint) || !"STREAMABLE_HTTP".equals(options.transport())
            || !options.headers().keySet().equals(Set.of("X-MCP-API-KEY"))) throw new SecurityException();
        return super.initialize(receiver, options);
    }

    @Override public JsonNode toolsCall(URI endpoint, String name, JsonNode args, McpRequestOptions options) {
        throw new SecurityException("No direct or checkout calls in this harness.");
    }
}
