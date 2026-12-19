package com.ai.fabric.platform.backend.documentstorage.service;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.customerselfservice.model.CustomerOfferContracts.Operation;
import com.ai.fabric.platform.backend.customerselfservice.service.CustomerSelfServiceOperationBoundary;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.model.UpsertDocumentStorageBindingRequest;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentTargetProfileRepository;
import com.ai.fabric.platform.backend.deployment.service.DeploymentAccessService;
import com.ai.fabric.platform.backend.deployment.service.DeploymentDocumentStorageBindingService;
import com.ai.fabric.platform.backend.deployment.service.DeploymentOperationIdempotencyKey;
import com.ai.fabric.platform.backend.documentstorage.entity.*;
import com.ai.fabric.platform.backend.documentstorage.model.DocumentStorageContracts.*;
import com.ai.fabric.platform.backend.documentstorage.provider.CustomerDocumentStorageProvider;
import com.ai.fabric.platform.backend.documentstorage.provider.DocumentStorageProviderException;
import com.ai.fabric.platform.backend.documentstorage.repository.*;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

/** Owns source-file storage, not document parsing, vectors or runtime manifests. */
@Service
public class CustomerDocumentStorageService {
    public static final int MAX_UPLOAD_BYTES = 20 * 1024 * 1024;
    private static final Map<String,String> DOCUMENT_TYPES = Map.of(
        "txt","text/plain", "json","application/json", "pdf","application/pdf", "doc","application/msword",
        "docx","application/vnd.openxmlformats-officedocument.wordprocessingml.document", "png","image/png",
        "jpg","image/jpeg", "jpeg","image/jpeg", "tif","image/tiff", "tiff","image/tiff");
    private final DeploymentRepository deployments;
    private final DeploymentAccessService access;
    private final DocumentStorageConnectionRepository connections;
    private final DocumentStorageUploadRepository uploads;
    private final CustomerDocumentStorageProvider provider;
    private final DeploymentDocumentStorageBindingService bindings;
    private final DeploymentTargetProfileRepository targets;
    private final CustomerSelfServiceOperationBoundary boundary;
    private final PlatformSecretService secrets;
    private final PlatformAuditService audit;
    private final ObjectMapper mapper;
    // Bound paid source-storage side effects, independently of AI semantic decisions.
    @Value("${platform.document-storage.max-connections-per-customer:3}")
    private int maxConnections = 3;
    @Value("${platform.document-storage.max-uploads-per-connection:100}")
    private int maxUploads = 100;
    private com.ai.fabric.platform.backend.documentstorage.provider.CustomerAwsDocumentStorageProvider customerAws;

    @org.springframework.beans.factory.annotation.Autowired
    public void setCustomerAws(com.ai.fabric.platform.backend.documentstorage.provider.CustomerAwsDocumentStorageProvider provider) { customerAws=provider; }

    public CustomerDocumentStorageService(DeploymentRepository deployments, DeploymentAccessService access,
        DocumentStorageConnectionRepository connections, DocumentStorageUploadRepository uploads,
        CustomerDocumentStorageProvider provider, DeploymentDocumentStorageBindingService bindings,
        DeploymentTargetProfileRepository targets, CustomerSelfServiceOperationBoundary boundary,
        PlatformSecretService secrets, PlatformAuditService audit, ObjectMapper mapper) {
        this.deployments=deployments; this.access=access; this.connections=connections; this.uploads=uploads;
        this.provider=provider; this.bindings=bindings; this.targets=targets; this.boundary=boundary;
        this.secrets=secrets; this.audit=audit; this.mapper=mapper;
    }

    public Catalogue list(String deploymentId) {
        var deployment = requireDeployment(deploymentId);
        return new Catalogue(provider.enabled(), MAX_UPLOAD_BYTES, DOCUMENT_TYPES.keySet().stream().sorted().toList(),
            connections.findByCustomerIdAndTenantIdOrderByCreatedAtDesc(deployment.getCustomerId(), deployment.getTenantId())
                .stream().map(this::summary).toList(), customerAws!=null && customerAws.enabled());
    }

