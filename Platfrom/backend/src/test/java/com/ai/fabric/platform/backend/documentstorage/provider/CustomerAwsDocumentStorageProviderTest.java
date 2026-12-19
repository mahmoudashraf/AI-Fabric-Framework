package com.ai.fabric.platform.backend.documentstorage.provider;

import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.model.*;
import java.time.Instant;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;

class CustomerAwsDocumentStorageProviderTest {
    @Test void configuredRoleMatchesOnlyItsOwnAccountAndRoleSession(){
        String role="arn:aws:iam::123456789012:role/service/loomai-reader-broker";
        assertThat(CustomerAwsDocumentStorageProvider.matchesPrincipal(role,"arn:aws:sts::123456789012:assumed-role/loomai-reader-broker/session")).isTrue();
        assertThat(CustomerAwsDocumentStorageProvider.matchesPrincipal(role,"arn:aws:sts::999999999999:assumed-role/loomai-reader-broker/session")).isFalse();
        assertThat(CustomerAwsDocumentStorageProvider.matchesPrincipal(role,"arn:aws:sts::123456789012:assumed-role/other/session")).isFalse();
    }
    final StsClient sts=mock(StsClient.class);
    final HostedDocumentStorageProperties credentials=new HostedDocumentStorageProperties();
    final CustomerAwsStorageConfiguration.Options options=new CustomerAwsStorageConfiguration.Options();
    CustomerAwsDocumentStorageProvider provider(){
        credentials.setAccessKey("canary-not-real");credentials.setSecretKey("canary-not-real-secret");
        options.setEnabled(true);options.setPrincipalArn("arn:aws:iam::111111111111:user/loomai");options.setReaderBaseUrl("https://api.example.test");
        return new CustomerAwsDocumentStorageProvider(credentials,options){@Override protected StsClient sts(){return sts;}};
    }
    @Test void readerUsesShortLivedSessionWithReadOnlyPrefixPolicy(){
        var p=provider();var c=CustomerAwsStoragePoliciesTest.connection();c.setAwsConfigJson(c.getAwsConfigJson().replace("}",",\"readerRoleArn\":\"arn:aws:iam::123456789012:role/reader\"}"));
        when(sts.assumeRole(any(AssumeRoleRequest.class))).thenReturn(AssumeRoleResponse.builder().credentials(Credentials.builder().accessKeyId("canary-access").secretAccessKey("canary-secret").sessionToken("canary-session").expiration(Instant.now().plusSeconds(900)).build()).build());
        assertThat(p.reader(c,"knowledge/staging/").accessKeyId()).isEqualTo("canary-access");
        var capture=org.mockito.ArgumentCaptor.forClass(AssumeRoleRequest.class);verify(sts).assumeRole(capture.capture());
        assertThat(capture.getValue().durationSeconds()).isEqualTo(900);assertThat(capture.getValue().externalId()).isEqualTo("loomai-external-id");
        assertThat(capture.getValue().policy()).contains("knowledge/staging/*").doesNotContain("s3:Put","s3:Delete");
    }
    @Test void readerCannotRequestOtherFolderOrRawRoot(){
        var p=provider();var c=CustomerAwsStoragePoliciesTest.connection();
        for(String prefix:new String[]{"another/","knowledge","knowledge/staging/../private/"}){
            assertThatThrownBy(()->p.reader(c,prefix)).hasMessageContaining("AWS_READER_PREFIX_REJECTED");
        }verifyNoInteractions(sts);
    }
    @Test void roleTrustThatAcceptsMissingExternalIdIsRejected(){
        var p=provider();var c=CustomerAwsStoragePoliciesTest.connection();
        when(sts.getCallerIdentity(any(GetCallerIdentityRequest.class))).thenReturn(GetCallerIdentityResponse.builder().arn(options.getPrincipalArn()).build());
        when(sts.assumeRole(any(AssumeRoleRequest.class))).thenReturn(AssumeRoleResponse.builder().credentials(Credentials.builder().accessKeyId("canary").secretAccessKey("canary-secret").sessionToken("canary-token").expiration(Instant.now().plusSeconds(900)).build()).build());
        assertThatThrownBy(()->p.verify(c,"arn:aws:iam::123456789012:role/reader","arn:aws:iam::123456789012:role/uploader",true,"check-123"))
            .hasMessageContaining("AWS_ROLE_MUST_REQUIRE_EXTERNAL_ID").hasMessageNotContaining("canary-secret");
    }
    @Test void providerErrorsNeverExposeAwsCredentialOrSdkMessages(){
        var p=provider();when(sts.assumeRole(any(AssumeRoleRequest.class))).thenThrow(new IllegalStateException("canary-secret SDK debug"));
        var c=CustomerAwsStoragePoliciesTest.connection();c.setAwsConfigJson(c.getAwsConfigJson().replace("}",",\"readerRoleArn\":\"arn:aws:iam::123456789012:role/reader\"}"));
        assertThatThrownBy(()->p.reader(c,"knowledge/staging/")).hasMessage("AWS_READER_SESSION_FAILED").hasNoCause();
    }
}
