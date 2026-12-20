package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.model.UpsertDocumentStorageBindingRequest;
import com.ai.fabric.platform.backend.deployment.repository.*;
import com.ai.fabric.platform.backend.documentstorage.entity.DocumentStorageUploadEntity;
import com.ai.fabric.platform.backend.documentstorage.service.CustomerDocumentStorageService;
import com.ai.fabric.platform.backend.secret.repository.PlatformSecretRepository;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import static com.ai.fabric.platform.backend.documentstorage.service.CustomerDocumentStorageService.sha256;
import static com.ai.fabric.platform.backend.deployment.service.DeploymentDocumentStorageBindingService.*;
import static org.springframework.http.HttpStatus.CONFLICT;

/** Reuse an independently approved, object-only reader. No discovery, reader creation or rotation. */
@RestController
@ConditionalOnProperty(name="platform.recovery.reader-review")
@PreAuthorize("hasRole('PLATFORM_ADMIN')")
public class ReviewedRecoveryReader {
    record FilePin(String upload, String revision, Boolean publicApproved, JsonNode processing) {}
    record Review(String brain, String release, String worker, String sourceBinding, String dataset,
                  String reader, String inventory, List<FilePin> files) {
        @Override public String toString() { return "Protected recovery review"; }
    }
    record Credentials(String accessKey, String secretKey) {
        @Override public String toString() { return "Protected reader"; }
    }
    private final Review pin;
    private final ProductionRecoveryReview production;
    private final DeploymentRepository brains;
    private final DeploymentReleaseRepository releases;
    private final DeploymentVersionRepository versions;
    private final DeploymentProviderResourceHandleRepository handles;
    private final DeploymentDocumentBindingResolver resolver;
    private final DeploymentDocumentStorageBindingService bindings;
    private final PlatformSecretRepository keys;
    private final PlatformSecretService secrets;
    private final CustomerDocumentStorageService storage;
    private final PlatformAuditService audit;
    private final ObjectMapper mapper;

    public ReviewedRecoveryReader(@Value("${platform.recovery.reader-review}") String encoded,
        ProductionRecoveryReview production, DeploymentRepository brains, DeploymentReleaseRepository releases,
        DeploymentVersionRepository versions, DeploymentProviderResourceHandleRepository handles,
        DeploymentDocumentBindingResolver resolver, DeploymentDocumentStorageBindingService bindings,
        PlatformSecretRepository keys, PlatformSecretService secrets, CustomerDocumentStorageService storage,
        PlatformAuditService audit, ObjectMapper mapper) {
        try {
            pin = mapper.readValue(Base64.getDecoder().decode(encoded), Review.class);
            validate(pin);
        } catch (Exception invalid) { throw new IllegalArgumentException("Invalid object-only recovery approval."); }
        this.production=production; this.brains=brains; this.releases=releases; this.versions=versions;
        this.handles=handles; this.resolver=resolver; this.bindings=bindings; this.keys=keys;
        this.secrets=secrets; this.storage=storage; this.audit=audit; this.mapper=mapper;
    }

    static void validate(Review p) {
        check(p.reader().matches("[a-f0-9]{64}") && p.inventory().matches("[a-f0-9]{64}")
            && !p.sourceBinding().isBlank() && !p.dataset().isBlank() && !p.brain().isBlank()
            && !p.release().isBlank() && !p.worker().isBlank() && p.files().size()==14
            && p.files().stream().map(FilePin::upload).distinct().count()==14
            && p.files().stream().map(FilePin::revision).distinct().count()==14
            && p.files().stream().allMatch(f -> !f.upload().isBlank() && f.revision().matches("[a-f0-9]{64}")
                && f.publicApproved()!=null && f.processing().isObject() && !f.processing().isEmpty()));
    }

    static void checkKey(Credentials input, String expected) {
        check(input!=null && input.accessKey()!=null && input.accessKey().matches("[A-Z0-9]{20}")
            && input.secretKey()!=null && input.secretKey().matches("[a-zA-Z0-9+/]{40}")
            && MessageDigest.isEqual(sha256(input.accessKey()+"\n"+input.secretKey()).getBytes(StandardCharsets.US_ASCII),
                expected.getBytes(StandardCharsets.US_ASCII)));
    }