    public Connection createAws(String deploymentId,CreateAws request) {
        var deployment=requireDeployment(deploymentId);requireAws();
        if(request==null)throw invalid("AWS storage details are required.");
        String operation=DeploymentOperationIdempotencyKey.require(request.operationKey());
        String name=text(request.name(),160,"Storage name"),account=text(request.accountId(),12,"AWS account ID");
        if(!account.matches("[0-9]{12}"))throw invalid("Enter the 12-digit AWS account ID that owns the bucket.");
        String bucket=text(request.bucket(),63,"Bucket"),region=text(request.region(),32,"Region");
        if(!bucket.matches("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]")||bucket.contains("..")||bucket.matches("[0-9.]+"))throw invalid("Enter a valid existing AWS S3 bucket name.");
        if(!region.matches("[a-z]{2}(?:-[a-z]+)+-[1-9][0-9]*")||region.startsWith("cn-")||region.startsWith("us-gov-"))throw invalid("Choose an AWS commercial region.");
        String prefix=relativePrefix(text(request.rootPrefix(),480,"Allowed folder"));
        if(prefix.length()>480)throw invalid("The allowed folder is too long.");
        String kms=request.kmsKeyArn()==null?"":request.kmsKeyArn().trim();
        if(!kms.isBlank()&&!kms.matches("arn:aws:kms:"+java.util.regex.Pattern.quote(region)+":"+account+":key/[a-fA-F0-9-]{36}"))throw invalid("Enter the customer-managed KMS key ARN in this bucket's account and region.");
        String fingerprint=sha256(name+"|"+account+"|"+bucket+"|"+region+"|"+prefix+"|"+request.uploadsEnabled()+"|"+kms);
        var existing=connections.findByCustomerIdAndTenantIdAndOperationKey(deployment.getCustomerId(),deployment.getTenantId(),operation);
        if(existing.isPresent()){
            if(!"CUSTOMER_AWS_S3".equals(existing.get().getMode())||!fingerprint.equals(awsConfig(existing.get()).path("creationFingerprint").asText()))throw conflict("This operation key belongs to different storage details.");
            return summary(existing.get());
        }
        if(activeConnectionCount(deployment)>=maxConnections)throw conflict("The storage connection limit is reached. Reuse an existing connection.");
        var entity=new DocumentStorageConnectionEntity();entity.setId("dsc-"+UUID.randomUUID());entity.setCustomerId(deployment.getCustomerId());entity.setTenantId(deployment.getTenantId());
        entity.setName(name);entity.setMode("CUSTOMER_AWS_S3");entity.setBucket(bucket);entity.setRegion(region);entity.setRootPrefix(prefix);entity.setStatus("AWAITING_AUTHORIZATION");entity.setOperationKey(operation);entity.setCreatedAt(Instant.now());entity.setUpdatedAt(entity.getCreatedAt());
        var cfg=mapper.createObjectNode().put("accountId",account).put("externalId","loomai-"+UUID.randomUUID()).put("uploadsEnabled",request.uploadsEnabled()).put("kmsKeyArn",kms).put("creationFingerprint",fingerprint);
        entity.setAwsConfigJson(cfg.toString());requireAwsPolicySize(entity,prefix,true);entity=connections.saveAndFlush(entity);
        audit.record("CUSTOMER_AWS_STORAGE_CONNECTION_CREATED","DEPLOYMENT",deploymentId,Map.of("connectionId",entity.getId(),"bucketCreated",false));return summary(entity);
    }

    public AwsInstructions awsInstructions(String deploymentId,String connectionId) {
        var c=requireAwsConnection(deploymentId,connectionId);requireAws();var cfg=awsConfig(c);
        return new AwsInstructions(customerAws.principalArn(),cfg.path("externalId").asText(),
            com.ai.fabric.platform.backend.documentstorage.provider.CustomerAwsStoragePolicies.roleName(c,"DocumentReader"),
            cfg.path("uploadsEnabled").asBoolean()?com.ai.fabric.platform.backend.documentstorage.provider.CustomerAwsStoragePolicies.roleName(c,"ConsoleUploader"):null,
            com.ai.fabric.platform.backend.documentstorage.provider.CustomerAwsStoragePolicies.template(c,customerAws.principalArn()));
    }

