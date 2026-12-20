package com.ai.fabric.platform.backend.deployment.skills;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentRepository;
import com.ai.fabric.platform.backend.deployment.service.DeploymentAccessService;
import com.ai.fabric.platform.backend.deployment.skills.ProdusSkillPackage.Method;
import com.ai.fabric.platform.backend.deployment.skills.SkillBindings.Pin;
import com.ai.fabric.platform.backend.deployment.skills.SkillPackageProperties.Review;
import com.ai.fabric.platform.backend.deployment.specialist.ExternalWorkerBinding;
import com.ai.fabric.platform.backend.deployment.specialist.SpecialistAssistanceCompiler;
import com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import static com.ai.fabric.platform.backend.deployment.skills.SkillBindings.require;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;

/** Import once at startup, under operator control. Neither a draft nor an export can add an approval. */
@Service
public class ReviewedSkillCatalog {
    private final DeploymentRepository deployments;
    private final DeploymentAccessService access;
    private final Map<Scope, Map<Pin, Approved>> catalog;

    public ReviewedSkillCatalog(DeploymentRepository deployments, DeploymentAccessService access, SkillPackageProperties settings) {
        this.deployments = deployments;
        this.access = access;
        this.catalog = load(settings.reviews());
    }

    private static Map<Scope, Map<Pin, Approved>> load(List<Review> reviews) {
        var result = new HashMap<Scope, Map<Pin, Approved>>();
        var identities = new HashMap<String, Pin>();
        for (var review : reviews) {
            List<Method> methods;
            try {
                methods = ProdusSkillPackage.read(review.sourceDirectory(), review.catalogDigest());
            } catch (IllegalArgumentException invalid) {
                // Missing dependencies must block these selections, not startup or unrelated manual work.
                LoggerFactory.getLogger(ReviewedSkillCatalog.class).warn("Unavailable reviewed skill catalogue: {}", review.catalogDigest());
                continue;
            }
            var scope = new Scope(review.customerId(), review.tenantId());
            var available = result.computeIfAbsent(scope, ignored -> new HashMap<>());
            for (String name : review.approvedSkills()) {
                Method method = methods.stream().filter(item -> item.pin().name().equals(name)).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Unsupported skill approval."));
                Pin pin = method.pin();
                Pin previous = identities.putIfAbsent(name + "@" + pin.version(), pin);
                if (previous != null && !previous.equals(pin) || available.putIfAbsent(pin, new Approved(method, review)) != null) {
                    throw new IllegalArgumentException("Duplicate skill approval or conflicting immutable version.");
                }
            }
        }
        result.replaceAll((scope, entries) -> Map.copyOf(entries));
        return Map.copyOf(result);
    }

    public ArrayNode options(String deploymentId) {
        var options = JsonNodeFactory.instance.arrayNode();
        if (catalog.isEmpty()) return options;
        var deployment = deployment(deploymentId);
        if (!access.summarizeAccess(deployment).canAdmin() || !businessBrain(deployment)) return options;
        visible(deployment.getCustomerId(), deployment.getTenantId()).values().stream()
            .sorted(Comparator.comparing((Approved a) -> a.method().pin().name()).thenComparing(a -> a.method().pin().version()))
            .forEach(a -> {
                Method method = a.method();
                ObjectNode option = method.pin().json().put("publisher", a.review().publisher())
                    .put("description", method.description()).put("inputScope", method.scope())
                    .put("sizeBytes", method.rendered().getBytes(StandardCharsets.UTF_8).length);
                option.putArray("requiredCapabilities").add(method.pin().task()
                    ? ManagedTaskCompiler.CAPABILITY : ExternalWorkerBinding.CAPABILITY);
                options.add(option);
            });
        return options;
    }

    private DeploymentEntity deployment(String id) {
        return deployments.findById(id).orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Deployment not found."));
    }

    private boolean businessBrain(DeploymentEntity deployment) {
        return !"managed-configuration-assistant".equals(deployment.getTemplateId());
    }

    private Map<Pin, Approved> visible(String customerId, String tenantId) {
        return catalog.getOrDefault(new Scope(customerId, tenantId), Map.of());
    }

    /** All draft and publish paths, including trusted callers, recheck current Brain administration. */
    public Selection resolve(DeploymentEntity deployment, JsonNode behavior) {
        access.requireDeploymentAdminAccess(deployment);
        require(businessBrain(deployment), "Reviewed methods require a business Brain.");
        return lookup(deployment.getCustomerId(), deployment.getTenantId(), behavior);
    }

    public Selection resolve(String deploymentId, JsonNode behavior) {
        return resolve(deployment(deploymentId), behavior);
    }

    public void checkImport(String customerId, String tenantId, JsonNode behavior, JsonNode attribution) {
        SkillBindings.validateDraft(behavior);
        require(lookup(customerId, tenantId, behavior).attribution().equals(attribution),
            "Imported skill attribution does not match the approved destination package.");
    }

