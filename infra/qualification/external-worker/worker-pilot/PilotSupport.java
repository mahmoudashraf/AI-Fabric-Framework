import ai.fabric.intent.orchestration.workflow.WorkflowCheckpointStore;
import com.ai.fabric.budget.ProviderBudgetLedger.Approval;
import com.ai.fabric.budget.ProviderBudgetLedger.Limits;
import com.ai.fabric.budget.ProviderBudgetLedger.Scope;
import com.ai.fabric.budget.openai.ReviewedOpenAiRateCard;
import com.ai.fabric.runtime.auth.*;
import com.ai.fabric.runtime.budget.RuntimeBudgetAllocation;
import com.ai.fabric.runtime.budget.RuntimeProviderBudgetAdminController;
import com.ai.fabric.runtime.config.RuntimeAuthProperties;
import com.ai.fabric.runtime.web.admin.RuntimeAdminScopeCatalog;
import com.ai.fabric.runtime.workflow.WorkflowAssistanceBundle;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import java.time.Instant;
import java.util.*;

/** Called only over private pipes by pilot.mjs. No HTTP, application boot or database access. */
public final class PilotSupport {
    static final String DEPLOYMENT = "dep-review-pilot", CUSTOMER = "cus-review-pilot", TENANT = "ten-review-pilot";
    static final String APP = "produs-backend", ISSUER = "review-pilot-private", AUDIENCE = DEPLOYMENT;
    static final int OUTPUT = 4096;
    static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules()
        .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    static RuntimeBudgetAllocation allocation(String target, String identity, Instant expiry, long tokens, long micros, String model) {
        String rates = switch (model) {
            case ReviewedOpenAiRateCard.CHAT_MODEL -> ReviewedOpenAiRateCard.REFERENCE;
            case ReviewedOpenAiRateCard.GPT_54_MINI_MODEL -> ReviewedOpenAiRateCard.GPT_54_MINI_REFERENCE;
            default -> throw new IllegalArgumentException("Unexpected pilot model");
        };
        var scope = new Scope(CUSTOMER, DEPLOYMENT, target, "qualification", identity, rates);
        var limits = new Limits(8, Math.min(1_000_000L, tokens), Math.min(4_500_000L, micros) * 1000L);
        long input = ReviewedOpenAiRateCard.chatInputBound(model);
        if (limits.totalTokens() < input + OUTPUT || limits.costNanoUsd() < ReviewedOpenAiRateCard.chat(model, input, OUTPUT).costNanoUsd())
            throw new IllegalArgumentException("Published limits cannot admit one bounded model call");
        var approval = new Approval("approval-review-pilot-v1", scope, limits, expiry);
        return new RuntimeBudgetAllocation(approval, RuntimeBudgetAllocation.fingerprint(approval));
    }

    static Map<String, Object> prepare(JsonNode input) {
        var bundle = new WorkflowAssistanceBundle(JSON, input.required("base64").textValue(), input.required("hash").textValue());
        if (!bundle.externalWorker() || !APP.equals(bundle.worker("repository-review").path("applicationSubject").textValue()))
            throw new IllegalArgumentException("Wrong pilot worker");
        var worker = bundle.worker("repository-review");
        var target = bundle.workerActionPins().elements().next().required("targetProfileId").textValue();
        var model = input.path("model").asText(ReviewedOpenAiRateCard.CHAT_MODEL);
        var allocation = allocation(target, input.required("credentialIdentity").textValue(),
            Instant.parse(input.required("expiresAt").textValue()), worker.get("maxTokens").longValue(), worker.get("maxCostMicros").longValue(),model);
        var profile = bundle.byId("repository-review");
        var scopes = new TreeSet<>(profile.requiredScopes());
        var expected = new TreeSet<String>();
        expected.add("specialist:" + profile.specialist());
        profile.allowedActions().forEach(action -> expected.add("action:" + action));
        if (!expected.equals(scopes)) throw new IllegalArgumentException("Unexpected pilot profile scope");
        return Map.of("allocation", allocation, "specialistId", profile.id(),
            "scopes", scopes, "maxElapsedSeconds", bundle.content().at("/goal/maxElapsedSeconds").asInt(),
            "tenant", TENANT, "issuer", ISSUER, "audience", AUDIENCE,
            "model", model, "maxOutput", OUTPUT);
    }