    static void checkRevision(DocumentStorageUploadEntity row, FilePin file, String root) {
        check("UPLOADED".equals(row.getStatus()) && row.getLastError()==null && row.getSizeBytes()>0
            && row.getObjectKey().startsWith(root) && row.getObjectKey().length()>root.length()
            && row.getProviderVersionId()!=null && !row.getProviderVersionId().isBlank()
            && !"null".equals(row.getProviderVersionId()) && row.getEtag()!=null && !row.getEtag().isBlank()
            && row.getSha256().matches("[a-f0-9]{64}") && file.upload().equals(row.getId())
            && file.revision().equals(sha256(String.join(":",sha256(row.getObjectKey()),sha256(row.getProviderVersionId()),
                sha256(row.getEtag()),Long.toString(row.getSizeBytes()),row.getSha256()))));
    }

    @PostMapping("/api/deployments/{id}/rebuild/{source}/approved-reader")
    @Transactional
    public Map<String,Object> bind(@PathVariable String id, @PathVariable String source, @RequestBody Credentials input) {
        check(pin.brain().equals(id) && pin.release().equals(source));
        checkKey(input,pin.reader());
        var brain=brains.findByIdForUpdate(id).orElseThrow(ReviewedRecoveryReader::blocked);
        var release=releases.findByIdForUpdate(source).orElseThrow(ReviewedRecoveryReader::blocked);
        var review=production.inspect(id,source);
        check("documents".equals(review.route()) && !review.armed() && pin.worker().equals(review.worker())
            && releases.findByDeploymentIdAndTargetProfileIdOrderByCreatedAtDesc(id,pin.worker()).isEmpty()
            && handles.findByDeploymentIdAndTargetProfileIdOrderByUpdatedAtDesc(id,pin.worker()).isEmpty()
            && handles.ownershipRecordCount(id,pin.worker())==0);
        var version=versions.findById(release.getDeploymentVersionId()).orElseThrow(ReviewedRecoveryReader::blocked);
        var library=approved(brain,version,release);
        String k=secretKey(id,pin.worker());
        for(String suffix:List.of("ENDPOINT","REGION","BUCKET","PREFIX","ACCESS_KEY","SECRET_KEY","SESSION_TOKEN",
                                  "MOUNTED_ROOT","READER_URL","READER_TOKEN")) check(!keys.existsById(k+"_"+suffix));
        var connection=storage.ready(id,library.connection());
        var request=new UpsertDocumentStorageBindingRequest(pin.worker(),S3_CONNECTOR,
            "https://s3."+connection.getRegion()+".amazonaws.com",connection.getRegion(),connection.getBucket(),
            connection.getRootPrefix()+library.folder(),input.accessKey(),input.secretKey(),null,false,true,false,null);
        var bound=bindings.upsertHostedConnection(id,request,library.connection(),"reader-"+pin.inventory());
        check(bound.credentialsPresent() && pin.worker().equals(bound.targetProfileId())
            && !pin.sourceBinding().equals(bound.bindingRef()));
        verifyDestination(brain,version,pin.worker());
        audit.record("APPROVED_RECOVERY_READER_BOUND","DEPLOYMENT",id,
            Map.of("sourceRelease",source,"target",pin.worker(),"binding",bound.bindingRef(),"inventory",pin.inventory()));
        return Map.of("binding",bound.bindingRef(),"documents",library.documents().size(),"status",bound.status());
    }

    boolean matches(String id, String source) { return pin.brain().equals(id) && pin.release().equals(source); }

