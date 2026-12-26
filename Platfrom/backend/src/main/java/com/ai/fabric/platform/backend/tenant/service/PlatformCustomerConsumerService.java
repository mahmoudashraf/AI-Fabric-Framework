package com.ai.fabric.platform.backend.tenant.service;

import com.ai.fabric.platform.backend.aiworkspace.service.AIWorkspaceBindingGuard;
import com.ai.fabric.platform.backend.aiworkspace.entity.AIWorkspaceInstallationEntity;
import com.ai.fabric.platform.backend.aiworkspace.service.AIWorkspaceDeploymentSecurityProjectionService;
import com.ai.fabric.platform.backend.aiworkspace.model.AIWorkspaceInstallationStatus;
import com.ai.fabric.platform.backend.aiworkspace.repository.AIWorkspaceInstallationRepository;
import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.lifecycle.DeploymentTargetMutationService;
import com.ai.fabric.platform.backend.deployment.service.FleetConsumerHandoff;
import com.ai.fabric.platform.backend.customerselfservice.service.CustomerReviewedBindingBoundary;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentReleaseRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentTargetProfileRepository;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity;
import com.ai.fabric.platform.backend.security.PlatformPrincipal;
import com.ai.fabric.platform.backend.security.PlatformSecurityContext;
import com.ai.fabric.platform.backend.security.service.PlatformCustomerAccessService;
import com.ai.fabric.platform.backend.tenant.entity.PlatformConsumerBindingHistoryEntity;
import com.ai.fabric.platform.backend.tenant.entity.PlatformConsumerEntity;
import com.ai.fabric.platform.backend.tenant.entity.PlatformCustomerEntity;
import com.ai.fabric.platform.backend.tenant.model.CreatePlatformConsumerRequest;
import com.ai.fabric.platform.backend.tenant.model.PlatformConsumerBindingHistorySummary;
import com.ai.fabric.platform.backend.tenant.model.PlatformConsumerSummary;
import com.ai.fabric.platform.backend.tenant.model.UpdatePlatformConsumerBindingRequest;
import com.ai.fabric.platform.backend.tenant.model.UpdatePlatformConsumerRequest;
import com.ai.fabric.platform.backend.tenant.repository.PlatformConsumerBindingHistoryRepository;
import com.ai.fabric.platform.backend.tenant.repository.PlatformConsumerRepository;
import com.ai.fabric.platform.backend.tenant.repository.PlatformCustomerRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Collection;
import java.util.Comparator;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;

@Service
public class PlatformCustomerConsumerService {
    @org.springframework.beans.factory.annotation.Autowired
    private com.ai.fabric.platform.backend.deployment.operations.lifecycle.LifecycleClaimGuard lifecycleClaims;

    private static final String ACTIVE = "ACTIVE";
    private static final String DISABLED = "DISABLED";
    private enum BindingProjection { SYNCHRONIZE_DRAFT, RETAIN_UNUSED_PUBLISHED_DRAFT }

    private final PlatformConsumerRepository consumerRepository;
    private final PlatformConsumerBindingHistoryRepository bindingHistoryRepository;
    private final PlatformCustomerRepository customerRepository;
    private final DeploymentRepository deploymentRepository;
    private final DeploymentReleaseRepository deploymentReleaseRepository;
    private final PlatformCustomerAccessService platformCustomerAccessService;
    private final PlatformAuditService platformAuditService;
    private final AIWorkspaceBindingGuard aiWorkspaceBindingGuard;
    private final AIWorkspaceInstallationRepository aiWorkspaceInstallations;
    private final AIWorkspaceDeploymentSecurityProjectionService aiWorkspaceSecurityProjection;
    private final ObjectMapper objectMapper;
    private final DeploymentTargetMutationService targetMutations;
    private final DeploymentTargetProfileRepository targetProfiles;
    private final CustomerReviewedBindingBoundary reviewedBindingBoundary;
    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager unusedCancellationEntityManager;

    public PlatformCustomerConsumerService(PlatformConsumerRepository consumerRepository,
                                           PlatformConsumerBindingHistoryRepository bindingHistoryRepository,
                                           PlatformCustomerRepository customerRepository,
                                           DeploymentRepository deploymentRepository,
                                           DeploymentReleaseRepository deploymentReleaseRepository,
                                           PlatformCustomerAccessService platformCustomerAccessService,
                                           PlatformAuditService platformAuditService,
                                           AIWorkspaceBindingGuard aiWorkspaceBindingGuard,
                                           AIWorkspaceInstallationRepository aiWorkspaceInstallations,
                                           AIWorkspaceDeploymentSecurityProjectionService aiWorkspaceSecurityProjection,
                                           ObjectMapper objectMapper,
                                           DeploymentTargetMutationService targetMutations,
                                           DeploymentTargetProfileRepository targetProfiles,
                                           CustomerReviewedBindingBoundary reviewedBindingBoundary) {
        this.consumerRepository = consumerRepository;
        this.bindingHistoryRepository = bindingHistoryRepository;
        this.customerRepository = customerRepository;
        this.deploymentRepository = deploymentRepository;
        this.deploymentReleaseRepository = deploymentReleaseRepository;
        this.platformCustomerAccessService = platformCustomerAccessService;
        this.platformAuditService = platformAuditService;
        this.aiWorkspaceBindingGuard = aiWorkspaceBindingGuard;
        this.aiWorkspaceInstallations = aiWorkspaceInstallations;
        this.aiWorkspaceSecurityProjection = aiWorkspaceSecurityProjection;
        this.objectMapper = objectMapper;
        this.targetMutations = targetMutations;
        this.targetProfiles = targetProfiles;
        this.reviewedBindingBoundary = reviewedBindingBoundary;
    }

    @Transactional(readOnly = true)
    public List<PlatformConsumerSummary> listConsumers(String customerId) {
        PlatformCustomerEntity customer = requireCustomer(customerId);
        platformCustomerAccessService.requireCustomerManagementAccess(customer.getId());
        return summarizeConsumers(consumerRepository.findByCustomerIdOrderByCreatedAtAsc(customer.getId()));
    }