    static Map<String, String> headers(JsonNode input) {
        String operation = input.required("operation").textValue();
        var scopes = new TreeSet<String>();
        boolean admin = switch (operation) {
            case "overview" -> { scopes.add(RuntimeAdminScopeCatalog.RUNTIME_ADMIN_OVERVIEW); yield true; }
            case "activate" -> { scopes.add(RuntimeProviderBudgetAdminController.WRITE_SCOPE); yield true; }
            case "start" -> {
                var profile = prepare(input.required("plan"));
                for (Object scope : (Set<?>) profile.get("scopes")) scopes.add((String) scope);
                scopes.add("worker:start");
                yield false;
            }
            case "read", "input", "cancel" -> { scopes.add("worker:" + operation); yield false; }
            default -> throw new IllegalArgumentException("Unsupported operation");
        };
        var properties = new RuntimeAuthProperties();
        properties.getIngress().getPrivateAssertions().setSigningKey(input.required("signingKey").textValue());
        var signer = new RuntimePrivateAssertionService(properties);
        var caller = RuntimeAuthContext.builder().subjectId(admin ? "review-pilot-budget-admin" : APP)
            .subjectType(RuntimeAuthSubjectType.TRUSTED_BACKEND).callerType(RuntimeAuthCallerType.TRUSTED_BACKEND)
            .authMode(RuntimeAuthMode.PRIVATE_RUNTIME_BACKEND_MEDIATED)
            .deploymentId(DEPLOYMENT).customerId(CUSTOMER).tenantId(TENANT)
            .issuer(ISSUER).audiences(List.of(AUDIENCE)).grantedScopes(List.copyOf(scopes))
            .expiresAt(Instant.now().plusSeconds(operation.equals("start") ? 900 : 90)).build();
        String header = signer.tokenScheme() + " " + signer.issueAssertion(caller);
        var verified = signer.validateAssertionHeader(header);
        if (!caller.getSubjectId().equals(verified.getSubjectId()) || !scopes.equals(new TreeSet<>(verified.getGrantedScopes())))
            throw new IllegalStateException("Private assertion mismatch");
        return Map.of(signer.authorizationHeaderName(), header);
    }

    static Map<String,Object> check() throws Exception {
        // Offline wire round-trip, not a signed request, a database change or a readiness claim.
        var sample = allocation("isolated-target", "sha256:" + "0".repeat(64),
            Instant.parse("2030-01-01T00:00:00Z"), 10_000_000, 10_000_000,ReviewedOpenAiRateCard.CHAT_MODEL);
        if (!sample.equals(JSON.readValue(JSON.writeValueAsBytes(sample), RuntimeBudgetAllocation.class))
            || sample.approval().limits().costNanoUsd() != 4_500_000_000L) throw new IllegalStateException();
        String store = "inspect-current-wrapper";
        boolean blocked = false;
        for (int i = 1; i <= 16; i++) {
            try {
                var wrapper = Class.forName("com.ai.fabric.runtime.worker.WorkerSession$" + i, false,
                    PilotSupport.class.getClassLoader());
                if (!WorkflowCheckpointStore.class.isAssignableFrom(wrapper)) continue;
                blocked = wrapper.getMethod("externalGoal").getDeclaringClass() == WorkflowCheckpointStore.class;
                store = blocked
                    ? "BLOCKED: WorkerSession checkpoint wrapper inherits externalGoal=false" : "externalGoal override present";
                break;
            } catch (ClassNotFoundException notAnonymous) { break; }
        }
        return Map.of("allocationRoundTrip", true, "localCheckpointStore", store, "checkpointBlocked", blocked);
    }

    public static void main(String[] args) throws Exception {
        try {
            var input = JSON.readTree(System.in);
            Object result = switch (args[0]) {
                case "prepare" -> prepare(input);
                case "headers" -> headers(input);
                case "check" -> check();
                default -> throw new IllegalArgumentException();
            };
            JSON.writeValue(System.out, result);
        } catch (Exception ex) {
            System.err.println("Runtime helper rejected " + args[0] + " (" + ex.getClass().getSimpleName() + ")");
            System.exit(2);
        }
    }
}
