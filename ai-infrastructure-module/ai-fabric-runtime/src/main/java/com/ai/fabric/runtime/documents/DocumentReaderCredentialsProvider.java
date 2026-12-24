package com.ai.fabric.runtime.documents;

import com.fasterxml.jackson.databind.ObjectMapper;
import software.amazon.awssdk.auth.credentials.AwsCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;

/** Renews only source-read credentials. No uploader or Platform AWS key is installed in the runtime. */
final class DocumentReaderCredentialsProvider implements AwsCredentialsProvider {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final URI endpoint;
    private final String token;
    private final Clock clock;
    private volatile AwsCredentials cached;
    private volatile Instant renewAt=Instant.MIN;
    DocumentReaderCredentialsProvider(DocumentKnowledgeProperties.S3 options,Clock clock) {
        this.clock=clock;token=options.getReaderToken();
        try{
            endpoint=URI.create(options.getReaderUrl());
            boolean local=options.isAllowInsecureReaderEndpoint() && "http".equals(endpoint.getScheme())
                && java.util.Set.of("localhost","127.0.0.1","[::1]").contains(endpoint.getHost());
            if((!"https".equals(endpoint.getScheme())&&!local) || endpoint.getHost()==null
                || endpoint.getUserInfo()!=null || endpoint.getQuery()!=null || endpoint.getFragment()!=null
                || (!local&&endpoint.getPort()!=-1&&endpoint.getPort()!=443)
                || !endpoint.getPath().matches("/api/document-storage/runtime/readers/[A-Za-z0-9_-]+/[A-Za-z0-9_-]+")
                || token==null || !token.matches("[A-Za-z0-9_-]{40,128}"))throw new IllegalArgumentException();
        }catch(Exception invalid){throw new IllegalStateException("Document reader connection is invalid.");}
    }
    @Override public synchronized AwsCredentials resolveCredentials() {
        Instant now=clock.instant();if(cached!=null&&now.isBefore(renewAt))return cached;
        HttpURLConnection connection=null;
        try{
            connection=(HttpURLConnection)endpoint.toURL().openConnection(Proxy.NO_PROXY);
            connection.setInstanceFollowRedirects(false);connection.setConnectTimeout(5000);connection.setReadTimeout(10000);
            connection.setRequestMethod("POST");connection.setRequestProperty("X-LoomAI-Document-Reader",token);connection.setRequestProperty("Accept","application/json");
            if(connection.getResponseCode()!=200)throw new IllegalStateException();
            byte[] bytes;try(var stream=connection.getInputStream()){bytes=stream.readNBytes(32769);}
            if(bytes.length>32768)throw new IllegalStateException();
            var json=JSON.readTree(bytes);Instant expires=Instant.parse(json.path("expiresAt").asText());
            for(String field:new String[]{"accessKeyId","secretAccessKey","sessionToken"})if(!json.path(field).isTextual()||json.path(field).asText().isBlank()||json.path(field).asText().length()>16000)throw new IllegalStateException();
            if(!expires.isAfter(now.plusSeconds(60)))throw new IllegalStateException();
            cached=AwsSessionCredentials.create(json.path("accessKeyId").asText(),json.path("secretAccessKey").asText(),json.path("sessionToken").asText());
            renewAt=expires.minusSeconds(60).isBefore(now.plusSeconds(240))?expires.minusSeconds(60):now.plusSeconds(240);return cached;
        }catch(Exception invalid){throw new IllegalStateException("Read-only document credentials could not be renewed.");}
        finally{if(connection!=null)connection.disconnect();}
    }
}