    private Selection lookup(String customerId, String tenantId, JsonNode behavior) {
        var allowed = visible(customerId, tenantId);
        var selected = new ArrayList<Approved>();
        for (Pin pin : SkillBindings.pins(behavior)) {
            Approved approved = allowed.get(pin);
            require(approved != null, "Skill missing, incompatible or not approved for this Brain: " + pin.target() + ".");
            selected.add(approved);
        }
        return new Selection(List.copyOf(selected));
    }

    /** Recheck approval without upgrading a pinned release or re-rendering its task/worker resources. */
    public void verifyRelease(String deploymentId, JsonNode behavior, JsonNode receipt) {
        verifyRelease(deployment(deploymentId), behavior, receipt);
    }

    public void verifyRelease(DeploymentEntity deployment, JsonNode behavior, JsonNode receipt) {
        require(businessBrain(deployment), "Reviewed methods require a business Brain.");
        var expected = lookup(deployment.getCustomerId(), deployment.getTenantId(), behavior).receipt(behavior);
        if (!expected.equals(receipt)) throw new ResponseStatusException(CONFLICT,
            "The published skill map, approval or compiled resource hashes no longer match.");
    }

    private record Scope(String customerId, String tenantId) {}
    private record Approved(Method method, Review review) {}

    public static final class Selection {
        public static final Selection EMPTY = new Selection(List.of());
        private final List<Approved> selected;

        private Selection(List<Approved> selected) {
            this.selected = selected;
        }

        public Map<String, String> taskOverlays() {
            var overlays = new HashMap<String, String>();
            for (Approved item : selected) {
                var pin = item.method().pin();
                if (pin.task()) overlays.put(pin.target(), "\n\n" + item.method().rendered());
            }
            return Map.copyOf(overlays);
        }

        public ObjectNode compileTasks(ManagedTaskCompiler compiler, JsonNode behavior, SpecialistAssistanceCompiler.Authority authority) {
            var overlays = taskOverlays();
            if (overlays.isEmpty()) return compiler.compileBehavior(behavior, authority);
            compiler.validateConfiguration(behavior);
            ObjectNode input = behavior.deepCopy();
            for (JsonNode task : input.at("/managedTasks/tasks")) {
                String overlay = overlays.get(task.path("code").textValue());
                if (overlay == null) continue;
                String effective = task.get("instructions").textValue() + overlay;
                ((ObjectNode) task).put("instructions", effective);
            }
            ObjectNode result = compiler.compileBehavior(input, authority);
            ((ObjectNode) result.get("managedTasks")).set("tasks", behavior.at("/managedTasks/tasks").deepCopy());
            return result;
        }

        public ArrayNode attribution() {
            var output = JsonNodeFactory.instance.arrayNode();
            for (var item : selected) {
                var review = item.review();
                var entry = item.method().pin().json().put("publisher", review.publisher()).put("license", review.license())
                    .put("sourceRevision", review.revision()).put("catalogDigest", review.catalogDigest());
                output.add(entry);
            }
            return output;
        }

        public ObjectNode receipt(JsonNode compiled) {
            var receipt = JsonNodeFactory.instance.objectNode().put("formatVersion", 1);
            var bindings = attribution();
            for (int i = 0; i < selected.size(); i++) {
                var item = selected.get(i);
                Method method = item.method();
                var entry = (ObjectNode) bindings.get(i);
                entry.put("scope", method.scope()).put("approval", "APPROVED").put("approvedBy", item.review().approvedBy())
                    .put("evaluation", item.review().evaluation()).put("renderedDigest", ProdusSkillPackage.digest(method.rendered()));
                entry.putArray("references");
                if (method.pin().task()) {
                    entry.put("contract", "journey.v1").put("profile", "task-" + method.pin().target() + "@1")
                        .put("inputSchemaDigest", ProdusSkillPackage.INPUT)
                        .put("outputSchemaDigest", ProdusSkillPackage.OUTPUT.get(method.pin().target()));
                    entry.putArray("requiredCapabilities").add(ManagedTaskCompiler.CAPABILITY);
                } else {
                    entry.put("contract", "SOURCE_REVIEW");
                    entry.putArray("requiredCapabilities").add(ExternalWorkerBinding.CAPABILITY);
                }
            }
            receipt.set("bindings", bindings);
            receipt.set("workerMethods", SkillBindings.workerMethods(compiled));
            receipt.put("workerMethodMapDigest", SkillBindings.workerDigest(compiled));
            receipt.put("taskBundleHash", compiled.at("/managedTasks/contentHash").asText(""));
            receipt.put("workflowBundleHash", compiled.at("/workflowAssistance/contentHash").asText(""));
            return receipt;
        }
    }
}
