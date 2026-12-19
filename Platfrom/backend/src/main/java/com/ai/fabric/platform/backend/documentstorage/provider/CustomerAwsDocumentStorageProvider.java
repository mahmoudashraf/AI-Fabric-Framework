package com.ai.fabric.platform.backend.documentstorage.provider;

import com.ai.fabric.platform.backend.documentstorage.entity.DocumentStorageConnectionEntity;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.*;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.model.*;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import static com.ai.fabric.platform.backend.documentstorage.provider.CustomerAwsStoragePolicies.*;

@Component
public class CustomerAwsDocumentStorageProvider {
    private final HostedDocumentStorageProperties credentials;
    private final CustomerAwsStorageConfiguration.Options options;
    @Autowired public CustomerAwsDocumentStorageProvider(HostedDocumentStorageProperties credentials,CustomerAwsStorageConfiguration.Options options) {
        this.credentials=credentials;this.options=options;
    }
    public boolean enabled() { return options.isEnabled() && text(options.getPrincipalArn()) && text(options.getReaderBaseUrl())
        && text(credentials.getAccessKey()) && text(credentials.getSecretKey()); }
    public String principalArn() {
        requireEnabled();String arn=options.getPrincipalArn();
        if(!arn.matches("arn:aws:iam::[0-9]{12}:(user|role)/[A-Za-z0-9_+=,.@/-]{1,256}"))throw failure("AWS_STORAGE_PRINCIPAL_NOT_CONFIGURED");
        return arn;
    }
    public String readerBaseUrl() {
        requireEnabled();try{var uri=java.net.URI.create(options.getReaderBaseUrl());
            if(!"https".equals(uri.getScheme())||uri.getHost()==null||uri.getUserInfo()!=null||uri.getQuery()!=null||uri.getFragment()!=null
                ||(uri.getPort()!=-1&&uri.getPort()!=443)||(!uri.getPath().isBlank()&&!"/".equals(uri.getPath())))throw new IllegalArgumentException();
            return "https://"+uri.getHost();
        }catch(RuntimeException invalid){throw failure("AWS_READER_PLATFORM_ORIGIN_INVALID");}
    }
    private void requireEnabled() { if(!enabled())throw failure("AWS_STORAGE_NOT_CONFIGURED"); }
    protected StsClient sts() {
        AwsCredentials key=text(credentials.getSessionToken())?AwsSessionCredentials.create(credentials.getAccessKey(),credentials.getSecretKey(),credentials.getSessionToken())
            :AwsBasicCredentials.create(credentials.getAccessKey(),credentials.getSecretKey());
        return StsClient.builder().credentialsProvider(StaticCredentialsProvider.create(key)).region(Region.of(credentials.getRegion()))
            .httpClientBuilder(UrlConnectionHttpClient.builder().connectionTimeout(Duration.ofSeconds(5)).socketTimeout(Duration.ofSeconds(12)))
            .overrideConfiguration(ClientOverrideConfiguration.builder().apiCallTimeout(Duration.ofSeconds(18)).apiCallAttemptTimeout(Duration.ofSeconds(12)).build()).build();
    }
    protected S3Client s3(DocumentStorageConnectionEntity c,Credentials key) {
        return S3Client.builder().region(Region.of(c.getRegion())).credentialsProvider(StaticCredentialsProvider.create(
            AwsSessionCredentials.create(key.accessKeyId(),key.secretAccessKey(),key.sessionToken())))
            .httpClientBuilder(UrlConnectionHttpClient.builder().connectionTimeout(Duration.ofSeconds(5)).socketTimeout(Duration.ofSeconds(15)))
            .overrideConfiguration(ClientOverrideConfiguration.builder().apiCallTimeout(Duration.ofSeconds(25)).apiCallAttemptTimeout(Duration.ofSeconds(15)).build()).build();
    }
    protected Credentials assume(StsClient client,DocumentStorageConnectionEntity c,String arn,String externalId,ObjectNode policy) {
        if(policy.toString().length()>2048)throw failure("AWS_STORAGE_PERMISSION_SCOPE_TOO_LONG");
        var request=AssumeRoleRequest.builder().roleArn(arn).roleSessionName("loomai-doc-"+UUID.randomUUID().toString().substring(0,16))
            .durationSeconds(900).policy(policy.toString());
        if(externalId!=null)request.externalId(externalId);
        var result=client.assumeRole(request.build()).credentials();
        if(result==null || !text(result.accessKeyId()) || !text(result.secretAccessKey()) || !text(result.sessionToken())
            || result.expiration()==null || !result.expiration().isAfter(Instant.now().plusSeconds(120)))throw failure("AWS_STORAGE_SESSION_INVALID");
        return result;
    }
    private Credentials verifiedRole(StsClient client,DocumentStorageConnectionEntity c,String arn,ObjectNode policy) {
        String externalId=config(c).path("externalId").asText();
        var result=assume(client,c,arn,externalId,policy);
        for(String wrong:new String[]{null,"loomai-wrong-"+UUID.randomUUID()}){
            try{assume(client,c,arn,wrong,policy);throw failure("AWS_ROLE_MUST_REQUIRE_EXTERNAL_ID");}
            catch(StsException denied){if(!"AccessDenied".equals(denied.awsErrorDetails()==null?null:denied.awsErrorDetails().errorCode()))throw failure("AWS_ROLE_TRUST_CHECK_FAILED");}
        }
        return result;
    }
    public ObjectNode verify(DocumentStorageConnectionEntity c,String readerRole,String uploaderRole,boolean confirmWrite,String operation) {
        requireEnabled();var cfg=config(c);String account=cfg.path("accountId").asText();
        try(var sts=sts()) {
            if(!matchesPrincipal(principalArn(),sts.getCallerIdentity(GetCallerIdentityRequest.builder().build()).arn()))throw failure("AWS_STORAGE_PRINCIPAL_MISMATCH");
            var reader=verifiedRole(sts,c,readerRole,read(c,c.getRootPrefix(),true));
            try(var s3=s3(c,reader)){
                s3.listObjectsV2(ListObjectsV2Request.builder().bucket(c.getBucket()).expectedBucketOwner(account).prefix(c.getRootPrefix()).maxKeys(1).build());
                var block=s3.getPublicAccessBlock(GetPublicAccessBlockRequest.builder().bucket(c.getBucket()).expectedBucketOwner(account).build()).publicAccessBlockConfiguration();
                if(block==null || !Boolean.TRUE.equals(block.blockPublicAcls()) || !Boolean.TRUE.equals(block.ignorePublicAcls())
                    || !Boolean.TRUE.equals(block.blockPublicPolicy()) || !Boolean.TRUE.equals(block.restrictPublicBuckets()))throw failure("AWS_BUCKET_MUST_BLOCK_PUBLIC_ACCESS");
                var encryption=s3.getBucketEncryption(GetBucketEncryptionRequest.builder().bucket(c.getBucket()).expectedBucketOwner(account).build()).serverSideEncryptionConfiguration();
                String kms=cfg.path("kmsKeyArn").asText("");
                if(encryption==null || encryption.rules().isEmpty() || encryption.rules().stream().noneMatch(rule->{
                    var value=rule.applyServerSideEncryptionByDefault();return value!=null && (kms.isBlank()?value.sseAlgorithm()==ServerSideEncryption.AES256
                        :value.sseAlgorithm()==ServerSideEncryption.AWS_KMS && kms.equals(value.kmsMasterKeyID()));
                }))throw failure("AWS_BUCKET_ENCRYPTION_MISMATCH");
                cfg.put("objectVersioningAvailable",s3.getBucketVersioning(GetBucketVersioningRequest.builder().bucket(c.getBucket()).expectedBucketOwner(account).build()).status()==BucketVersioningStatus.ENABLED);
                if(cfg.path("uploadsEnabled").asBoolean()){
                    if(!confirmWrite)throw failure("AWS_UPLOAD_TEST_CONFIRMATION_REQUIRED");
                    String key=c.getRootPrefix()+".loomai-connection-tests/"+com.ai.fabric.platform.backend.documentstorage.service.CustomerDocumentStorageService.sha256(operation)+".probe";
                    var writer=verifiedRole(sts,c,uploaderRole,write(c,key,false));
                    byte[] bytes=("LoomAI document connection check "+c.getId()).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    String hash=com.ai.fabric.platform.backend.documentstorage.service.CustomerDocumentStorageService.sha256(new String(bytes,java.nio.charset.StandardCharsets.UTF_8));
                    try(var writeClient=s3(c,writer)){put(c,writeClient,key,bytes,"application/octet-stream",hash);}
                    // The reader must be able to read an uploaded object without receiving the writer session.
                    s3.headObject(HeadObjectRequest.builder().bucket(c.getBucket()).key(key).expectedBucketOwner(account).build());
                }
            }
            cfg.put("readerRoleArn",readerRole);if(text(uploaderRole))cfg.put("uploadRoleArn",uploaderRole);
            cfg.put("verifiedAt",Instant.now().toString());return cfg;
        }catch(DocumentStorageProviderException known){throw known;}
        catch(software.amazon.awssdk.awscore.exception.AwsServiceException error){throw failure("AWS_STORAGE_ACCESS_CHECK_FAILED");}
        catch(RuntimeException error){throw failure("AWS_STORAGE_CONNECTION_FAILED");}
    }
    public CustomerDocumentStorageProvider.StoredObject upload(DocumentStorageConnectionEntity c,String key,byte[] bytes,String type,String hash) {
        requireEnabled();var cfg=config(c);if(!cfg.path("uploadsEnabled").asBoolean())throw failure("AWS_UPLOADS_NOT_AUTHORIZED");
        if(!key.startsWith(c.getRootPrefix()) || java.util.Arrays.stream(key.split("/")).anyMatch(s->s.equals("..")||s.equals(".")))throw failure("AWS_UPLOAD_PREFIX_REJECTED");
        try(var sts=sts();var s3=s3(c,assume(sts,c,cfg.path("uploadRoleArn").asText(),cfg.path("externalId").asText(),write(c,key,false)))) {
            return put(c,s3,key,bytes,type,hash);
        }catch(DocumentStorageProviderException known){throw known;}catch(RuntimeException error){throw failure("AWS_DOCUMENT_UPLOAD_FAILED");}
    }
    private CustomerDocumentStorageProvider.StoredObject put(DocumentStorageConnectionEntity c,S3Client s3,String key,byte[] bytes,String type,String hash) {
        var cfg=config(c);String checksum=Base64.getEncoder().encodeToString(HexFormat.of().parseHex(hash));
        var request=PutObjectRequest.builder().bucket(c.getBucket()).key(key).expectedBucketOwner(cfg.path("accountId").asText())
            .ifNoneMatch("*").contentType(type).checksumSHA256(checksum).metadata(Map.of("sha256",hash));
        String kms=cfg.path("kmsKeyArn").asText("");
        if(kms.isBlank())request.serverSideEncryption(ServerSideEncryption.AES256);
        else request.serverSideEncryption(ServerSideEncryption.AWS_KMS).ssekmsKeyId(kms);
        try{s3.putObject(request.build(),RequestBody.fromBytes(bytes));}catch(S3Exception existing){if(existing.statusCode()!=412 && existing.statusCode()!=409)throw existing;}
        var head=s3.headObject(HeadObjectRequest.builder().bucket(c.getBucket()).key(key).expectedBucketOwner(cfg.path("accountId").asText()).checksumMode(ChecksumMode.ENABLED).build());
        if(!checksum.equals(head.checksumSHA256()) || !hash.equals(head.metadata().get("sha256")) || head.contentLength()==null || head.contentLength()!=bytes.length
            || !text(head.eTag()) || Boolean.TRUE.equals(head.deleteMarker()))throw failure("AWS_UPLOAD_READBACK_FAILED");
        return new CustomerDocumentStorageProvider.StoredObject(head.eTag(),head.versionId(),head.contentLength());
    }
    public Credentials reader(DocumentStorageConnectionEntity c,String prefix) {
        requireEnabled();
        try{if(!prefix.startsWith(c.getRootPrefix()) || prefix.length()>480 || !prefix.endsWith("/")
            || !prefix.equals(com.ai.fabric.platform.backend.documentstorage.service.CustomerDocumentStorageService.relativePrefix(prefix)))throw new IllegalArgumentException();}
        catch(RuntimeException invalid){throw failure("AWS_READER_PREFIX_REJECTED");}
        var cfg=config(c);try(var sts=sts()) {return assume(sts,c,cfg.path("readerRoleArn").asText(),cfg.path("externalId").asText(),read(c,prefix,false));}
        catch(DocumentStorageProviderException known){throw known;}catch(RuntimeException error){throw failure("AWS_READER_SESSION_FAILED");}
    }
    private static boolean text(String value){return value!=null&&!value.isBlank();}
    static boolean matchesPrincipal(String principal,String caller) {
        if(principal.equals(caller))return true;
        if(!principal.contains(":role/")||caller==null)return false;
        String account=principal.split(":")[4],name=principal.substring(principal.lastIndexOf('/')+1);
        return caller.matches("arn:aws:sts::"+account+":assumed-role/"+java.util.regex.Pattern.quote(name)+"/[^/]+");
    }
    private static DocumentStorageProviderException failure(String code){return new DocumentStorageProviderException(code);}
}
