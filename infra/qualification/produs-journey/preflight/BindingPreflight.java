package com.ai.fabric.platform.backend.deployment.skills;

import com.ai.fabric.platform.backend.deployment.behavior.DeploymentBehaviorCatalogService;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.service.DeploymentAccessService;
import com.ai.fabric.platform.backend.deployment.service.TaskClientProperties.Binding;
import com.ai.fabric.platform.backend.deployment.skills.SkillPackageProperties.Review;
import com.ai.fabric.platform.backend.deployment.specialist.ExternalWorkerBinding;
import com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler;
import com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Local comparison only. Never starts Spring, resolves a credential or opens a connection. */
public final class BindingPreflight {
    private static final ObjectMapper JSON = new ObjectMapper()
        .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final Set<String> CODES = Set.of(
        "journey-next", "journey-experiment", "journey-interpret", "journey-plan", "journey-assess");

    public static void main(String[] args) {
        try {
            System.out.println(run(args));
        } catch (Exception failure) {
            // Jackson and compiler errors can quote submitted content. Report the check, never the input.
            System.err.println("Offline preflight failed: " + (failure instanceof Check
                ? failure.getMessage() : "invalid input or native Platform validation (" + failure.getClass().getSimpleName() + ")"));
            System.exit(1);
        }
    }

    private static final class Check extends IllegalArgumentException {
        Check(String message) { super(message); }
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new Check(message);
    }

    private static ObjectNode read(String file) throws IOException {
        return (ObjectNode) JSON.readTree(Path.of(file).toFile());
    }

    private static String text(JsonNode node, String field) {
        String value = node.path(field).textValue();
        require(value != null && !value.isBlank(), "missing " + field);
        return value;
    }

