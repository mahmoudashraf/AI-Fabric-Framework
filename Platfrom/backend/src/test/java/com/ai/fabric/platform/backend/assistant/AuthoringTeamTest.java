package com.ai.fabric.platform.backend.assistant;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class AuthoringTeamTest {
    final ObjectMapper mapper = new ObjectMapper();
    final List<String> all = List.of("/promptConfig", "/providerConfig", "/behaviorConfig/executionExtensions",
        "/actionsConfig", "/routingConfig");

    @Test void refreshOnlyWhenReviewHasOvertakenItsOwnRunningTurn() {
        var session = mapper.createObjectNode().put("status", "RUNNING").put("activeTurnId", "current");
        assertThat(ConfigurationAssistantService.needsReviewRefresh(session)).isFalse();
        var goal = session.putObject("goal").put("turnId", "previous").put("state", "COMPLETE").put("reviewedByManager", true);
        assertThat(ConfigurationAssistantService.needsReviewRefresh(session)).isFalse();
        goal.put("turnId", "current");
        assertThat(ConfigurationAssistantService.needsReviewRefresh(session)).isTrue();
        goal.put("reviewedByManager", false);
        assertThat(ConfigurationAssistantService.needsReviewRefresh(session)).isFalse();
        goal.put("reviewedByManager", true).put("state", "WAITING_FOR_INPUT");
        assertThat(ConfigurationAssistantService.needsReviewRefresh(session)).isFalse();
        goal.put("state", "COMPLETE");
        session.put("status", "IDLE").putNull("activeTurnId");
        assertThat(ConfigurationAssistantService.needsReviewRefresh(session)).isFalse();
    }

    @Test void taskAndAuthenticatedAssignmentHaveToAgree() throws Exception {
        var binding = mapper.readTree("{\"assignments\":{\"api\":[\"authoring_update_draft\"]}}");
        var api = new AuthoringDraftOperations.Caller("s","t","d","r","authoring_update_draft",false,
            null,0,0,0,"api","t:step:1","t:step:2");
        AuthoringTeam.verify(api, binding, "ACTIONS", "t");
        assertThatThrownBy(() -> AuthoringTeam.verify(api, binding, "MODELS", "t")).hasMessageContaining("ASSIGNMENT_DENIED");
        assertThatThrownBy(() -> AuthoringTeam.verify(api, binding, "ACTIONS", "other")).hasMessageContaining("ASSIGNMENT_DENIED");
        var absent = new AuthoringDraftOperations.Caller("s","t","d","r","authoring_update_draft");
        assertThatThrownBy(() -> AuthoringTeam.verify(absent, binding, "BRAIN_SETUP", "t")).hasMessageContaining("ASSIGNMENT_DENIED");
        assertThat(AuthoringTeam.paths("guide","DEPLOYMENT_DRAFT", all)).isEmpty();
        assertThat(AuthoringTeam.paths("responses","DEPLOYMENT_DRAFT", all)).containsExactly("/promptConfig","/providerConfig/conversationalAutonomy");
        assertThat(AuthoringTeam.paths("data","DEPLOYMENT_DRAFT", all)).isEmpty();
    }

    @Test void providerAndExtensionChangesCannotCrossTeamBoundary() throws Exception {
        var before = mapper.readTree("""
            {"providerConfig":{"conversationalAutonomy":{"enabled":true}},
             "behaviorConfig":{"executionExtensions":["HUMAN_REVIEW"]}}
            """);
        var altered = before.deepCopy();
        ((ObjectNode)altered.at("/providerConfig/conversationalAutonomy")).put("enabled",false);
        assertThatThrownBy(() -> AuthoringTeam.verifyChanges("models-search",before,altered)).hasMessageContaining("DENIED");
        var after = before.deepCopy();
        ((ObjectNode)after.path("behaviorConfig")).putArray("executionExtensions").add("SPECIALIST_ASSISTANCE");
        assertThatThrownBy(() -> AuthoringTeam.verifyChanges("teams",before,after)).hasMessageContaining("DENIED");
        ((ObjectNode)after.path("behaviorConfig")).withArray("executionExtensions").add("HUMAN_REVIEW");
        AuthoringTeam.verifyChanges("teams",before,after);
    }

    ObjectNode view(String profile, List<String> areas, String detail) throws Exception {
        ObjectNode result = (ObjectNode)mapper.readTree("""
            {"configuration":{"actionsConfig":{"actions":[{"name":"get","params":["PARAMETER_DETAIL"]}]},"routingConfig":{"actions":{"get":{}}},
              "promptConfig":{"privatePrompt":"NOT_FOR_API","aiBehaviour":{"answerLength":{"presetId":"brief","instructions":"NOT_IN_SUMMARY"}}},
              "providerConfig":{"llmModel":"NOT_FOR_RESPONSES"}},
             "contracts":{"aiBehaviourProfiles":{"groups":[]},"secretReferences":["KEY_REFERENCE"],"specialistContract":"UNRELATED"}}
            """);
        AuthoringTeam.context(mapper,profile,"DEPLOYMENT_DRAFT","BRAIN_SETUP",
            new AuthoringDraftOperations.ContextRead(null,null,areas,detail),result,
            AuthoringTeam.paths(profile,"DEPLOYMENT_DRAFT",all));
        return result;
    }
    @Test void areasOnlyNarrowAndNeverSelectOtherSpecialistData() throws Exception {
        var both = view("api",null,null);
        assertThat(both.path("configuration")).hasSize(2);
        assertThat(both.toString()).doesNotContain("PARAMETER_DETAIL");
        assertThat(view("api",List.of("actions"),"FULL").toString()).contains("PARAMETER_DETAIL");
        assertThat(both.toString()).doesNotContain("NOT_FOR_API","UNRELATED","NOT_FOR_RESPONSES");
        assertThat(view("api",List.of("actions"),null).at("/configuration/routingConfig").isMissingNode()).isTrue();
        assertThat(view("api",List.of("actions","connections"),null).path("configuration")).isEqualTo(both.path("configuration"));
        assertThatThrownBy(() -> view("api",List.of("responses"),"FULL")).isInstanceOf(AuthoringContractException.class);
        assertThatThrownBy(() -> view("api",List.of(),null)).isInstanceOf(AuthoringContractException.class);
        assertThatThrownBy(() -> view("api",List.of("unknown"),null)).isInstanceOf(AuthoringContractException.class);
    }
    @Test void continuingSpecialistCanRecognizeATopicSwitchWithoutLoadedTeamSettings() throws Exception {
        var models = view("models-search", null, null);
        assertThat(models.path("assignmentScope").asText()).contains("HAND_BACK", "Not specialist teams");
        assertThat(models.at("/configuration/behaviorConfig").isMissingNode()).isTrue();
        assertThat(models.at("/contracts/managerInstructionTargets").isMissingNode()).isTrue();
        assertThatThrownBy(() -> view("models-search", List.of("teams"), null))
            .isInstanceOf(AuthoringContractException.class).hasMessageContaining("HAND_BACK");
    }

    @Test void missingInternalNameSuggestsASeparateAuthorizedListReadWithoutWidening() throws Exception {
        for (boolean match : List.of(true, false)) {
            var result = mapper.createObjectNode().put("configurationSelection", "SELECTED_DEFINITIONS");
            var list = result.putObject("configuration").putObject("actionsConfig").putArray("actions");
            if (match) list.addObject().put("name", "lookup");
            var read = new AuthoringDraftOperations.ContextRead(List.of("lookup"), null, List.of("actions"), "FULL");
            AuthoringTeam.context(mapper, "api", "DEPLOYMENT_DRAFT", "BRAIN_SETUP", read, result, all);
            var evidence = result.path("outcomeView");
            assertThat(evidence.path("lookup").asText()).isEqualTo(match ? "MATCHED" : "NO_EXACT_MATCH");
            assertThat(evidence.has("newHttpOperation")).isFalse();
            assertThat(evidence.has("nextRead")).isEqualTo(!match);
            assertThat(evidence.has("labelChange")).isEqualTo(match);
            assertThat(result.at("/configuration/actionsConfig/actions")).hasSize(match ? 1 : 0);
            assertThat(result.at("/configuration/routingConfig").isMissingNode()).isTrue();
        }
    }

    @Test void renameContractSurvivesSummaryAndFullReadsWithoutLeakingActionDetails() throws Exception {
        for (String detail : List.of("SUMMARY", "FULL")) {
            var context = view("api", List.of("actions"), detail);
            var evidence = context.path("outcomeView");
            var change = evidence.path("labelChange");
            assertThat(change).isEqualTo(context.at("/contracts/actionFieldChangeExample"));
            assertThat(change.path("operation").asText()).isEqualTo("UPSERT");
            assertThat(change.path("path").asText()).isEqualTo("/actionsConfig/actions");
            assertThat(change.path("key").asText()).isEqualTo(change.at("/value/name").asText());
            assertThat(change.path("value")).hasSize(2);
            assertThat(evidence.path("labelEdit").asText()).contains("actionNames", "array index");
            assertThat(evidence.toString()).doesNotContain("PARAMETER_DETAIL", "KEY_REFERENCE", "NOT_FOR_API");
            assertThat(view("api", List.of("connections"), detail).at("/outcomeView/labelChange").isMissingNode()).isTrue();
        }
        assertThat(view("responses", null, null).at("/outcomeView/labelChange").isMissingNode()).isTrue();
    }

    @Test void apiMemoryCarriesTheJointContractButNotDefinitionsOrOutsideAreas() throws Exception {
        var both = view("api", null, null).path("outcomeView");
        assertThat(both.path("newHttpOperation").asText()).contains("UPSERT /actionsConfig/actions", "SET /routingConfig/actions/",
            "anonymousAllowed", "requiresConfirmation", "url", "validation");
        assertThat(both.toString()).doesNotContain("PARAMETER_DETAIL", "KEY_REFERENCE", "NOT_FOR_API");
        assertThat(mapper.writeValueAsBytes(both).length).isLessThan(1600);
        var filtered = view("api", List.of("actions"), "FULL").path("outcomeView");
        assertThat(filtered.path("areas")).isEqualTo(mapper.readTree("[\"actions\"]"));
        assertThat(filtered.has("newHttpOperation")).isFalse();
        assertThat(view("responses", null, null).path("outcomeView").has("newHttpOperation")).isFalse();
    }

    @Test void liveResponseRequestIsNotReusedAcrossRevisionsOrProfiles() throws Exception {
        var turn = mapper.createObjectNode().put("query", "Original generated task").put("hint", "Just change tone");
        var responses = view("responses", null, null);
        AuthoringTeam.responseRequest(responses, turn, false);
        assertThat(responses.path("currentUserRequest").asText()).isEqualTo("Just change tone");
        var revised = view("responses", null, null);
        AuthoringTeam.responseRequest(revised, turn, true);
        assertThat(revised.has("currentUserRequest")).isFalse();
        var api = view("api", null, null);
        AuthoringTeam.responseRequest(api, turn, false);
        assertThat(api.has("currentUserRequest")).isFalse();
        var limited = mapper.createObjectNode();
        limited.set("configuration", responses.path("configuration"));
        AuthoringTeam.context(mapper, "responses", "DEPLOYMENT_DRAFT", "BRAIN_SETUP", null, limited,
            List.of("/providerConfig/conversationalAutonomy"));
        assertThat(limited.at("/outcomeView/currentState").isMissingNode()).isTrue();
    }

    @Test void managerReceiptsNameTheirLimitedScopeWithoutReadingSiblingConfiguration() throws Exception {
        var diff = mapper.readTree("[{\"path\":\"/actionsConfig/actions\",\"after\":\"HIDDEN\"}]");
        var api = AuthoringTeam.outcome(mapper, "api", "SAVED_DRAFT", view("responses", null, "FULL"), diff);
        assertThat(api.path("receiptScope").asText()).contains("API definitions", "No response");
        assertThat(api.path("requestCoverage").asText()).contains("Other requested areas");
        assertThat(api.toString()).doesNotContain("NOT_IN_SUMMARY", "HIDDEN", "presetId");
        assertThat(api.at("/fields/0").asText()).isEqualTo("/actionsConfig/actions");
        assertThat(AuthoringTeam.outcome(mapper, "api", "OBSERVED", api, null).has("receiptScope")).isFalse();
    }

    @Test void managerSeesActualPresetChangesNotInstructionsOrUnchangedValues() throws Exception {
        var snapshot = view("responses", null, "FULL").path("configuration");
        ObjectNode saved = snapshot.deepCopy();
        saved.withObject("/promptConfig/aiBehaviour/answerBreadth").put("presetId", "advisory");
        var before = snapshot.deepCopy();
        ((ObjectNode) before).withObject("/promptConfig/aiBehaviour/answerBreadth").put("presetId", "grounded");
        var evidence = AuthoringTeam.outcome(mapper, "responses", "SAVED_DRAFT", saved, null);
        AuthoringTeam.responseTransitions(evidence, before, saved);
        assertThat(evidence.at("/preservedPresets/answerLength").asText()).isEqualTo("brief");
        assertThat(evidence.path("otherPromptsUnchanged").asBoolean()).isTrue();
        assertThat(evidence.has("review")).isFalse();
        assertThat(evidence.path("changedPresets")).isEqualTo(mapper.readTree("""
            {"answerBreadth":{"from":"grounded","to":"advisory"}}
            """));
        assertThat(evidence.toString()).doesNotContain("NOT_IN_SUMMARY", "NOT_FOR_API");
        var api = AuthoringTeam.outcome(mapper, "api", "SAVED_DRAFT", saved, null);
        saved.withObject("/promptConfig").put("privatePrompt", "Different text");
        saved.withObject("/promptConfig/aiBehaviour/answerLength").put("instructions", "Different wording");
        AuthoringTeam.responseTransitions(evidence, before, saved);
        assertThat(evidence.path("otherPromptsUnchanged").asBoolean()).isFalse();
        assertThat(evidence.path("preservedPresets").has("answerLength")).isFalse();
        assertThat(evidence.toString()).doesNotContain("Different text", "Different wording");
        AuthoringTeam.responseTransitions(api, before, saved);
        assertThat(api.has("changedPresets")).isFalse();
    }

    @Test void aNewUnknownPromptOptionIsNotASaveButExistingExtensionsCanBeRestored() throws Exception {
        var before = view("responses", null, "FULL").path("configuration");
        ObjectNode changed = before.deepCopy();
        var prompts = changed.withObject("/promptConfig");
        prompts.put("responseGenerationMaxTokensDeep", 4096).put("smartSuggestionsEnabled", true);
        AuthoringTeam.verifyChanges("responses", before, changed);
        prompts.put("outputTokenLimit", 1024);
        assertThatThrownBy(() -> AuthoringTeam.verifyChanges("responses", before, changed))
            .isInstanceOf(AuthoringContractException.class).hasMessageContaining("HAND_BACK").hasMessageContaining("models-search");
        prompts.remove("outputTokenLimit");
        prompts.remove("privatePrompt");
        AuthoringTeam.verifyChanges("responses", changed, before, true);
        assertThat(view("responses", null, null).at("/outcomeView/modelBoundary").asText())
            .contains("HAND_BACK").doesNotContain("/providerConfig/");
        assertThat(view("responses", null, "FULL").at("/contracts/supportedPromptFields").toString())
            .contains("responseGenerationMaxTokensDeep").doesNotContain("outputTokenLimit");
    }

    @Test void generationLimitUsesTheProviderContractAndOnlyProvesAnActualFieldChange() throws Exception {
        for (var field : List.of("openaiMaxTokens", "generationMaxTokens")) {
            var result = mapper.createObjectNode();
            var config = result.putObject("configuration");
            config.putObject("providerConfig").put("openaiMaxTokens", 2048).put(field, 1024)
                .put("otherModelSetting", "PRIVATE");
            AuthoringTeam.context(mapper, "models-search", "DEPLOYMENT_DRAFT", "BRAIN_SETUP", null, result, all);
            assertThat(result.at("/outcomeView/generationLimit").asText()).contains("/providerConfig/" + field);
            var diff = mapper.createArrayNode();
            assertThat(AuthoringTeam.outcome(mapper, "models-search", "SAVED_DRAFT", config, diff)
                .has("generationOutputLimit")).isFalse();
            diff.addObject().put("path", "/providerConfig/" + field);
            var receipt = AuthoringTeam.outcome(mapper, "models-search", "SAVED_DRAFT", config, diff);
            assertThat(receipt.path("generationOutputLimit").asInt()).isEqualTo(1024);
            assertThat(receipt.toString()).doesNotContain("PRIVATE");
        }
    }

    @Test void onlyARepeatedEffectiveNoOpWithinThisSpecialistIsRefused() throws Exception {
        var receipts = mapper.readTree("""
            [{"profile":"models-search","action":"authoring_update_draft","status":"EXECUTED","parameterFingerprint":"same"}]
            """);
        var saved = mapper.createObjectNode().put("maxResults", 4);
        assertThatThrownBy(() -> AuthoringTeam.checkRepeatedSave("models-search", receipts, "same", saved, saved.deepCopy()))
            .isInstanceOf(AuthoringContractException.class).hasMessageContaining("already saved");
        AuthoringTeam.checkRepeatedSave("models-search", receipts, "same", saved.deepCopy().put("maxResults", 6), saved);
        AuthoringTeam.checkRepeatedSave("models-search", receipts, "other", saved, saved);
        AuthoringTeam.checkRepeatedSave("responses", receipts, "same", saved, saved);
        AuthoringTeam.checkRepeatedSave("models-search", mapper.createArrayNode(), "same", saved, saved);
    }

    @Test void managerCanVerifySearchValuesWithoutProviderSecretsOrModelSettings() throws Exception {
        var draft = mapper.readTree("""
            {"providerConfig":{"openaiMaxTokens":1234,"knowledgeRetrieval":{
              "maxResults":4,"maxCandidates":12,"vectorCandidates":12,"mode":"DENSE",
              "lexicalCandidates":"PRIVATE","reranking":{"enabled":false,"other":"PRIVATE"}}}}
            """);
        var diff = mapper.readTree("[{\"path\":\"/providerConfig/knowledgeRetrieval/maxResults\"}]");
        var receipt = AuthoringTeam.outcome(mapper, "models-search", "SAVED_DRAFT", draft, diff);
        assertThat(receipt.path("savedSearchSettings")).isEqualTo(mapper.readTree("""
            {"maxResults":4,"maxCandidates":12,"vectorCandidates":12,"mode":"DENSE","rerankingEnabled":false}
            """));
        assertThat(receipt.toString()).doesNotContain("PRIVATE", "1234");
        assertThat(AuthoringTeam.outcome(mapper, "responses", "SAVED_DRAFT", draft, diff)
            .has("savedSearchSettings")).isFalse();
        assertThat(AuthoringTeam.outcome(mapper, "models-search", "CHECKED_NOT_SAVED", draft, diff)
            .has("savedSearchSettings")).isFalse();
    }

    @Test void compactStateSurvivesWithoutUnrelatedContent() throws Exception {
        var compact = view("responses",null,null);
        assertThat(compact.at("/outcomeView/currentState/answerLength/presetId").asText()).isEqualTo("brief");
        assertThat(compact.toString()).doesNotContain("NOT_IN_SUMMARY","KEY_REFERENCE","NOT_FOR_RESPONSES","UNRELATED");
        assertThat(view("responses",null,"FULL").toString()).contains("NOT_IN_SUMMARY").doesNotContain("NOT_FOR_RESPONSES");
    }
}