    public Connection authorizeAws(String deploymentId,String connectionId,AuthorizeAws request) {
        var c=requireAwsConnection(deploymentId,connectionId);requireAws();if(request==null)throw invalid("AWS role details are required.");
        String operation=DeploymentOperationIdempotencyKey.require(request.operationKey());var cfg=awsConfig(c);String account=cfg.path("accountId").asText();
        String reader=roleArn(request.readerRoleArn(),account),writer=cfg.path("uploadsEnabled").asBoolean()?roleArn(request.uploadRoleArn(),account):"";
        if(!writer.isBlank()&&writer.equals(reader))throw invalid("Use separate IAM roles for runtime reads and Console uploads.");
        if(cfg.path("uploadsEnabled").asBoolean()&&!request.confirmTestWrite())throw invalid("Confirm the small upload test before checking this connection.");
        if("DISCONNECTED".equals(c.getStatus()))throw conflict("Create a new connection to reconnect disconnected storage.");
        if("READY".equals(c.getStatus())){
            if(reader.equals(cfg.path("readerRoleArn").asText())&&writer.equals(cfg.path("uploadRoleArn").asText("")))return summary(c);
            throw conflict("Use a new connection to replace authorized AWS roles. Existing bindings are not changed silently.");
        }
        if("PREPARING".equals(c.getStatus())&&c.getUpdatedAt()!=null&&c.getUpdatedAt().isAfter(Instant.now().minusSeconds(300)))throw conflict("Connection checks are in progress. Refresh its status.");
        c.setStatus("PREPARING");c.setLastError(null);c.setUpdatedAt(Instant.now());c=connections.saveAndFlush(c);
        try{
            var verified=customerAws.verify(c,reader,writer,request.confirmTestWrite(),operation);
            c.setAwsConfigJson(verified.toString());c.setStatus("READY");c.setUpdatedAt(Instant.now());c=connections.saveAndFlush(c);
            audit.record("CUSTOMER_AWS_STORAGE_VERIFIED","DEPLOYMENT",deploymentId,Map.of("connectionId",connectionId,"uploadsEnabled",cfg.path("uploadsEnabled").asBoolean()));return summary(c);
        }catch(RuntimeException error){c.setStatus("FAILED");c.setLastError(providerFailure("AWS access could not be verified. Check the role trust, bucket owner, allowed folder and permissions.",error));c.setUpdatedAt(Instant.now());connections.saveAndFlush(c);throw unavailable(c.getLastError());}
    }