    @Transactional
    public PlatformConsumerSummary createConsumer(String customerId, CreatePlatformConsumerRequest request) {
        PlatformCustomerEntity customer = requireActiveCustomer(customerId);
        platformCustomerAccessService.requireCustomerManagementAccess(customer.getId());

        String normalizedConsumerId = normalizeConsumerId(request.consumerId());
        if (consumerRepository.findByConsumerIdIgnoreCase(normalizedConsumerId).isPresent()) {
            throw new ResponseStatusException(CONFLICT, "Consumer id already exists: " + normalizedConsumerId);
        }

        Instant now = Instant.now();
        PlatformConsumerEntity consumer = new PlatformConsumerEntity();
        consumer.setId(generateId("con"));
        consumer.setCustomerId(customer.getId());
        consumer.setConsumerId(normalizedConsumerId);
        consumer.setDisplayName(normalizeRequiredDisplayName(request.displayName()));
        consumer.setDescription(normalizeDescription(request.description()));
        consumer.setStatus(ACTIVE);
        consumer.setCreatedAt(now);
        consumer.setUpdatedAt(now);

        String requestedDeploymentId = normalizeOptionalId(request.deploymentId());
        if (requestedDeploymentId != null) {
            DeploymentEntity deployment = requireBindableDeployment(customer.getId(), requestedDeploymentId);
            requireUnscopedBindingAvailable(deployment.getId());
            consumer.setBoundDeploymentId(deployment.getId());
            consumer.setLastBoundAt(now);
        }
        consumerRepository.saveAndFlush(consumer);

        if (requestedDeploymentId != null) {
            recordBindingHistory(
                consumer,
                null,
                requestedDeploymentId,
                normalizeDescription(request.bindingReason()),
                now
            );
        }

        platformAuditService.record(
            "CUSTOMER_CONSUMER_CREATED",
            "PLATFORM_CONSUMER",
            consumer.getConsumerId(),
            auditDetails(
                "customerId", customer.getId(),
                "consumerId", consumer.getConsumerId(),
                "boundDeploymentId", consumer.getBoundDeploymentId()
            )
        );
        return summarizeConsumer(consumer);
    }

    @Transactional
    public PlatformConsumerSummary updateConsumer(String customerId,
                                                  String consumerId,
                                                  UpdatePlatformConsumerRequest request) {
        PlatformConsumerEntity consumer = requireManagedConsumer(customerId, consumerId);
        String nextStatus = normalizeStatus(request.status());
        aiWorkspaceBindingGuard.validateConsumerStatusChange(consumer, nextStatus);
        consumer.setDisplayName(normalizeRequiredDisplayName(request.displayName()));
        consumer.setDescription(normalizeDescription(request.description()));
        consumer.setStatus(nextStatus);
        consumer.setUpdatedAt(Instant.now());
        consumerRepository.save(consumer);

        platformAuditService.record(
            "CUSTOMER_CONSUMER_UPDATED",
            "PLATFORM_CONSUMER",
            consumer.getConsumerId(),
            Map.of(
                "customerId", consumer.getCustomerId(),
                "consumerId", consumer.getConsumerId(),
                "status", consumer.getStatus()
            )
        );
        return summarizeConsumer(consumer);
    }

