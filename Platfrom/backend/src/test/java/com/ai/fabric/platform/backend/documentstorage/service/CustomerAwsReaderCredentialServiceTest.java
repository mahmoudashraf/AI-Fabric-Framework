package com.ai.fabric.platform.backend.documentstorage.service;

import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.repository.*;
import com.ai.fabric.platform.backend.deployment.service.DeploymentDocumentStorageBindingService;
import com.ai.fabric.platform.backend.documentstorage.entity.DocumentStorageConnectionEntity;
import com.ai.fabric.platform.backend.documentstorage.provider.CustomerAwsDocumentStorageProvider;
import com.ai.fabric.platform.backend.documentstorage.repository.DocumentStorageConnectionRepository;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.sts.model.Credentials;
import java.time.Instant;
import java.util.Optional;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CustomerAwsReaderCredentialServiceTest {
    final DeploymentRepository deployments=mock(DeploymentRepository.class);
    final DeploymentProviderResourceHandleRepository handles=mock(DeploymentProviderResourceHandleRepository.class);
    final DeploymentTargetProfileRepository targets=mock(DeploymentTargetProfileRepository.class);
    final DocumentStorageConnectionRepository connections=mock(DocumentStorageConnectionRepository.class);
    final PlatformSecretService secrets=mock(PlatformSecretService.class);
    final CustomerAwsDocumentStorageProvider aws=mock(CustomerAwsDocumentStorageProvider.class);
    final com.ai.fabric.platform.backend.deployment.operations.lifecycle.LifecycleClaimGuard lifecycle=mock(com.ai.fabric.platform.backend.deployment.operations.lifecycle.LifecycleClaimGuard.class);
    final CustomerAwsReaderCredentialService service=new CustomerAwsReaderCredentialService(deployments,handles,targets,connections,secrets,aws,new ObjectMapper(),lifecycle);
    final String token="valid_reader_token_123456789012345678901234567890";
    DeploymentEntity deployment;DeploymentProviderResourceHandleEntity handle;DocumentStorageConnectionEntity connection;String key;
    @BeforeEach void setup(){
        deployment=new DeploymentEntity();deployment.setId("dep-owned");deployment.setCustomerId("customer");deployment.setTenantId("tenant");when(deployments.findById("dep-owned")).thenReturn(Optional.of(deployment));
        var target=new DeploymentTargetProfileEntity();target.setId("stage");target.setActive(true);when(targets.findById("stage")).thenReturn(Optional.of(target));
        handle=new DeploymentProviderResourceHandleEntity();handle.setId("binding");handle.setDeploymentId("dep-owned");handle.setTargetProfileId("stage");handle.setResourceKind(DeploymentDocumentStorageBindingService.RESOURCE_KIND);handle.setStatus("CONFIGURED");handle.setMetadataJson("{\"credentialsMode\":\"AWS_ROLE_BROKER\",\"storageConnectionId\":\"connection\",\"awsAccountId\":\"123456789012\"}");
        when(handles.findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc("dep-owned","stage",DeploymentDocumentStorageBindingService.RESOURCE_KIND)).thenReturn(Optional.of(handle));
        key=DeploymentDocumentStorageBindingService.secretKey("dep-owned","stage");
        when(secrets.resolveSecretForDeployment(any(),eq("dep-owned"),eq("stage"))).thenAnswer(call->java.util.Map.of(key+"_READER_TOKEN",token,key+"_BUCKET","customer-bucket",key+"_REGION","eu-north-1",key+"_PREFIX","knowledge/staging/").get(call.getArgument(0)));
        connection=new DocumentStorageConnectionEntity();connection.setId("connection");connection.setCustomerId("customer");connection.setTenantId("tenant");connection.setMode("CUSTOMER_AWS_S3");connection.setStatus("READY");connection.setRootPrefix("knowledge/");connection.setRegion("eu-north-1");connection.setBucket("customer-bucket");when(connections.findById("connection")).thenReturn(Optional.of(connection));
        connection.setAwsConfigJson("{\"accountId\":\"123456789012\"}");
        when(aws.reader(eq(connection),eq("knowledge/staging/"))).thenReturn(Credentials.builder().accessKeyId("read-only-key-canary").secretAccessKey("read-only-secret-canary").sessionToken("read-only-session").expiration(Instant.now().plusSeconds(900)).build());
    }
    @Test void dedicatedTokenCanRequestOnlyServerOwnedReadScope(){
        assertThat(service.credentials("dep-owned","stage",token).accessKeyId()).isEqualTo("read-only-key-canary");verify(aws).reader(connection,"knowledge/staging/");verify(aws,never()).upload(any(),any(),any(),any(),any());
    }
    @Test void missingWrongAndOtherTargetTokensNeverReachAws(){
        for(String candidate:new String[]{null,"invalid","wrong_reader_token_123456789012345678901234567890"})assertThatThrownBy(()->service.credentials("dep-owned","stage",candidate)).hasMessageContaining("authorization failed");
        assertThatThrownBy(()->service.credentials("dep-owned","foreign-target",token)).hasMessageContaining("authorization failed");verifyNoInteractions(aws);
    }
    @Test void foreignCustomerOrTenantConnectionCannotIssueCredentials(){
        connection.setCustomerId("foreign");assertThatThrownBy(()->service.credentials("dep-owned","stage",token)).hasMessageContaining("authorization failed");connection.setCustomerId("customer");connection.setTenantId("foreign");assertThatThrownBy(()->service.credentials("dep-owned","stage",token)).hasMessageContaining("authorization failed");verifyNoInteractions(aws);
    }
    @Test void disconnectionAndDeletionImmediatelyBlockNewSessions(){
        connection.setStatus("DISCONNECTED");assertThatThrownBy(()->service.credentials("dep-owned","stage",token)).hasMessageContaining("authorization failed");connection.setStatus("READY");deployment.setDeletionRequestedAt(Instant.now());assertThatThrownBy(()->service.credentials("dep-owned","stage",token)).hasMessageContaining("authorization failed");verifyNoInteractions(aws);
    }
    @Test void changedBucketAndPrefixCannotSelectOtherSource(){
        connection.setBucket("foreign-bucket");assertThatThrownBy(()->service.credentials("dep-owned","stage",token)).hasMessageContaining("authorization failed");connection.setBucket("customer-bucket");connection.setRootPrefix("private/");assertThatThrownBy(()->service.credentials("dep-owned","stage",token)).hasMessageContaining("authorization failed");verifyNoInteractions(aws);
    }
    @Test void upstreamSecretsAreNeverReturnedInErrorOrCause(){
        when(aws.reader(any(),any())).thenThrow(new IllegalStateException("sdk-canary-secret"));assertThatThrownBy(()->service.credentials("dep-owned","stage",token)).hasMessageContaining("could not be renewed").hasMessageNotContaining("sdk-canary-secret").hasNoCause();
    }
    @Test void nativeRetirementClaimsBlockCredentialRenewal(){
        doThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"TARGET_NATIVE_OPERATION_IN_PROGRESS"))
            .when(lifecycle).requireAvailable("dep-owned","stage");
        assertThatThrownBy(()->service.credentials("dep-owned","stage",token)).hasMessageContaining("authorization failed");verifyNoInteractions(aws);
    }
    @Test void mismatchedBindingIdentityAndAwsAccountCannotRenew(){
        handle.setTargetProfileId("other");assertThatThrownBy(()->service.credentials("dep-owned","stage",token)).hasMessageContaining("authorization failed");
        handle.setTargetProfileId("stage");handle.setDeploymentId("other");assertThatThrownBy(()->service.credentials("dep-owned","stage",token)).hasMessageContaining("authorization failed");
        handle.setDeploymentId("dep-owned");connection.setAwsConfigJson("{\"accountId\":\"999999999999\"}");
        assertThatThrownBy(()->service.credentials("dep-owned","stage",token)).hasMessageContaining("authorization failed");verifyNoInteractions(aws);
    }
}