    public Connection disconnectAws(String deploymentId,String connectionId) {
        var c=requireAwsConnection(deploymentId,connectionId);if("DISCONNECTED".equals(c.getStatus()))return summary(c);
        c.setStatus("DISCONNECTED");c.setUpdatedAt(Instant.now());c=connections.saveAndFlush(c);
        audit.record("CUSTOMER_AWS_STORAGE_DISCONNECTED","DEPLOYMENT",deploymentId,Map.of("connectionId",connectionId,"sourceObjectsDeleted",false));return summary(c);
    }
    private DocumentStorageConnectionEntity requireAwsConnection(String deploymentId,String connectionId){var c=requireConnection(deploymentId,connectionId);if(!isAws(c))throw invalid("This is not a customer AWS connection.");return c;}
    private void requireAws(){if(customerAws==null||!customerAws.enabled())throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Customer AWS storage is not configured. Existing managed and S3-compatible storage remain available.");}
    static boolean isAws(DocumentStorageConnectionEntity c){return "CUSTOMER_AWS_S3".equals(c.getMode());}
    static ObjectNode awsConfig(DocumentStorageConnectionEntity c){return com.ai.fabric.platform.backend.documentstorage.provider.CustomerAwsStoragePolicies.config(c);}
    private String roleArn(String value,String account){String arn=text(value,512,"IAM role ARN");if(!arn.matches("arn:aws:iam::"+account+":role/[A-Za-z0-9_+=,.@/-]{1,256}"))throw invalid("The IAM role must belong to the AWS account that owns this connection's bucket.");return arn;}

    public Connection create(String deploymentId, Create request) {
        var deployment=requireDeployment(deploymentId);
        if(request==null)throw invalid("Storage creation request is required.");
        requireProvider();
        String operation=DeploymentOperationIdempotencyKey.require(request.operationKey());
        String name=text(request.name(),160,"Storage name");
        var existing=connections.findByCustomerIdAndTenantIdAndOperationKey(deployment.getCustomerId(), deployment.getTenantId(), operation);
        if(existing.isPresent()) {
            if(!name.equals(existing.get().getName())) throw conflict("This operation key belongs to a different storage request.");
            return summary(existing.get());
        }
        if(activeConnectionCount(deployment)>=maxConnections)
            throw conflict("The hosted storage connection limit is reached. Reuse an existing connection or contact the integration team.");
        var entity=new DocumentStorageConnectionEntity();
        entity.setId("dsc-"+UUID.randomUUID());
        entity.setCustomerId(deployment.getCustomerId()); entity.setTenantId(deployment.getTenantId());
        entity.setName(name); entity.setMode("LOOMAI_HOSTED_S3");
        entity.setBucket(provider.bucketPrefix()+"-"+entity.getId().substring(4).replace("-","").substring(0,24));
        entity.setRegion(provider.region()); entity.setRootPrefix("knowledge/"); entity.setStatus("NOT_PREPARED");
        entity.setOperationKey(operation); entity.setCreatedAt(Instant.now()); entity.setUpdatedAt(entity.getCreatedAt());
        entity=connections.saveAndFlush(entity);
        audit.record("DOCUMENT_STORAGE_CONNECTION_CREATED","DEPLOYMENT",deploymentId,Map.of("connectionId",entity.getId(),"cloudProvisioned",false));
        return summary(entity);
    }

    // Provider operations deliberately run outside a control-plane transaction.
    public Connection prepare(String deploymentId,String connectionId,Command request) {
        requireDeployment(deploymentId);
        if(request==null)throw invalid("Storage preparation request is required.");
        DeploymentOperationIdempotencyKey.require(request.operationKey());
        var connection=requireConnection(deploymentId,connectionId);
        if(isAws(connection))throw invalid("Use Check AWS connection to authorize this existing bucket.");
        requireProvider();
        if("READY".equals(connection.getStatus())) return summary(connection);
        if("PREPARING".equals(connection.getStatus())) throw conflict("Storage preparation is already in progress. Refresh its status.");
        connection.setStatus("PREPARING"); connection.setLastError(null); connection.setUpdatedAt(Instant.now());
        connection=connections.saveAndFlush(connection);
        try {
            var bucket=provider.prepareBucket(connection.getId(),connection.getCustomerId(),connection.getBucket());
            if(!connection.getBucket().equals(bucket.name())||!bucket.versioningEnabled())
                throw conflict("Storage provider did not confirm the expected private versioned bucket.");
            connection.setStatus("READY"); connection.setUpdatedAt(Instant.now());
            connections.saveAndFlush(connection);
            audit.record("DOCUMENT_STORAGE_PREPARED","DEPLOYMENT",deploymentId,Map.of("connectionId",connectionId));
            return summary(connection);
        } catch(RuntimeException error) {
            connection.setStatus("FAILED"); connection.setLastError(providerFailure("Storage preparation failed. Check provider permissions and retry.",error));
            connection.setUpdatedAt(Instant.now()); connections.saveAndFlush(connection);
            throw unavailable(connection.getLastError());
        }
    }

    public Binding bind(String deploymentId,String connectionId,Bind request) {
        var deployment=requireDeployment(deploymentId);
        if(request==null)throw invalid("Target binding request is required.");
        var connection=ready(deploymentId,connectionId);
        if(isAws(connection))return bindAws(deployment,connection,request);
        requireProvider();
        String operation=DeploymentOperationIdempotencyKey.require(request.operationKey());
        var target=targets.findById(text(request.targetProfileId(),64,"Target"))
            .filter(value->value.isActive()).orElseThrow(()->notFound("Active target was not found."));
        boundary.require(deployment,target.getId(),null,Operation.BINDING_REPLACE,operation,Map.of(),null,null,null);
        String prefix=connection.getRootPrefix()+relativePrefix(request.prefix());
        String readerId="loomai-doc-reader-"+sha256(connectionId+"|"+deploymentId+"|"+target.getId()+"|"+prefix).substring(0,40);
        String secretRef="MANAGED_DOCUMENT_READER_"+sha256(readerId).substring(0,40).toUpperCase(Locale.ROOT);
        String accessKey=secrets.resolveSecretForDeployment(secretRef+"_ACCESS_KEY",deploymentId,target.getId());
        String secretKey=secrets.resolveSecretForDeployment(secretRef+"_SECRET_KEY",deploymentId,target.getId());
        if(accessKey==null || secretKey==null) {
            if(accessKey!=null || secretKey!=null) throw conflict("Reader credential storage is incomplete; operator reconciliation is required.");
            CustomerDocumentStorageProvider.Reader reader;
            try { reader=provider.createReader(readerId,connection.getBucket(),prefix); }
            catch(DocumentStorageProviderException error) { throw unavailable(providerFailure("The target reader could not be prepared.",error)); }
            // Store the returned secret before any subsequent provider or binding operation.
            secrets.upsertTargetManagedSecret(secretRef+"_ACCESS_KEY",reader.accessKey(),deploymentId,target.getId(),Map.of("purpose","DOCUMENT_STORAGE_READER"));
            secrets.upsertTargetManagedSecret(secretRef+"_SECRET_KEY",reader.secretKey(),deploymentId,target.getId(),Map.of("purpose","DOCUMENT_STORAGE_READER"));
            accessKey=reader.accessKey(); secretKey=reader.secretKey();
        }
        var binding=bindings.upsertHostedConnection(deploymentId,new UpsertDocumentStorageBindingRequest(
            target.getId(),DeploymentDocumentStorageBindingService.S3_CONNECTOR,provider.endpoint(),connection.getRegion(),
            connection.getBucket(),prefix,accessKey,secretKey,null,false,true,false,null),connectionId,operation);
        return new Binding(summary(connection),binding);
    }

    private Binding bindAws(DeploymentEntity deployment,DocumentStorageConnectionEntity connection,Bind request) {
        requireAws();String operation=DeploymentOperationIdempotencyKey.require(request.operationKey());
        String target=text(request.targetProfileId(),64,"Target"),prefix=connection.getRootPrefix()+relativePrefix(request.prefix());
        if(prefix.length()>480)throw invalid("The combined AWS folder path must not exceed 480 characters.");
        requireAwsPolicySize(connection,prefix,false);
        byte[] bytes=new byte[32];new java.security.SecureRandom().nextBytes(bytes);
        String token=java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String base=customerAws.readerBaseUrl().replaceAll("/+$","");
        var requestBinding=new UpsertDocumentStorageBindingRequest(target,DeploymentDocumentStorageBindingService.S3_CONNECTOR,
            "https://s3."+connection.getRegion()+".amazonaws.com",connection.getRegion(),connection.getBucket(),prefix,
            null,null,null,false,awsConfig(connection).path("objectVersioningAvailable").asBoolean(),false,null);
        var binding=bindings.upsertAwsConnection(deployment.getId(),requestBinding,connection.getId(),
            base+"/api/document-storage/runtime/readers/"+deployment.getId()+"/"+target,token,awsConfig(connection).path("accountId").asText(),operation);
        return new Binding(summary(connection),binding);
    }

    public List<Upload> uploads(String deploymentId,String connectionId) {
        requireConnection(deploymentId,connectionId);
        return uploads.findByConnectionIdOrderByCreatedAtDesc(connectionId).stream().map(this::summary).toList();
    }

    public Upload upload(String deploymentId,String connectionId,String filename,String purposePrefix,String operationKey,byte[] bytes) {
        var connection=ready(deploymentId,connectionId);
        if(isAws(connection)){requireAws();if(!awsConfig(connection).path("uploadsEnabled").asBoolean())throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Console uploads were not authorized for this AWS connection.");}
        else requireProvider();
        String operation=DeploymentOperationIdempotencyKey.require(operationKey);
        filename=filename(filename);
        String prefix=relativePrefix(purposePrefix);
        String contentType=validateContents(filename,bytes);
        String hash=sha256(bytes);
        var existing=uploads.findByConnectionIdAndOperationKey(connectionId,operation);
        DocumentStorageUploadEntity upload;
        if(existing.isPresent()) {
            upload=existing.get();
            if(!filename.equals(upload.getFilename())||!prefix.equals(upload.getPrefix())||!hash.equals(upload.getSha256()))
                throw conflict("This operation key belongs to a different document upload.");
            if("UPLOADED".equals(upload.getStatus())) return summary(upload);
            if("UPLOADING".equals(upload.getStatus())) throw conflict("Upload is in progress. Refresh its status before retrying.");
        } else {
            if(uploads.findByConnectionIdOrderByCreatedAtDesc(connectionId).size()>=maxUploads)
                throw conflict("The document upload limit is reached. Contact the integration team before adding more source files.");
            upload=new DocumentStorageUploadEntity(); upload.setId("du-"+UUID.randomUUID());
            upload.setConnectionId(connectionId); upload.setFilename(filename); upload.setPrefix(prefix);
            upload.setObjectKey(connection.getRootPrefix()+prefix+upload.getId()+"/"+filename);
            if(upload.getObjectKey().getBytes(StandardCharsets.UTF_8).length>1024) throw invalid("Document object path is too long.");
            upload.setSizeBytes(bytes.length); upload.setContentType(contentType); upload.setSha256(hash);
            upload.setOperationKey(operation); upload.setCreatedAt(Instant.now());
        }
        upload.setStatus("UPLOADING"); upload.setLastError(null); upload.setUpdatedAt(Instant.now());
        upload=uploads.saveAndFlush(upload);
        try {
            var stored=isAws(connection)?customerAws.upload(connection,upload.getObjectKey(),bytes,contentType,hash):provider.putObject(connection.getBucket(),upload.getObjectKey(),bytes,contentType,hash);
            if(stored.size()!=bytes.length) throw conflict("Uploaded document size could not be verified.");
            upload.setEtag(stored.etag()); upload.setProviderVersionId(stored.versionId());
            upload.setStatus("UPLOADED"); upload.setUpdatedAt(Instant.now()); uploads.saveAndFlush(upload);
            audit.record("DOCUMENT_SOURCE_UPLOADED","DEPLOYMENT",deploymentId,Map.of("connectionId",connectionId,"uploadId",upload.getId(),"bytes",bytes.length,"indexed",false));
            return summary(upload);
        } catch(RuntimeException error) {
            upload.setStatus("FAILED"); upload.setLastError(providerFailure("Upload could not be confirmed. Retry the same operation; it will not create a second document.",error));
            upload.setUpdatedAt(Instant.now()); uploads.saveAndFlush(upload);
            throw unavailable(upload.getLastError());
        }
    }

    public DeploymentEntity requireDeployment(String id) {
        var deployment=deployments.findById(id).orElseThrow(()->notFound("Deployment was not found."));
        if(deployment.getArchivedAt()!=null||deployment.getDeletionRequestedAt()!=null) throw conflict("Deployment is archived or being removed.");
        return access.requireDeploymentAdminAccess(deployment);
    }

    public DocumentStorageConnectionEntity requireConnection(String deploymentId,String connectionId) {
        var deployment=requireDeployment(deploymentId);
        return connections.findById(connectionId)
            .filter(value->Objects.equals(value.getCustomerId(),deployment.getCustomerId())&&Objects.equals(value.getTenantId(),deployment.getTenantId()))
            .orElseThrow(()->notFound("Document storage connection was not found."));
    }

    public DocumentStorageConnectionEntity ready(String deploymentId,String connectionId) {
        var value=requireConnection(deploymentId,connectionId);
        if(!"READY".equals(value.getStatus())) throw conflict(isAws(value)?"Connect and verify AWS storage before uploading or binding documents.":"Prepare storage before uploading or binding documents.");
        return value;
    }
    private long activeConnectionCount(DeploymentEntity deployment) {
        return connections.findByCustomerIdAndTenantIdOrderByCreatedAtDesc(deployment.getCustomerId(),deployment.getTenantId()).stream()
            .filter(c->!isAws(c)||!"DISCONNECTED".equals(c.getStatus())).count();
    }
    private void requireAwsPolicySize(DocumentStorageConnectionEntity connection,String prefix,boolean metadata) {
        if(com.ai.fabric.platform.backend.documentstorage.provider.CustomerAwsStoragePolicies.read(connection,prefix,metadata).toString().length()>2048)
            throw invalid("This AWS folder path exceeds the scoped session-policy limit. Choose a shorter allowed folder.");
    }

    public DocumentStorageUploadEntity requireUpload(String deploymentId,String connectionId,String uploadId) {
        requireConnection(deploymentId,connectionId);
        return uploads.findById(uploadId).filter(value->connectionId.equals(value.getConnectionId())&&"UPLOADED".equals(value.getStatus()))
            .orElseThrow(()->notFound("Confirmed document upload was not found."));
    }

    private void requireProvider() {
        if(!provider.enabled()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"LoomAI document storage is not configured. Customer-provided storage remains available.");
    }

    private String validateContents(String filename,byte[] bytes) {
        if(bytes==null||bytes.length==0||bytes.length>MAX_UPLOAD_BYTES) throw invalid("Upload a supported document of at most 20 MiB.");
        String extension=filename.substring(filename.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
        if(!Set.of("txt","json").contains(extension)) return DOCUMENT_TYPES.get(extension);
        try { StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)); }
        catch(Exception error) { throw invalid("Documents must contain UTF-8 text."); }
        if(filename.toLowerCase(Locale.ROOT).endsWith(".json")) {
            try { if(mapper.reader().with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(bytes)==null) throw new IllegalArgumentException(); }
            catch(Exception error) { throw invalid("The JSON document is not valid JSON."); }
            return "application/json";
        }
        return "text/plain; charset=utf-8";
    }

    static String filename(String value) {
        String name=text(value,180,"Filename");
        String lower=name.toLowerCase(Locale.ROOT);
        if(name.contains("/")||name.contains("\\")||name.chars().anyMatch(Character::isISOControl)
            ||lower.lastIndexOf('.')<1||!DOCUMENT_TYPES.containsKey(lower.substring(lower.lastIndexOf('.')+1)))
            throw invalid("Choose a PDF, Word, image, TXT or JSON filename without folders or control characters.");
        return name;
    }

    public static String relativePrefix(String value) {
        String prefix=value==null||value.isBlank()?"public/":value.trim();
        if(prefix.length()>480||prefix.startsWith("/")||prefix.contains("\\")) throw invalid("Use a relative purpose folder.");
        String[] segments=prefix.split("/",-1);
        for(int i=0;i<segments.length;i++) {
            if(i==segments.length-1&&segments[i].isEmpty()) continue;
            if(!segments[i].matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")||segments[i].equals(".")||segments[i].equals(".."))
                throw invalid("Use folder names containing letters, numbers, dots, hyphens or underscores.");
        }
        return prefix.endsWith("/")?prefix:prefix+"/";
    }

    private Connection summary(DocumentStorageConnectionEntity c) {
        AwsDetails aws=null;if(isAws(c)){var cfg=awsConfig(c);aws=new AwsDetails(cfg.path("accountId").asText(),cfg.path("externalId").asText(),cfg.path("readerRoleArn").asText(null),cfg.path("uploadRoleArn").asText(null),cfg.path("uploadsEnabled").asBoolean(),cfg.path("kmsKeyArn").asText(null),cfg.path("verifiedAt").asText(null));}
        return new Connection(c.getId(),c.getName(),c.getMode(),c.getBucket(),c.getRegion(),c.getRootPrefix(),c.getStatus(),c.getLastError(),c.getCreatedAt(),c.getUpdatedAt(),aws);
    }
    private Upload summary(DocumentStorageUploadEntity u) { return new Upload(u.getId(),u.getConnectionId(),u.getFilename(),u.getObjectKey(),u.getPrefix(),u.getSizeBytes(),u.getContentType(),u.getSha256(),u.getStatus(),u.getLastError(),u.getCreatedAt()); }
    static String text(String value,int max,String field) { if(value==null||value.isBlank()||value.trim().length()>max) throw invalid(field+" is required and must be bounded.");return value.trim(); }
    public static String sha256(String value) { return sha256(value.getBytes(StandardCharsets.UTF_8)); }
    private static String sha256(byte[] value) { try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));}catch(Exception error){throw new IllegalStateException(error);} }
    static ResponseStatusException conflict(String message) {return new ResponseStatusException(HttpStatus.CONFLICT,message);}
    static ResponseStatusException invalid(String message) {return new ResponseStatusException(HttpStatus.BAD_REQUEST,message);}
    static ResponseStatusException notFound(String message) {return new ResponseStatusException(HttpStatus.NOT_FOUND,message);}
    static ResponseStatusException unavailable(String message) {return new ResponseStatusException(HttpStatus.BAD_GATEWAY,message);}
    private static String providerFailure(String message,RuntimeException error) {
        if(error instanceof DocumentStorageProviderException failure) {
            // These are provider-owned fixed codes/enums, never an SDK message or cause chain.
            return message+" ["+failure.getCode()+(failure.getAwsErrorCode()==null?"":"; "+failure.getAwsErrorCode())+"]";
        }
        return message;
    }
}
