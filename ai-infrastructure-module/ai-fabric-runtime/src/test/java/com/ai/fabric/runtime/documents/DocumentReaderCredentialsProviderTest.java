package com.ai.fabric.runtime.documents;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.time.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.*;

class DocumentReaderCredentialsProviderTest {
    static final String TOKEN="canary_reader_token_123456789012345678901234567890";
    @Test void brokerCachesThenRenewsReadOnlySessionAndNeverFallsBackAfterDenial() throws Exception {
        var calls=new AtomicInteger();var now=new AtomicReference<>(Instant.parse("2026-12-01T12:00:00Z"));
        var clock=new Clock(){public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId zone){return this;}public Instant instant(){return now.get();}};
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/api/document-storage/runtime/readers/dep-owned/staging",exchange->{
            assertThat(exchange.getRequestMethod()).isEqualTo("POST");assertThat(exchange.getRequestHeaders().getFirst("X-LoomAI-Document-Reader")).isEqualTo(TOKEN);
            int call=calls.incrementAndGet();byte[] bytes=call>1?"denied".getBytes():("{\"accessKeyId\":\"canary-key\",\"secretAccessKey\":\"canary-secret\",\"sessionToken\":\"canary-session\",\"expiresAt\":\""+now.get().plusSeconds(900)+"\"}").getBytes();
            exchange.sendResponseHeaders(call>1?401:200,bytes.length);exchange.getResponseBody().write(bytes);exchange.close();
        });server.start();
        try{
            var options=options(server.getAddress().getPort());var provider=new DocumentReaderCredentialsProvider(options,clock);
            assertThat(provider.resolveCredentials().accessKeyId()).isEqualTo("canary-key");provider.resolveCredentials();assertThat(calls.get()).isEqualTo(1);
            now.set(now.get().plusSeconds(241));
            assertThatThrownBy(provider::resolveCredentials).hasMessage("Read-only document credentials could not be renewed.").hasMessageNotContaining(TOKEN).hasMessageNotContaining("canary-secret").hasNoCause();
            assertThat(calls.get()).isEqualTo(2);
        }finally{server.stop(0);}
    }
    @Test void credentialRedirectsAreNeverFollowed() throws Exception {
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);var redirected=new AtomicInteger();
        server.createContext("/api/document-storage/runtime/readers/dep-owned/staging",exchange->{exchange.getResponseHeaders().set("Location","/leak");exchange.sendResponseHeaders(302,-1);exchange.close();});
        server.createContext("/leak",exchange->{redirected.incrementAndGet();exchange.sendResponseHeaders(200,-1);exchange.close();});server.start();
        try{var provider=new DocumentReaderCredentialsProvider(options(server.getAddress().getPort()),Clock.systemUTC());assertThatThrownBy(provider::resolveCredentials).hasMessageContaining("could not be renewed");assertThat(redirected.get()).isZero();}finally{server.stop(0);}
    }
    @Test void endpointContractRequiresHttpsOrExplicitLoopbackExceptionAndExactMachinePath(){
        for(String value:new String[]{"http://example.test/api/document-storage/runtime/readers/dep/stage","https://user:pass@example.test/api/document-storage/runtime/readers/dep/stage","https://example.test/other","https://example.test/api/document-storage/runtime/readers/dep/stage?redirect=x"}){
            var options=new DocumentKnowledgeProperties.S3();options.setReaderUrl(value);options.setReaderToken(TOKEN);
            assertThatThrownBy(()->new DocumentReaderCredentialsProvider(options,Clock.systemUTC())).hasMessage("Document reader connection is invalid.");
        }
    }
    private static DocumentKnowledgeProperties.S3 options(int port){var options=new DocumentKnowledgeProperties.S3();options.setReaderUrl("http://127.0.0.1:"+port+"/api/document-storage/runtime/readers/dep-owned/staging");options.setReaderToken(TOKEN);options.setAllowInsecureReaderEndpoint(true);return options;}
}