    public static ObjectNode run(String... args) throws IOException {
        if (args.length == 3 && args[0].equals("pins")) {
            var result = JSON.createObjectNode();
            var pins = result.putArray(SkillBindings.FIELD);
            for (var method : ProdusSkillPackage.read(Path.of(args[1]), args[2])) pins.add(method.pin().json());
            return result;
        }
        require(args.length >= 5 && args.length <= 8 && args[0].equals("check"),
            "pins AI-Skills CATALOG_SHA256 | check AI-Skills REVIEW BRAIN DRAFT [MANIFEST [CLIENT [OVERVIEW]]]");
        var registration = read(args[2]);
        text(registration, "sourceDirectory");
        // Inspect only the explicit local mirror, never a path taken from the registration.
        registration.put("sourceDirectory", Path.of(args[1]).toAbsolutePath().toString());
        var review = JSON.treeToValue(registration, Review.class);
        var brain = read(args[3]);
        var deployment = new DeploymentEntity();
        deployment.setId(text(brain, "id"));
        deployment.setTemplateId(text(brain, "templateId"));
        deployment.setCustomerId(text(brain.path("binding"), "customerId"));
        deployment.setTenantId(text(brain.path("binding"), "tenantId"));
        require(review.customerId().equals(deployment.getCustomerId()) && review.tenantId().equals(deployment.getTenantId()),
            "review customer/tenant mismatch");
        var draft = read(args[4]);
        require(deployment.getId().equals(text(draft, "deploymentId")), "draft Brain mismatch");
        var authored = draft.required("behaviorConfig");
        SkillBindings.validateDraft(authored);
        require(SkillBindings.pins(authored).size() == 2, "this rollout needs two managed task approvals");
        var codes = new HashSet<String>();
        for (var task : authored.at("/managedTasks/tasks")) {
            require(!task.has("specialistRef") && codes.add(text(task, "code")), "expected unique inline tasks");
        }
        require(codes.equals(CODES), "expected the five journey tasks only");
        var validation = new DeploymentBehaviorCatalogService(JSON).validate(authored, "CONVERSATIONAL");
        require(validation.valid(), "native behavior validation: " + validation.code());

        // Stand-in for admin access on this single in-memory object; actual admin rights are a separate gate.
        var access = new DeploymentAccessService(null, null, null, null) {
            @Override public DeploymentEntity requireDeploymentAdminAccess(DeploymentEntity value) {
                require(value == deployment, "unexpected Brain");
                return value;
            }
        };
        var catalog = new ReviewedSkillCatalog(null, access, new SkillPackageProperties(List.of(review)));
        var selection = catalog.resolve(deployment, authored);
        // Null authority: the native compiler cannot grant actions or retrieval to these tasks.
        var tasksCompiler = new ManagedTaskCompiler(JSON);
        var expected = selection.compileTasks(tasksCompiler, authored, null);
        String hash = expected.at("/managedTasks/contentHash").textValue();
        var external = ExternalWorkerBinding.profiles(authored);
        require(external.size() == 1 && "repository-review".equals(external.getFirst().path("id").textValue()),
            "wrong reviewer");
        var result = JSON.createObjectNode().put("offlineOnly", true).put("taskBundleHash", hash);
        result.putArray("externalSpecialists").add("repository-review");
        if (args.length == 5) return result;

        var manifest = read(args[5]);
        require(deployment.getId().equals(text(manifest, "deploymentId"))
            && deployment.getTemplateId().equals(text(manifest, "templateId")), "manifest Brain mismatch");
        var published = manifest.required("behaviorConfig");
        require(SkillBindings.authored(authored).equals(SkillBindings.authored(published))
            && SkillBindings.normalized(authored).equals(published.path(SkillBindings.FIELD)), "authored behavior drift");
        require(expected.get("managedTasks").equals(published.path("managedTasks")), "compiled task or hash drift");
        tasksCompiler.verifyCompiled(published.at("/managedTasks/compiled"), hash);
        var workflow = published.path("workflowAssistance");
        var compiler = new WorkflowAssistanceCompiler(JSON);
        String workflowHash = text(workflow, "contentHash");
        compiler.verifyCompiled(workflow.path("compiled"), workflowHash);
        var worker = external.getFirst().required("external");
        var actions = ExternalWorkerBinding.pins(worker, manifest.required("actionsConfig"));
        var matches = java.util.stream.StreamSupport.stream(workflow.at("/compiled/profiles").spliterator(), false).filter(profile ->
            external.getFirst().required("id").equals(profile.path("id")) && "EXTERNAL".equals(profile.path("execution").textValue())).toList();
        require(matches.size() == 1 && worker.equals(matches.getFirst().required("external")) && actions.equals(workflow.at("/compiled/workerActionPins"))
            && "BUSINESS_CHAT".equals(workflow.at("/compiled/entryPoint").textValue()), "worker binding drift");
        var provenance = manifest.required("compositionProvenance");
        var receipt = provenance.required(SkillBindings.RELEASE);
        catalog.verifyRelease(deployment, published, receipt);
        require(ProdusSkillPackage.digest(compiler.serialized(receipt)).equals(provenance.at("/sectionHashes/skills").textValue())
            && ProdusSkillPackage.digest(compiler.serialized(published)).equals(provenance.at("/sectionHashes/behavior").textValue()),
            "skill or behavior section hash drift");
        result.put("versionId", text(manifest, "versionId")).put("workflowBundleHash", workflowHash);
        if (args.length == 6) return result;

        var client = JSON.treeToValue(read(args[6]), Binding.class);
        require(client.deploymentId().equals(deployment.getId()) && client.customerId().equals(review.customerId())
            && client.tenantId().equals(review.tenantId())
            && client.targetProfileId().equals(actions.path(text(worker, "startAction")).path("targetProfileId").textValue()),
            "client scope mismatch");
        require(hash.equals(client.taskBundleHash()) && !client.subject().equals(text(worker, "applicationSubject"))
            && client.codes().size() == CODES.size() && CODES.equals(Set.copyOf(client.codes())), "client task hash, subject or code mismatch");
        String fingerprint = ProdusSkillPackage.digest(String.join("\n", "task-client.v1", client.subject(),
            client.issuer(), client.audience(), String.join(",", client.codes())));
        result.put("taskClientFingerprint", fingerprint);
        if (args.length == 7) return result;

        var overview = read(args[7]);
        var tasks = overview.path("managedTasks");
        require(fingerprint.equals(overview.path("taskClientFingerprint").textValue())
            && tasks.path("enabled").booleanValue() && tasks.path("ready").booleanValue()
            && tasks.path("requiresTaskPool").booleanValue() && ManagedTaskCompiler.CONTRACT.equals(tasks.path("contractVersion").textValue())
            && hash.equals(tasks.path("contentHash").textValue())
            && expected.at("/managedTasks/compiled/tasks").equals(tasks.path("tasks")), "runtime task/client drift");
        var actual = overview.path("workflowAssistance");
        require(actual.path("enabled").booleanValue() && actual.path("ready").booleanValue() && actual.path("workerBound").booleanValue()
            && "BUSINESS_CHAT".equals(actual.path("entryPoint").textValue())
            && actual.path("assignmentBound").booleanValue()
            && "BRAIN_CHAT_DATABASE".equals(actual.path("checkpointStore").textValue())
            && workflowHash.equals(actual.path("contentHash").textValue())
            && !actual.has("workerMethodMapDigest") && result.path("externalSpecialists").equals(actual.path("externalSpecialists")) && actual.path("teamBound").asBoolean(), "runtime specialist drift");
        return result.put("overviewMatched", true);
    }
}
