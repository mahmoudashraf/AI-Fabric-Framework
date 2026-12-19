package com.ai.fabric.runtime.worker;

import ai.fabric.intent.action.*;
import com.ai.fabric.runtime.workflow.WorkflowAssistanceBundle;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
final class WorkerProposalContributor implements AIActionRegistryContributor {
    private final WorkflowAssistanceBundle bundle;

    WorkerProposalContributor(WorkflowAssistanceBundle bundle) { this.bundle = bundle; }

    public List<AIActionHandler> getHandlers() {
        return bundle.externalWorker() ? List.of(new Proposal()) : List.of();
    }

    private static final class Proposal implements AIActionHandler {
        public AIActionMetaData getActionMetadata() {
            var fields = new LinkedHashMap<String,AIActionParamSchema>();
            var required = Set.of("status","summary","evidenceRefs");
            for (String field : List.of("status","summary","finding","evidenceRefs")) {
                var schema = AIActionParamSchema.builder().name(field).required(required.contains(field));
                if (field.equals("evidenceRefs")) schema.type(AIActionParamType.ARRAY)
                    .items(AIActionParamSchema.builder().type(AIActionParamType.STRING).build());
                else schema.type(AIActionParamType.STRING);
                fields.put(field,schema.build());
            }
            return AIActionMetaData.builder().name("worker_record_proposal").displayName("Record review proposal")
                .description("Create a finding with status provisional, summary and observed evidenceRefs. For an existing finding use revised, withdrawn or rejected. Supply finding (e.g. F2) only to select among multiple findings. Nothing is published or accepted.")
                .category("worker-review").accessMode(ActionAccessMode.WRITE_ONLY).sideEffectLevel(ActionSideEffectLevel.MUTATING)
                .anonymousAllowed(false).confirmationRequired(false).groundingEligible(false).readActionResolutionEligible(false)
                .parameterSchemas(fields).requiredParameters(required).build();
        }
        public boolean requiresConfirmation() { return false; }
        public String getConfirmationMessage(Map<String,Object> parameters, ActionContext ctx) { return null; }
        public boolean validateActionAllowed(ActionContext ctx) {
            return WorkerRuntime.current() != null && ctx != null && ctx.isAuthenticated() && ctx.orchestrationContext() != null
                && ctx.orchestrationContext().getWorkflowExecution() != null
                && ctx.authContext().getGrantedScopes().contains("action:worker_record_proposal");
        }
        public ActionResult executeAction(Map<String,Object> params, ActionContext ctx) {
            if (!validateActionAllowed(ctx)) throw new SecurityException();
            try {
                return ActionResult.builder().success(true).data(ActionPayload.object(WorkerRuntime.current().propose(params,ctx))).build();
            } catch (WorkerEvents.ProposalRevisionConflict conflict) {
                return refused(conflict.getReason(),"Finding changed. Review the current findings before editing.");
            } catch (WorkerSession.FindingSelectionRequired missing) {
                return refused("WORKER_SELECT_FINDING","Select a listed finding to edit. Only provisional creates a new finding.");
            } catch (WorkerSession.AwaitingEvidence waiting) {
                return refused("WORKER_AWAITING_EVIDENCE","Use evidenceRefs from worker observations only. If none have arrived, return WAIT_EXTERNAL.");
            }
        }
        private ActionResult refused(String code, String guidance) {
            return ActionResult.builder().success(false).errorCode(code)
                .data(ActionPayload.object(Map.of("committed",false,"guidance",guidance))).build();
        }
        public Optional<Map<String,Object>> buildPostActionLlmFacts(ActionResult result, ActionContext ctx) {
            return result.getData() == null ? Optional.empty() : Optional.of(result.getData().toMap());
        }
        public ActionResult handleError(Exception failure, ActionContext ctx) {
            return ActionResult.builder().success(false).errorCode("WORKER_PROPOSAL_UNCONFIRMED").build();
        }
    }
}