    BrainRecoveryDocuments.Library verifiedLibrary(DeploymentEntity brain, DeploymentVersionEntity version,
            DeploymentReleaseEntity source, String destination, ProductionRecoveryReview.DocumentImage patch) {
        check(pin.inventory().equals(patch.inventory()) && pin.release().equals(patch.release())
            && pin.worker().equals(destination) && matches(brain.getId(),source.getId()));
        var library = approved(brain,version,source);
        verifyDestination(brain,version,destination);
        var snapshot = resolver.snapshot(brain,version,destination);
        check(patch.binding().equals(snapshot.path("resourceHandleId").asText())
            && !pin.sourceBinding().equals(patch.binding()));
        return library;
    }

    BrainRecoveryDocuments.Library approved(DeploymentEntity brain,DeploymentVersionEntity version,DeploymentReleaseEntity release) {
        var id=brain.getId();
        check(matches(id,release.getId()) && id.equals(release.getDeploymentId()) && !pin.worker().equals(release.getTargetProfileId()));
        resolver.requireUnchanged(brain,version,release);
        var snapshot=resolver.snapshot(brain,version,release.getTargetProfileId());
        var meta=snapshot.path("safeMetadata");
        var name=meta.path("storageConnectionId").asText("");
        check(!name.isBlank() && pin.sourceBinding().equals(snapshot.path("resourceHandleId").asText())
            && "LOOMAI_MANAGED".equals(meta.path("storageOwnership").asText())
            && meta.path("readOnly").asBoolean() && meta.path("objectVersioningAvailable").asBoolean()
            && !meta.path("pathStyleAccess").asBoolean(true) && S3_CONNECTOR.equals(meta.path("connectorType").asText()));
        var connection=storage.ready(id,name);
        var prefix=secrets.resolveSecretForDeployment(secretKey(id,release.getTargetProfileId())+"_PREFIX",
            id,release.getTargetProfileId());
        check("LOOMAI_HOSTED_S3".equals(connection.getMode()) && brain.getCustomerId().equals(connection.getCustomerId())
            && brain.getTenantId().equals(connection.getTenantId()) && connection.getBucket().equals(meta.path("bucketAlias").asText())
            && connection.getRegion().matches("[a-z]{2}-[a-z]+-[0-9]+") && connection.getRegion().equals(meta.path("region").asText())
            && ("s3."+connection.getRegion()+".amazonaws.com").equals(meta.path("endpointHost").asText())
            && prefix!=null && prefix.startsWith(connection.getRootPrefix())
            && sha256(prefix).equals(meta.path("allowedPrefixDigest").asText()));
        var folder=prefix.substring(connection.getRootPrefix().length());
        check(!folder.isBlank() && folder.equals(CustomerDocumentStorageService.relativePrefix(folder)));
        var documents=new ArrayList<BrainRecoveryDocuments.Document>();
        var paths=new HashSet<String>();
        for(var f:pin.files()){
            var row=storage.requireUpload(id,name,f.upload());
            checkRevision(row,f,prefix);
            check(paths.add(row.getObjectKey()));
            documents.add(new BrainRecoveryDocuments.Document(f.upload(),row.getFilename(),pin.dataset(),
                f.publicApproved(),DeploymentEvidenceFingerprint.hash(mapper,mapper.valueToTree(List.of(pin.inventory(),f)))));
        }
        return new BrainRecoveryDocuments.Library(name,folder,List.copyOf(documents));
    }

    void verifyDestination(DeploymentEntity brain,DeploymentVersionEntity version,String target) {
        check(pin.worker().equals(target));
        var meta=resolver.snapshot(brain,version,target).path("safeMetadata");
        check(meta.path("readOnly").asBoolean() && "LOOMAI_MANAGED".equals(meta.path("storageOwnership").asText()));
        String base=secretKey(brain.getId(),target);
        checkKey(new Credentials(secrets.resolveSecretForDeployment(base+"_ACCESS_KEY",brain.getId(),target),
            secrets.resolveSecretForDeployment(base+"_SECRET_KEY",brain.getId(),target)),pin.reader());
    }

    private static ResponseStatusException blocked() {
        return new ResponseStatusException(CONFLICT,"Recheck the reviewed document versions, reader and destination.");
    }
    private static void check(boolean ok) { if(!ok) throw blocked(); }
}