    @Transactional
    public PlatformConsumerSummary updateBinding(String customerId,
                                                 String consumerId,
                                                 UpdatePlatformConsumerBindingRequest request) {
        PlatformCustomerEntity customer = requireActiveCustomer(customerId);
        platformCustomerAccessService.requireCustomerManagementAccess(customer.getId());
        PlatformConsumerEntity consumer = requireBindingConsumer(customer.getId(), consumerId);
        return updateBindingInternal(
            consumer,
            normalizeOptionalId(request.deploymentId()),
            normalizeOptionalId(request.releaseId()),
            normalizeOptionalId(request.targetProfileId()),
            normalizeDescription(request.reason()),
            true,
            request.expectedBindingRevision(),
            request.operationKey(),
            true,
            true
        );
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public PlatformConsumerSummary updateFleetBinding(FleetConsumerHandoff.Permit permit) {
        var customer = requireActiveCustomer(permit.customer());
        platformCustomerAccessService.requireCustomerManagementAccess(customer.getId());
        var consumer = requireBindingConsumer(customer.getId(), permit.consumer());
        if (!ACTIVE.equalsIgnoreCase(consumer.getStatus()) || !consumer.getConsumerId().equals(permit.consumer())
            || !sameBinding(consumer, permit.deployment(), permit.source(), permit.target())
            || consumer.getBindingRevision() != permit.revision()
            || bindingHistoryRepository.findByConsumerEntityIdAndOperationKey(consumer.getId(), permit.operationKey()).isPresent()) {
            throw new ResponseStatusException(CONFLICT, "FLEET_CONSUMER_CHANGED");
        }
        return updateBindingInternal(consumer, permit.deployment(), permit.destination(), permit.target(),
            "Reviewed Fleet release assignment", true, permit.revision(), permit.operationKey(), true, true,
            BindingProjection.SYNCHRONIZE_DRAFT, permit);
    }

    @Transactional
    public PlatformConsumerSummary updateBindingForTrustedPromotion(String customerId,
                                                                    String consumerId,
                                                                    String deploymentId,
                                                                    String releaseId,
                                                                    String targetProfileId,
                                                                    String reason,
                                                                    Long expectedBindingRevision,
                                                                    String operationKey) {
        requireActiveCustomer(customerId);
        PlatformConsumerEntity consumer = requireBindingConsumer(customerId, consumerId);
        if (!ACTIVE.equalsIgnoreCase(consumer.getStatus())) {
            throw new ResponseStatusException(CONFLICT, "Consumer is disabled: " + consumerId);
        }
        return updateBindingInternal(
            consumer,
            normalizeOptionalId(deploymentId),
            normalizeOptionalId(releaseId),
            normalizeOptionalId(targetProfileId),
            normalizeDescription(reason),
            true,
            expectedBindingRevision,
            operationKey,
            true,
            false
        );
    }

    /**
     * System-only retirement transition. The exact expired assignment and its active workspace
     * installations are fenced in one transaction before provider resources may be reclaimed.
     */
    @Transactional
    public PlatformConsumerSummary detachTargetForRetirement(String customerId,
                                                              String consumerEntityId,
                                                              String deploymentId,
                                                              String targetProfileId,
                                                              Collection<String> releaseIds,
                                                              long expectedBindingRevision,
                                                              String operationKey) {
        PlatformConsumerEntity observed = consumerRepository.findById(consumerEntityId)
            .orElseThrow(() -> new ResponseStatusException(CONFLICT, "CONSUMER_MISSING"));
        if (!customerId.equals(observed.getCustomerId())) {
            throw new ResponseStatusException(CONFLICT, "CONSUMER_OWNERSHIP_CHANGED");
        }
        PlatformConsumerEntity consumer = requireBindingConsumer(customerId, observed.getConsumerId());
        var replay = bindingHistoryRepository.findByConsumerEntityIdAndOperationKey(consumer.getId(), operationKey);
        if (replay.isEmpty()) {
            boolean exactTarget = deploymentId.equals(consumer.getBoundDeploymentId())
                && targetProfileId.equals(consumer.getBoundTargetProfileId());
            boolean exactRelease = releaseIds != null && releaseIds.contains(consumer.getBoundReleaseId());
            if ((!exactTarget && !exactRelease) || consumer.getBindingRevision() != expectedBindingRevision) {
                throw new ResponseStatusException(CONFLICT, "CONSUMER_RETIREMENT_ASSIGNMENT_CHANGED");
            }
            Instant now = Instant.now();
            var active = aiWorkspaceInstallations.findByConsumerEntityIdAndStatusIn(
                consumer.getId(), List.of(AIWorkspaceInstallationStatus.ACTIVE));
            active.forEach(installation -> {
                installation.setStatus(AIWorkspaceInstallationStatus.DISABLED);
                installation.setDisabledAt(now);
                installation.setUpdatedAt(now);
            });
            if (!active.isEmpty()) {
                aiWorkspaceInstallations.saveAllAndFlush(active);
                active.forEach(installation -> platformAuditService.record(
                    "AI_WORKSPACE_INSTALLATION_DISABLED_FOR_TARGET_RETIREMENT",
                    "AI_WORKSPACE_INSTALLATION",
                    installation.getInstallationId(),
                    Map.of("consumerId", consumer.getConsumerId(), "operationKey", operationKey)
                ));
            }
        }
        return updateBindingInternal(
            consumer, null, null, null,
            "Expired customer-staging target retirement", true,
            expectedBindingRevision, operationKey, false, false
        );
    }

    public record UnusedCancellationDetachment(String consumerEntityId, long fromBindingRevision,
                                               long toBindingRevision, String historyId, String operationKey) { }

    /** Trusted cancellation transaction only. This does not retire a target or disable an app. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public UnusedCancellationDetachment detachNeverActivatedForUnusedCancellation(String customerId, String consumerEntityId,
            String deploymentId, String targetProfileId, long expectedBindingRevision, String operationKey,
            Map<String, Long> expectedDraftWorkspaces) {
        return detachNeverActivatedUnusedConfiguration(customerId, consumerEntityId, deploymentId, targetProfileId,
            expectedBindingRevision, operationKey, expectedDraftWorkspaces, "Unused reservation cancellation");
    }

    /** The vector release transaction proves the target has never had runtime or admission effects. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public UnusedCancellationDetachment detachNeverActivatedForUnusedVectorRelease(String customerId, String consumerEntityId,
            String deploymentId, String targetProfileId, long expectedBindingRevision, String operationKey,
            Map<String, Long> expectedDraftWorkspaces) {
        return detachNeverActivatedUnusedConfiguration(customerId, consumerEntityId, deploymentId, targetProfileId,
            expectedBindingRevision, operationKey, expectedDraftWorkspaces, "Unused external vector release");
    }

    /** Called only inside the owner-authorized, fenced admission known-no-effect settlement transaction. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('CUSTOMER_ADMIN')")
    public UnusedCancellationDetachment detachNeverActivatedForKnownNoEffectSettlement(String customerId, String consumerEntityId,
            String deploymentId, String targetProfileId, long expectedBindingRevision, String operationKey,
            Map<String, Long> expectedDraftWorkspaces) {
        var actor = PlatformSecurityContext.currentPrincipal();
        if (!PlatformSecurityContext.isAuthenticated()
            || !org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
            || !com.ai.fabric.platform.backend.security.CustomerSessionSupport.isCustomerSession(actor))
            throw new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN, "NO_EFFECT_CONSUMER_OWNER_SESSION_REQUIRED");
        platformCustomerAccessService.requireCustomerManagementAccess(customerId);
        return detachNeverActivatedConfiguration(customerId, consumerEntityId, deploymentId, targetProfileId,
            expectedBindingRevision, operationKey, expectedDraftWorkspaces, "Known-no-effect admission settlement");
    }

    private UnusedCancellationDetachment detachNeverActivatedUnusedConfiguration(String customerId, String consumerEntityId,
            String deploymentId, String targetProfileId, long expectedBindingRevision, String operationKey,
            Map<String, Long> expectedDraftWorkspaces, String reason) {
        var actor = PlatformSecurityContext.currentPrincipal();
        if (!PlatformSecurityContext.isAuthenticated()
            || !org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
            || actor == null || (actor.role() != com.ai.fabric.platform.backend.security.PlatformRole.PLATFORM_ADMIN
                && actor.role() != com.ai.fabric.platform.backend.security.PlatformRole.PLATFORM_OPERATOR))
            throw new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN, "UNUSED_CONSUMER_CANCELLATION_AUTHORITY_REQUIRED");
        return detachNeverActivatedConfiguration(customerId, consumerEntityId, deploymentId, targetProfileId,
            expectedBindingRevision, operationKey, expectedDraftWorkspaces, reason);
    }

    private UnusedCancellationDetachment detachNeverActivatedConfiguration(String customerId, String consumerEntityId,
            String deploymentId, String targetProfileId, long expectedBindingRevision, String operationKey,
            Map<String, Long> expectedDraftWorkspaces, String reason) {
        requireActiveCustomer(customerId);
        unusedCancellationEntityManager.createNativeQuery("SELECT id FROM platform_consumers WHERE id=?1 FOR UPDATE NOWAIT")
            .setParameter(1, consumerEntityId).getResultList();
        unusedCancellationEntityManager.createNativeQuery("SELECT id FROM ai_workspace_installations WHERE consumer_entity_id=?1 ORDER BY id FOR UPDATE NOWAIT")
            .setParameter(1, consumerEntityId).getResultList();
        var observed = consumerRepository.findById(consumerEntityId).orElseThrow(() -> new ResponseStatusException(CONFLICT, "CONSUMER_MISSING"));
        var consumer = requireBindingConsumer(customerId, observed.getConsumerId());
        if (!consumerEntityId.equals(consumer.getId()) || !customerId.equals(consumer.getCustomerId())
            || !deploymentId.equals(consumer.getBoundDeploymentId()) || !targetProfileId.equals(consumer.getBoundTargetProfileId())
            || consumer.getBoundReleaseId() != null || expectedBindingRevision != 1 || consumer.getBindingRevision() != expectedBindingRevision
            || !ACTIVE.equals(consumer.getStatus()))
            throw new ResponseStatusException(CONFLICT, "UNUSED_CONSUMER_ASSIGNMENT_CHANGED");
        var history = bindingHistoryRepository.findByConsumerEntityIdOrderByCreatedAtDesc(consumerEntityId);
        if (history.size() != 1) throw new ResponseStatusException(CONFLICT, "UNUSED_CONSUMER_HISTORY_UNPROVEN");
        var initial = history.getFirst();
        if (!customerId.equals(initial.getCustomerId()) || initial.getFromDeploymentId() != null || initial.getFromReleaseId() != null
            || initial.getToReleaseId() != null || initial.getFromTargetProfileId() != null
            || !deploymentId.equals(initial.getToDeploymentId()) || !targetProfileId.equals(initial.getToTargetProfileId())
            || !Long.valueOf(0).equals(initial.getFromBindingRevision()) || !Long.valueOf(1).equals(initial.getToBindingRevision()))
            throw new ResponseStatusException(CONFLICT, "UNUSED_CONSUMER_HISTORY_UNPROVEN");
        var apps = aiWorkspaceInstallations.findByConsumerEntityIdAndStatusIn(consumerEntityId,
            List.of(AIWorkspaceInstallationStatus.values()));
        Map<String, Long> actualDrafts = apps.stream().collect(Collectors.toMap(AIWorkspaceInstallationEntity::getId,
            AIWorkspaceInstallationEntity::getRowVersion));
        if (expectedDraftWorkspaces == null || !actualDrafts.equals(expectedDraftWorkspaces)
            || apps.stream().anyMatch(app -> !customerId.equals(app.getCustomerId()) || app.getStatus() != AIWorkspaceInstallationStatus.DRAFT
                || app.getActivatedAt() != null || app.getDisabledAt() != null))
            throw new ResponseStatusException(CONFLICT, "UNUSED_CONSUMER_WORKSPACE_CHANGED");
        var result = updateBindingInternal(consumer, null, null, null, reason, true,
            expectedBindingRevision, operationKey, true, false, BindingProjection.RETAIN_UNUSED_PUBLISHED_DRAFT);
        var receipt = bindingHistoryRepository.findByConsumerEntityIdAndOperationKey(consumerEntityId, operationKey).orElseThrow();
        return new UnusedCancellationDetachment(consumerEntityId, expectedBindingRevision, result.bindingRevision(), receipt.getId(), operationKey);
    }

    @Transactional
    public void deleteConsumer(String customerId, String consumerId) {
        PlatformConsumerEntity consumer = requireManagedConsumer(customerId, consumerId);
        if (StringUtils.hasText(consumer.getBoundDeploymentId())) {
            throw new ResponseStatusException(CONFLICT, "Unbind the consumer before deleting it.");
        }
        aiWorkspaceBindingGuard.validateConsumerDeletion(consumer);
        consumerRepository.delete(consumer);
        platformAuditService.record(
            "CUSTOMER_CONSUMER_DELETED",
            "PLATFORM_CONSUMER",
            consumer.getConsumerId(),
            Map.of(
                "customerId", consumer.getCustomerId(),
                "consumerId", consumer.getConsumerId()
            )
        );
    }

    @Transactional(readOnly = true)
    public List<PlatformConsumerBindingHistorySummary> listBindingHistory(String customerId, String consumerId) {
        PlatformConsumerEntity consumer = requireManagedConsumer(customerId, consumerId);
        List<PlatformConsumerBindingHistoryEntity> history = bindingHistoryRepository
            .findByConsumerEntityIdOrderByCreatedAtDesc(consumer.getId());
        return summarizeBindingHistory(history);
    }

    @Transactional(readOnly = true)
    public Map<String, List<PlatformConsumerSummary>> summarizeConsumersByCustomerIds(Collection<String> customerIds) {
        if (customerIds == null || customerIds.isEmpty()) {
            return Map.of();
        }
        List<String> normalizedIds = customerIds.stream()
            .filter(StringUtils::hasText)
            .map(String::trim)
            .distinct()
            .toList();
        if (normalizedIds.isEmpty()) {
            return Map.of();
        }

        Map<String, List<PlatformConsumerSummary>> result = new LinkedHashMap<>();
        normalizedIds.forEach(customerId -> result.put(customerId, List.of()));

        List<PlatformConsumerSummary> summaries = summarizeConsumers(
            consumerRepository.findByCustomerIdInOrderByCreatedAtAsc(normalizedIds)
        );
        Map<String, List<PlatformConsumerSummary>> grouped = summaries.stream()
            .collect(Collectors.groupingBy(PlatformConsumerSummary::customerId, LinkedHashMap::new, Collectors.toList()));
        grouped.forEach((customerId, consumers) -> result.put(
            customerId,
            consumers.stream()
                .sorted(Comparator.comparing(PlatformConsumerSummary::displayName, String.CASE_INSENSITIVE_ORDER))
                .toList()
        ));
        return result;
    }

    @Transactional(readOnly = true)
    public PlatformConsumerSummary summarizeBoundConsumerForDeployment(String deploymentId) {
        if (!StringUtils.hasText(deploymentId)) {
            return null;
        }
        return consumerRepository.findByBoundDeploymentIdOrderByUpdatedAtDesc(deploymentId.trim())
            .stream()
            .findFirst()
            .map(this::summarizeConsumer)
            .orElse(null);
    }

    @Transactional(readOnly = true)
    public boolean hasBoundConsumer(String deploymentId) {
        return StringUtils.hasText(deploymentId)
            && !consumerRepository.findByBoundDeploymentIdOrderByUpdatedAtDesc(deploymentId.trim()).isEmpty();
    }

    @Transactional(readOnly = true)
    public ResolvedPublicConsumer resolvePublicConsumer(String consumerId) {
        String normalizedConsumerId = normalizeConsumerId(consumerId);
        PlatformConsumerEntity consumer = consumerRepository.findByConsumerIdIgnoreCase(normalizedConsumerId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Consumer not found: " + normalizedConsumerId));
        if (!ACTIVE.equalsIgnoreCase(consumer.getStatus())) {
            throw new ResponseStatusException(CONFLICT, "Consumer is disabled: " + normalizedConsumerId);
        }
        if (!StringUtils.hasText(consumer.getBoundDeploymentId())) {
            throw new ResponseStatusException(CONFLICT, "Consumer is not bound to a deployment: " + normalizedConsumerId);
        }
        DeploymentEntity deployment = deploymentRepository.findById(consumer.getBoundDeploymentId())
            .orElseThrow(() -> new ResponseStatusException(CONFLICT, "Consumer binding points to a missing deployment."));
        if (!consumer.getCustomerId().equals(deployment.getCustomerId())
            || deployment.getArchivedAt() != null || "ARCHIVED".equalsIgnoreCase(deployment.getStatus())) {
            throw new ResponseStatusException(CONFLICT, "Consumer deployment binding ownership or lifecycle changed.");
        }
        DeploymentReleaseEntity release = null;
        if (StringUtils.hasText(consumer.getBoundReleaseId())) {
            release = deploymentReleaseRepository.findById(consumer.getBoundReleaseId().trim())
                .orElseThrow(() -> new ResponseStatusException(CONFLICT, "Consumer binding points to a missing release."));
            if (!deployment.getId().equals(release.getDeploymentId())) {
                throw new ResponseStatusException(CONFLICT, "Consumer release binding does not belong to its deployment.");
            }
            if (!"APPLIED_VERIFIED".equalsIgnoreCase(release.getStatus())
                || !"PASSED".equalsIgnoreCase(release.getVerificationStatus())) {
                throw new ResponseStatusException(CONFLICT, "Consumer release binding is not verified.");
            }
        }
        reviewedBindingBoundary.requireExplicitRuntimeAssignment(deployment.getId(), consumer.getBoundTargetProfileId(), release);
        if (release != null && StringUtils.hasText(consumer.getBoundTargetProfileId())
            && !consumer.getBoundTargetProfileId().equals(release.getTargetProfileId())) {
            throw new ResponseStatusException(CONFLICT, "Consumer release binding does not belong to its target.");
        }
        return new ResolvedPublicConsumer(consumer, deployment, release);
    }

    private PlatformConsumerEntity requireManagedConsumer(String customerId, String consumerId) {
        PlatformCustomerEntity customer = requireCustomer(customerId);
        platformCustomerAccessService.requireCustomerManagementAccess(customer.getId());
        String normalizedConsumerId = normalizeConsumerId(consumerId);
        PlatformConsumerEntity consumer = consumerRepository.findByCustomerIdAndConsumerIdIgnoreCase(customer.getId(), normalizedConsumerId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Consumer not found: " + normalizedConsumerId));
        if (!customer.getId().equals(consumer.getCustomerId())) {
            throw new ResponseStatusException(NOT_FOUND, "Consumer not found: " + normalizedConsumerId);
        }
        return consumer;
    }

    private PlatformConsumerEntity requireBindingConsumer(String customerId, String consumerId) {
        String normalizedConsumerId = normalizeConsumerId(consumerId);
        return consumerRepository.findBindingForUpdate(customerId, normalizedConsumerId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Consumer not found: " + normalizedConsumerId));
    }

    private PlatformCustomerEntity requireCustomer(String customerId) {
        return customerRepository.findById(customerId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Customer not found: " + customerId));
    }

    private PlatformCustomerEntity requireActiveCustomer(String customerId) {
        PlatformCustomerEntity customer = requireCustomer(customerId);
        if (!ACTIVE.equalsIgnoreCase(customer.getStatus())) {
            throw new ResponseStatusException(BAD_REQUEST, "Customer is not active: " + customerId);
        }
        return customer;
    }

    private DeploymentEntity requireBindableDeployment(String customerId, String deploymentId) {
        DeploymentEntity deployment = deploymentRepository.findById(deploymentId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Deployment not found: " + deploymentId));
        if (!customerId.equals(deployment.getCustomerId())) {
            throw new ResponseStatusException(BAD_REQUEST, "Deployment does not belong to the selected customer.");
        }
        if (deployment.getArchivedAt() != null || "ARCHIVED".equalsIgnoreCase(deployment.getStatus())) {
            throw new ResponseStatusException(BAD_REQUEST, "Archived deployments cannot be bound to consumers.");
        }
        return deployment;
    }

    private PlatformConsumerSummary updateBindingInternal(PlatformConsumerEntity consumer,
                                                          String nextDeploymentId,
                                                          String nextReleaseId,
                                                          String requestedTargetProfileId,
                                                          String reason,
                                                          boolean requireVerifiedRelease,
                                                          Long expectedBindingRevision,
                                                          String operationKey,
                                                          boolean enforceWorkspaceGuard,
                                                          boolean enforceReviewedOfferBoundary) {
        return updateBindingInternal(consumer, nextDeploymentId, nextReleaseId, requestedTargetProfileId, reason,
            requireVerifiedRelease, expectedBindingRevision, operationKey, enforceWorkspaceGuard,
            enforceReviewedOfferBoundary, BindingProjection.SYNCHRONIZE_DRAFT);
    }

    private PlatformConsumerSummary updateBindingInternal(PlatformConsumerEntity consumer, String nextDeploymentId,
            String nextReleaseId, String requestedTargetProfileId, String reason, boolean requireVerifiedRelease,
            Long expectedBindingRevision, String operationKey, boolean enforceWorkspaceGuard,
            boolean enforceReviewedOfferBoundary, BindingProjection projection) {
        return updateBindingInternal(consumer, nextDeploymentId, nextReleaseId, requestedTargetProfileId, reason,
            requireVerifiedRelease, expectedBindingRevision, operationKey, enforceWorkspaceGuard,
            enforceReviewedOfferBoundary, projection, null);
    }

    private PlatformConsumerSummary updateBindingInternal(PlatformConsumerEntity consumer, String nextDeploymentId,
            String nextReleaseId, String requestedTargetProfileId, String reason, boolean requireVerifiedRelease,
            Long expectedBindingRevision, String operationKey, boolean enforceWorkspaceGuard,
            boolean enforceReviewedOfferBoundary, BindingProjection projection, FleetConsumerHandoff.Permit permit) {
        if (expectedBindingRevision == null || expectedBindingRevision < 0) {
            throw new ResponseStatusException(BAD_REQUEST, "expectedBindingRevision is required and must not be negative.");
        }
        if (!StringUtils.hasText(operationKey) || !operationKey.matches("[A-Za-z0-9._:-]{1,128}")) {
            throw new ResponseStatusException(BAD_REQUEST, "A bounded operationKey is required.");
        }
        String fingerprint = bindingFingerprint(nextDeploymentId, nextReleaseId, requestedTargetProfileId,
            reason, expectedBindingRevision);
        var previousOperation = bindingHistoryRepository.findByConsumerEntityIdAndOperationKey(consumer.getId(), operationKey);
        if (previousOperation.isPresent()) {
            if (!fingerprint.equals(previousOperation.get().getRequestFingerprint())) {
                throw new ResponseStatusException(CONFLICT, "operationKey was already used for a different binding command.");
            }
            try {
                return objectMapper.readValue(previousOperation.get().getResultJson(), PlatformConsumerSummary.class);
            } catch (Exception error) {
                throw new ResponseStatusException(CONFLICT, "Stored binding operation result requires reconciliation.");
            }
        }
        if (consumer.getBindingRevision() != expectedBindingRevision) {
            throw new ResponseStatusException(CONFLICT, "Consumer binding revision changed; read the current assignment before retrying.");
        }
        if (nextDeploymentId == null && (nextReleaseId != null || requestedTargetProfileId != null)) {
            throw new ResponseStatusException(BAD_REQUEST, "deploymentId is required when binding a release or target profile.");
        }

        DeploymentReleaseEntity release = null;
        String nextTargetProfileId = requestedTargetProfileId;
        if (nextDeploymentId != null) {
            var deployment = requireBindableDeployment(consumer.getCustomerId(), nextDeploymentId);
            if (nextReleaseId != null) {
                release = requireBindableRelease(nextDeploymentId, nextReleaseId, requestedTargetProfileId, requireVerifiedRelease);
                nextTargetProfileId = StringUtils.hasText(release.getTargetProfileId())
                    ? release.getTargetProfileId()
                    : requestedTargetProfileId;
            }
            if (deployment.getEnvironmentPolicy() == com.ai.fabric.platform.backend.deployment.model.DeploymentEnvironmentPolicy.STAGING_ONLY) {
                var target = nextTargetProfileId == null ? null : targetProfiles.findById(nextTargetProfileId)
                    .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Target profile not found."));
                com.ai.fabric.platform.backend.deployment.service.DeploymentEnvironmentPolicyGuard.requireAllowed(deployment, target);
            }
        }

        boolean changed = !sameBinding(consumer, nextDeploymentId, nextReleaseId, nextTargetProfileId);
        if (changed && nextDeploymentId != null && StringUtils.hasText(nextTargetProfileId)) {
            if (permit == null) targetMutations.requireAvailableForMutation(nextDeploymentId, nextTargetProfileId);
            else targetMutations.requireClaimedBinding(permit);
        }
        if (changed && nextDeploymentId != null && !StringUtils.hasText(nextTargetProfileId)) {
            requireUnscopedBindingAvailable(nextDeploymentId);
        }
        if (changed && enforceWorkspaceGuard) aiWorkspaceBindingGuard.validateRebind(consumer, nextDeploymentId, nextReleaseId);
        String previousDeploymentId = consumer.getBoundDeploymentId();
        String previousReleaseId = consumer.getBoundReleaseId();
        String previousTargetProfileId = consumer.getBoundTargetProfileId();
        long previousRevision = consumer.getBindingRevision();
        Instant now = Instant.now();
        if (changed) {
            consumer.setBoundDeploymentId(nextDeploymentId);
            consumer.setBoundReleaseId(nextReleaseId);
            consumer.setBoundTargetProfileId(nextTargetProfileId);
            consumer.setBindingRevision(previousRevision + 1);
            if (nextDeploymentId != null) consumer.setLastBoundAt(now);
            consumer.setUpdatedAt(now);
            consumerRepository.saveAndFlush(consumer);
        }
        PlatformConsumerSummary result = summarizeConsumer(consumer);
        PlatformConsumerBindingHistoryEntity history = recordBindingHistory(
            consumer,
            previousDeploymentId,
            nextDeploymentId,
            reason,
            now
        );
        history.setFromReleaseId(previousReleaseId);
        history.setToReleaseId(consumer.getBoundReleaseId());
        history.setFromTargetProfileId(previousTargetProfileId);
        history.setToTargetProfileId(consumer.getBoundTargetProfileId());
        history.setFromBindingRevision(previousRevision);
        history.setToBindingRevision(consumer.getBindingRevision());
        history.setOperationKey(operationKey);
        history.setRequestFingerprint(fingerprint);
        try {
            history.setResultJson(objectMapper.writeValueAsString(result));
        } catch (Exception error) {
            throw new IllegalStateException("Unable to persist binding command result.", error);
        }
        bindingHistoryRepository.saveAndFlush(history);

        if (changed && !java.util.Objects.equals(previousDeploymentId, nextDeploymentId)
            && projection == BindingProjection.SYNCHRONIZE_DRAFT) {
            aiWorkspaceSecurityProjection.synchronizeBindingChange(
                consumer.getId(), previousDeploymentId, nextDeploymentId);
        }

        platformAuditService.record(
            "CUSTOMER_CONSUMER_BINDING_UPDATED",
            "PLATFORM_CONSUMER",
            consumer.getConsumerId(),
            auditDetails(
                "customerId", consumer.getCustomerId(),
                "consumerId", consumer.getConsumerId(),
                "fromDeploymentId", previousDeploymentId,
                "toDeploymentId", nextDeploymentId,
                "toReleaseId", nextReleaseId,
                "toTargetProfileId", nextTargetProfileId,
                "fromReleaseId", previousReleaseId,
                "fromTargetProfileId", previousTargetProfileId,
                "fromBindingRevision", previousRevision,
                "toBindingRevision", consumer.getBindingRevision(),
                "operationKey", operationKey,
                "reason", reason
            )
        );
        return result;
    }

    private DeploymentReleaseEntity requireBindableRelease(String deploymentId,
                                                           String releaseId,
                                                           String requestedTargetProfileId,
                                                           boolean requireVerifiedRelease) {
        DeploymentReleaseEntity release = deploymentReleaseRepository.findById(releaseId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Release not found: " + releaseId));
        if (!deploymentId.equals(release.getDeploymentId())) {
            throw new ResponseStatusException(BAD_REQUEST, "Release does not belong to the selected deployment.");
        }
        if (StringUtils.hasText(requestedTargetProfileId)
            && StringUtils.hasText(release.getTargetProfileId())
            && !requestedTargetProfileId.equals(release.getTargetProfileId())) {
            throw new ResponseStatusException(BAD_REQUEST, "Release target profile does not match the requested target profile.");
        }
        if (requireVerifiedRelease
            && (!"APPLIED_VERIFIED".equalsIgnoreCase(release.getStatus())
                || !"PASSED".equalsIgnoreCase(release.getVerificationStatus()))) {
            throw new ResponseStatusException(CONFLICT, "Only verified releases can be bound to public consumers.");
        }
        return release;
    }

    private List<PlatformConsumerSummary> summarizeConsumers(List<PlatformConsumerEntity> consumers) {
        if (consumers == null || consumers.isEmpty()) {
            return List.of();
        }
        List<String> deploymentIds = consumers.stream()
            .map(PlatformConsumerEntity::getBoundDeploymentId)
            .filter(StringUtils::hasText)
            .map(String::trim)
            .distinct()
            .toList();
        List<String> releaseIds = consumers.stream()
            .map(PlatformConsumerEntity::getBoundReleaseId)
            .filter(StringUtils::hasText)
            .map(String::trim)
            .distinct()
            .toList();
        Map<String, DeploymentEntity> deploymentsById = deploymentIds.isEmpty()
            ? Collections.emptyMap()
            : deploymentRepository.findAllById(deploymentIds).stream()
                .collect(Collectors.toMap(DeploymentEntity::getId, deployment -> deployment, (left, right) -> left, LinkedHashMap::new));
        Map<String, DeploymentReleaseEntity> releasesById = releaseIds.isEmpty()
            ? Collections.emptyMap()
            : deploymentReleaseRepository.findAllById(releaseIds).stream()
                .collect(Collectors.toMap(DeploymentReleaseEntity::getId, release -> release, (left, right) -> left, LinkedHashMap::new));
        var targetIds = releasesById.values().stream().map(DeploymentReleaseEntity::getTargetProfileId)
            .filter(StringUtils::hasText).distinct().toList();
        Map<String, DeploymentTargetProfileEntity> profilesById = targetProfiles.findAllById(targetIds).stream()
            .collect(Collectors.toMap(DeploymentTargetProfileEntity::getId, profile -> profile));
        return consumers.stream()
            .map(consumer -> {
                DeploymentEntity deployment = deploymentsById.get(consumer.getBoundDeploymentId());
                DeploymentReleaseEntity release = releasesById.get(consumer.getBoundReleaseId());
                DeploymentTargetProfileEntity profile = release == null ? null : profilesById.get(release.getTargetProfileId());
                return new PlatformConsumerSummary(
                    consumer.getConsumerId(),
                    consumer.getCustomerId(),
                    consumer.getDisplayName(),
                    consumer.getDescription(),
                    consumer.getStatus(),
                    consumer.getBoundDeploymentId(),
                    deployment == null ? null : deployment.getName(),
                    release == null ? (deployment == null ? null : deployment.getEnvironmentName())
                        : profile == null ? null : profile.getEnvironmentName(),
                    deployment == null ? null : deployment.getStatus(),
                    consumer.getBoundReleaseId(),
                    release == null ? null : release.getStatus(),
                    StringUtils.hasText(consumer.getBoundTargetProfileId())
                        ? consumer.getBoundTargetProfileId()
                        : release == null ? null : release.getTargetProfileId(),
                    consumer.getLastBoundAt(),
                    consumer.getCreatedAt(),
                    consumer.getUpdatedAt(),
                    consumer.getBindingRevision()
                );
            })
            .toList();
    }

    private PlatformConsumerSummary summarizeConsumer(PlatformConsumerEntity consumer) {
        return summarizeConsumers(List.of(consumer)).stream().findFirst().orElseThrow();
    }

    private List<PlatformConsumerBindingHistorySummary> summarizeBindingHistory(List<PlatformConsumerBindingHistoryEntity> entries) {
        if (entries == null || entries.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> deploymentIds = new LinkedHashSet<>();
        entries.forEach(entry -> {
            if (StringUtils.hasText(entry.getFromDeploymentId())) {
                deploymentIds.add(entry.getFromDeploymentId().trim());
            }
            if (StringUtils.hasText(entry.getToDeploymentId())) {
                deploymentIds.add(entry.getToDeploymentId().trim());
            }
        });
        Map<String, DeploymentEntity> deploymentsById = deploymentIds.isEmpty()
            ? Collections.emptyMap()
            : deploymentRepository.findAllById(deploymentIds).stream()
                .collect(Collectors.toMap(DeploymentEntity::getId, deployment -> deployment, (left, right) -> left, LinkedHashMap::new));
        return entries.stream()
            .map(entry -> new PlatformConsumerBindingHistorySummary(
                entry.getConsumerId(),
                entry.getCustomerId(),
                entry.getFromDeploymentId(),
                deploymentName(deploymentsById.get(entry.getFromDeploymentId())),
                entry.getToDeploymentId(),
                deploymentName(deploymentsById.get(entry.getToDeploymentId())),
                entry.getReason(),
                entry.getActorId(),
                entry.getActorRole(),
                entry.getCreatedAt(),
                entry.getFromReleaseId(),
                entry.getToReleaseId(),
                entry.getFromTargetProfileId(),
                entry.getToTargetProfileId(),
                entry.getFromBindingRevision(),
                entry.getToBindingRevision(),
                entry.getOperationKey()
            ))
            .toList();
    }

    private PlatformConsumerBindingHistoryEntity recordBindingHistory(PlatformConsumerEntity consumer,
                                      String fromDeploymentId,
                                      String toDeploymentId,
                                      String reason,
                                      Instant createdAt) {
        PlatformPrincipal principal = PlatformSecurityContext.currentPrincipal();
        PlatformConsumerBindingHistoryEntity entry = new PlatformConsumerBindingHistoryEntity();
        entry.setId(generateId("cbh"));
        entry.setConsumerEntityId(consumer.getId());
        entry.setConsumerId(consumer.getConsumerId());
        entry.setCustomerId(consumer.getCustomerId());
        entry.setFromDeploymentId(fromDeploymentId);
        entry.setToDeploymentId(toDeploymentId);
        entry.setReason(reason);
        entry.setActorId(principal == null ? "system" : principal.actorId());
        entry.setActorRole(principal == null ? "SYSTEM" : principal.role().name());
        entry.setCreatedAt(createdAt);
        bindingHistoryRepository.save(entry);
        return entry;
    }

    private void requireUnscopedBindingAvailable(String deploymentId) {
        if (lifecycleClaims == null) return;
        deploymentRepository.findByIdForUpdate(deploymentId).orElseThrow();
        lifecycleClaims.requireDeploymentAvailable(deploymentId);
    }

    private String bindingFingerprint(String deploymentId, String releaseId, String targetId, String reason, long revision) {
        PlatformPrincipal principal = PlatformSecurityContext.currentPrincipal();
        try {
            String payload = objectMapper.writeValueAsString(java.util.Arrays.asList(
                deploymentId, releaseId, targetId, reason, revision,
                principal == null ? "system" : principal.actorId(),
                principal == null ? "SYSTEM" : principal.role().name()
            ));
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception error) {
            throw new IllegalStateException("Unable to fingerprint binding command.", error);
        }
    }

    private String deploymentName(DeploymentEntity deployment) {
        return deployment == null ? null : deployment.getName();
    }

    private boolean sameBinding(PlatformConsumerEntity consumer,
                                String deploymentId,
                                String releaseId,
                                String targetProfileId) {
        return sameOptionalId(consumer.getBoundDeploymentId(), deploymentId)
            && sameOptionalId(consumer.getBoundReleaseId(), releaseId)
            && sameOptionalId(consumer.getBoundTargetProfileId(), targetProfileId);
    }

    private boolean sameOptionalId(String left, String right) {
        String normalizedLeft = normalizeOptionalId(left);
        String normalizedRight = normalizeOptionalId(right);
        return normalizedLeft == null ? normalizedRight == null : normalizedLeft.equals(normalizedRight);
    }

    private String normalizeConsumerId(String consumerId) {
        if (!StringUtils.hasText(consumerId)) {
            throw new ResponseStatusException(BAD_REQUEST, "consumerId is required.");
        }
        String normalized = consumerId.trim().toLowerCase(Locale.ROOT);
        if (!normalized.matches("[a-z0-9][a-z0-9_-]{2,127}")) {
            throw new ResponseStatusException(
                BAD_REQUEST,
                "consumerId must be 3-128 characters and contain only lowercase letters, numbers, hyphen, or underscore."
            );
        }
        return normalized;
    }

    private String normalizeRequiredDisplayName(String displayName) {
        if (!StringUtils.hasText(displayName) || displayName.trim().length() < 2) {
            throw new ResponseStatusException(BAD_REQUEST, "Display name must be at least 2 characters.");
        }
        return displayName.trim();
    }

    private String normalizeDescription(String description) {
        return StringUtils.hasText(description) ? description.trim() : null;
    }

    private String normalizeStatus(String status) {
        if (!StringUtils.hasText(status)) {
            return ACTIVE;
        }
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        if (!ACTIVE.equals(normalized) && !DISABLED.equals(normalized)) {
            throw new ResponseStatusException(BAD_REQUEST, "Unsupported consumer status: " + status.trim());
        }
        return normalized;
    }

    private String normalizeOptionalId(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private Map<String, Object> auditDetails(Object... entries) {
        if (entries.length % 2 != 0) {
            throw new IllegalArgumentException("Audit details require key/value pairs.");
        }
        Map<String, Object> details = new LinkedHashMap<>();
        for (int index = 0; index < entries.length; index += 2) {
            Object key = entries[index];
            if (!(key instanceof String keyString) || !StringUtils.hasText(keyString)) {
                throw new IllegalArgumentException("Audit detail keys must be non-empty strings.");
            }
            details.put(keyString, entries[index + 1]);
        }
        return details;
    }

    private String generateId(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    public record ResolvedPublicConsumer(
        PlatformConsumerEntity consumer,
        DeploymentEntity deployment,
        DeploymentReleaseEntity release
    ) {
        public ResolvedPublicConsumer(PlatformConsumerEntity consumer, DeploymentEntity deployment) {
            this(consumer, deployment, null);
        }
    }
}
