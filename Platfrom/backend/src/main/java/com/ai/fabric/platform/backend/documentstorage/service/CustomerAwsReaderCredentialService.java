package com.ai.fabric.platform.backend.documentstorage.service;

import com.ai.fabric.platform.backend.deployment.repository.*;
import com.ai.fabric.platform.backend.deployment.service.DeploymentDocumentStorageBindingService;
import com.ai.fabric.platform.backend.documentstorage.provider.CustomerAwsDocumentStorageProvider;
import com.ai.fabric.platform.backend.documentstorage.repository.DocumentStorageConnectionRepository;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Objects;

@Service
public class CustomerAwsReaderCredentialService {
    private final DeploymentRepository deployments;
    private final DeploymentProviderResourceHandleRepository handles;
    private final DeploymentTargetProfileRepository targets;
    private final DocumentStorageConnectionRepository connections;
    private final PlatformSecretService secrets;
    private final CustomerAwsDocumentStorageProvider aws;
    private final com.ai.fabric.platform.backend.deployment.operations.lifecycle.LifecycleClaimGuard lifecycle;
    private final ObjectMapper mapper;
    public CustomerAwsReaderCredentialService(DeploymentRepository deployments,DeploymentProviderResourceHandleRepository handles,
        DeploymentTargetProfileRepository targets,DocumentStorageConnectionRepository connections,PlatformSecretService secrets,
        CustomerAwsDocumentStorageProvider aws,ObjectMapper mapper,
        com.ai.fabric.platform.backend.deployment.operations.lifecycle.LifecycleClaimGuard lifecycle) {
        this.deployments=deployments;this.handles=handles;this.targets=targets;this.connections=connections;this.secrets=secrets;this.aws=aws;this.mapper=mapper;this.lifecycle=lifecycle;
    }
    /** The opaque token authorizes only this frozen source binding; role and prefix are never accepted from the caller. */
    public ReaderCredentials credentials(String deploymentId,String targetId,String token) {
        if(token==null||!token.matches("[A-Za-z0-9_-]{40,128}"))throw denied();
        var deployment=deployments.findById(deploymentId).orElseThrow(this::denied);
        if(deployment.getArchivedAt()!=null||deployment.getDeletionRequestedAt()!=null
            ||deployment.getCustomerId()==null||deployment.getTenantId()==null)throw denied();
        targets.findById(targetId).filter(t->t.isActive()&&Objects.equals(targetId,t.getId())).orElseThrow(this::denied);
        try { lifecycle.requireAvailable(deploymentId,targetId); } catch(ResponseStatusException unavailable) { throw denied(); }
        var handle=handles.findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc(deploymentId,targetId,DeploymentDocumentStorageBindingService.RESOURCE_KIND)
            .filter(h->"CONFIGURED".equals(h.getStatus())&&Objects.equals(deploymentId,h.getDeploymentId())
                &&Objects.equals(targetId,h.getTargetProfileId())
                &&DeploymentDocumentStorageBindingService.RESOURCE_KIND.equals(h.getResourceKind())).orElseThrow(this::denied);
        String key=DeploymentDocumentStorageBindingService.secretKey(deploymentId,targetId);
        String expected=secrets.resolveSecretForDeployment(key+"_READER_TOKEN",deploymentId,targetId);
        if(expected==null||!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),token.getBytes(StandardCharsets.UTF_8)))throw denied();
        try{
            var metadata=mapper.readTree(handle.getMetadataJson());if(!"AWS_ROLE_BROKER".equals(metadata.path("credentialsMode").asText()))throw denied();
            var connection=connections.findById(metadata.path("storageConnectionId").asText())
                .filter(c->"CUSTOMER_AWS_S3".equals(c.getMode())&&"READY".equals(c.getStatus())
                    && Objects.equals(c.getCustomerId(),deployment.getCustomerId())&&Objects.equals(c.getTenantId(),deployment.getTenantId())).orElseThrow(this::denied);
            String bucket=secrets.resolveSecretForDeployment(key+"_BUCKET",deploymentId,targetId);
            String region=secrets.resolveSecretForDeployment(key+"_REGION",deploymentId,targetId);
            String prefix=secrets.resolveSecretForDeployment(key+"_PREFIX",deploymentId,targetId);
            if(!Objects.equals(metadata.path("awsAccountId").asText(),
                    com.ai.fabric.platform.backend.documentstorage.provider.CustomerAwsStoragePolicies.config(connection).path("accountId").asText())
                ||metadata.path("awsAccountId").asText().isBlank()
                ||!Objects.equals(bucket,connection.getBucket())||!Objects.equals(region,connection.getRegion())
                ||prefix==null||!prefix.startsWith(connection.getRootPrefix()))throw denied();
            var session=aws.reader(connection,prefix);
            return new ReaderCredentials(session.accessKeyId(),session.secretAccessKey(),session.sessionToken(),session.expiration());
        }catch(ResponseStatusException known){throw known;}catch(RuntimeException known){throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"Read-only AWS access could not be renewed.");}
        catch(Exception invalid){throw denied();}
    }
    private ResponseStatusException denied(){return new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Document reader authorization failed.");}
    public record ReaderCredentials(String accessKeyId,String secretAccessKey,String sessionToken,Instant expiresAt) { }
}
