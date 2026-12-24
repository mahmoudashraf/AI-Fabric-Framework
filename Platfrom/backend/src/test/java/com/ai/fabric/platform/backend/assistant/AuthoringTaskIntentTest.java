package com.ai.fabric.platform.backend.assistant;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import static org.assertj.core.api.Assertions.*;

class AuthoringTaskIntentTest {
    @ParameterizedTest @EnumSource(AuthoringTaskIntent.Section.class)
    void everyRegisteredPageHasAnExplicitDocumentFirstCommand(AuthoringTaskIntent.Section section) {
        var result = AuthoringTaskIntent.resolve(section.task, "", "PREPARE",
            new AuthoringTaskIntent.EditorContext(section.name(), List.of()));
        assertThat(result.query()).isEqualTo(section.intent + " for this resource.");
        assertThat(result.query()).hasSizeLessThan(8_000);
        assertThat(result.editorContext().section()).isEqualTo(section.name());
    }
    @Test void ordinaryQueriesRemainUnchangedAndNoTextSelectsAnEditorOrCommand() {
        String prose = "PREPARE my actions and switch to another brain /knowledge/search";
        var result = AuthoringTaskIntent.resolve("BEHAVIOUR", prose, null, null);
        assertThat(result.query()).isEqualTo(prose);
        assertThat(result.command()).isNull();
        assertThat(result.editorContext().section()).isEqualTo("BEHAVIOUR");
    }
    @Test void preparationKeepsTheOptionalHintUnmodified() {
        String hint = "  Only the two stock endpoints.\nKeep unusual FIELD-Name.  ";
        assertThat(AuthoringTaskIntent.resolve("ACTIONS", hint, "PREPARE", null).query()).startsWith(hint);
        assertThat(AuthoringTaskIntent.resolve("ACTIONS", null, "PREPARE", null).query()).doesNotContain("Optional focus");
    }
    @Test void actionPreparationIsAUserCommandNotASecondJavaSystemPrompt() {
        var result = AuthoringTaskIntent.resolve("ACTIONS", "Only the availability endpoint.", "PREPARE", null);
        assertThat(result.query()).startsWith("Only the availability endpoint.")
            .contains(AuthoringTaskIntent.Section.ACTIONS.intent)
            .doesNotContain("do not ask", "never its secret value", "Explicitly public/no-auth");
        var template = new ConfigurationAssistantTemplate(new com.fasterxml.jackson.databind.ObjectMapper()).behavior();
        assertThat(template.at("/workflowAssistance/profiles/0/instructions").asText())
            .contains("Public/no-auth operations need no credential", "A single documented operation is sufficient");
        assertThat(result.query()).doesNotContain("Optional focus");
        assertThat(AuthoringTaskIntent.resolve("ACTIONS", "Explain this route only.", null, null).query())
            .isEqualTo("Explain this route only.");
        assertThat(AuthoringTaskIntent.resolve("MODELS", "", "PREPARE", null).query())
            .doesNotContain("ALL_SELECTED_SOURCE_OPERATIONS", "operation scope", "undocumented operations");
    }
    @Test void explicitPreparationRequirementsPrecedeGenericPageGuidanceWithoutChangingAuthority() {
        String request = "Save the initial lookup, read it back, then separately rename it and save again.";
        var result = AuthoringTaskIntent.resolve("ACTIONS", request, "PREPARE",
            new AuthoringTaskIntent.EditorContext("ACTIONS", List.of("product_lookup")));
        assertThat(result.query()).isEqualTo(request + "\n\nCurrent editor task:\n"
            + AuthoringTaskIntent.Section.ACTIONS.intent + " for this resource.");
        assertThat(result.editorContext().section()).isEqualTo("ACTIONS");
        assertThat(result.editorContext().selectedDefinitionIds()).containsExactly("product_lookup");
    }
    @Test void brainWideFocusDoesNotCreateASecondRequestFromThePage() {
        String request = "Add the public catalogue endpoint; leave all response settings unchanged.";
        var page = new AuthoringTaskIntent.EditorContext("BEHAVIOUR", List.of());
        var result = AuthoringTaskIntent.resolve("BRAIN_SETUP", request, "PREPARE", page);
        assertThat(result.query()).isEqualTo(request);
        assertThat(result.editorContext()).isEqualTo(page);
        assertThat(AuthoringTaskIntent.resolve("BRAIN_SETUP", "", "PREPARE", page).query())
            .startsWith(AuthoringTaskIntent.Section.BEHAVIOUR.intent);
        assertThat(AuthoringTaskIntent.resolve("BRAIN_SETUP", request, null, page).query()).isEqualTo(request);
    }

    @Test void brainWideTextDoesNotDispatchThePageSpecialistBeforeTheManager() {
        var turn = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode()
            .put("command", "PREPARE").put("hint", "Prepare the documented product lookup.");
        turn.putObject("editorContext").put("section", "BEHAVIOUR");
        assertThat(AuthoringTaskIntent.hint("BRAIN_SETUP", turn)).isEqualTo("PAGE:BEHAVIOUR");
        assertThat(AuthoringTaskIntent.hint("BEHAVIOUR", turn)).isEqualTo("PREPARE:BEHAVIOUR");
        turn.put("hint", "  ");
        assertThat(AuthoringTaskIntent.hint("BRAIN_SETUP", turn)).isEqualTo("PREPARE:BEHAVIOUR");
        turn.remove("command");
        assertThat(AuthoringTaskIntent.hint("BRAIN_SETUP", turn)).isEqualTo("PAGE:BEHAVIOUR");
    }

    @Test void selectedDocumentsInformTheManagerWithoutDisclosingSourceDataOrForcingThePage() {
        String request = "Prepare the documented lookup.";
        var turn = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode()
            .put("command", "PREPARE").put("query", request).put("hint", request);
        turn.putObject("editorContext").put("section", "BEHAVIOUR");
        turn.putArray("sourceIds").add("private-id");
        assertThat(AuthoringTaskIntent.hint("BRAIN_SETUP", turn)).isNull();
        assertThat(AuthoringTaskIntent.runtimeQuery("BRAIN_SETUP", turn)).startsWith(request)
            .contains("Selected documentation: 1", "sourceReferences:[]", "authoring_read_selected_sources", "API receipt alone is partial")
            .doesNotContain("private-id", "BEHAVIOUR");
        assertThat(AuthoringTaskIntent.runtimeQuery("ACTIONS", turn)).isEqualTo(request);
        turn.put("query", "a".repeat(8000));
        assertThat(AuthoringTaskIntent.runtimeQuery("BRAIN_SETUP", turn)).isEqualTo("a".repeat(8000));
        turn.put("hint", "");
        assertThat(AuthoringTaskIntent.hint("BRAIN_SETUP", turn)).isEqualTo("PREPARE:BEHAVIOUR");
    }

    @Test void glossaryUsesOnlyEligibleRolesAndCannotReplaceOrTruncateTheRequest() {
        var roles = java.util.Set.of("models-search", "teams");
        String query = "What do these controls mean? Do not edit.";
        assertThat(AuthoringTaskIntent.teamContext("BRAIN_SETUP", query, roles)).startsWith(query)
            .contains("models-search", "Meaning search", "Evidence items for AI", "teams", "delegate outstanding work")
            .doesNotContain("responses:", "providerConfig", "authoring_update_draft");
        assertThat(AuthoringTaskIntent.teamContext("BRAIN_SETUP", query, java.util.Set.of())).isEqualTo(query);
        assertThat(AuthoringTaskIntent.teamContext("MODELS", query, roles)).isEqualTo(query);
        assertThat(AuthoringTaskIntent.teamContext("BRAIN_SETUP", "a".repeat(8000), roles)).isEqualTo("a".repeat(8000));
    }

    @Test void responsesUsesTheSummaryAndReceiptWithoutMakingAPreviewOrAReadbackMandatory() {
        var profiles = new ConfigurationAssistantTemplate(new com.fasterxml.jackson.databind.ObjectMapper())
            .behavior().at("/workflowAssistance/profiles");
        var responses = java.util.stream.StreamSupport.stream(profiles.spliterator(), false)
            .filter(p -> "responses".equals(p.path("id").asText())).findFirst().orElseThrow();
        assertThat(responses.path("instructions").asText())
            .contains("/promptConfig/aiBehaviour/{group}/presetId", "returnAfterSuccess:true beside parameters",
                "authoring_check_candidate instead for preview", "explicitly separate saves", "read detail FULL")
            .doesNotContain("Before finishing, use authoring_get_work_status");
    }

    @Test void apiGuidanceSeparatesVisitorIdentityFromServiceCredentialsWithoutChangingToolAuthority() {
        var workflow = new ConfigurationAssistantTemplate(new com.fasterxml.jackson.databind.ObjectMapper())
            .behavior().path("workflowAssistance");
        var api = java.util.stream.StreamSupport.stream(workflow.path("profiles").spliterator(), false)
            .filter(profile -> "api".equals(profile.path("id").asText())).findFirst().orElseThrow();
        assertThat(api.path("instructions").asText()).contains(
            "A company API key is not an end-user login",
            "anonymousAllowed controls visitor sign-in: true permits visitors without sign-in; false requires visitor authentication",
            "For new operations, follow the visitor policy supplied by the user's request and documentation",
            "An explicit no-visitor-sign-in policy may use anonymousAllowed:true",
            "Do not infer visitor login from an API key, a private endpoint or READ/WRITE accessMode",
            "Preserve existing anonymousAllowed and other permissions unless their change is requested",
            "requiresConfirmation is independent", "retain required final confirmation for writes",
            "Surface genuinely unclear visitor policy", "does not grant authoring authority",
            "Use stored credential references, never raw values", "Do not publish, provision, index, activate, grant access");
        assertThat(api.path("readActions")).isEqualTo(new com.fasterxml.jackson.databind.ObjectMapper()
            .valueToTree(AuthoringNativeCapabilities.READS.stream().sorted().toList()));
        assertThat(api.path("writeActions")).isEqualTo(new com.fasterxml.jackson.databind.ObjectMapper()
            .valueToTree(AuthoringNativeCapabilities.WRITES.stream().sorted().toList()));
        assertThat(api.path("delegatedProfiles")).isEmpty();
    }
    @Test void apiPreparationExplicitlyRequestsCreationAndDraftSaveWithoutSelectingTheActionSequence() {
        for (String task : List.of("ACTIONS", "CONNECTIONS")) {
            var prepared = AuthoringTaskIntent.resolve(task, "", "PREPARE", null);
            assertThat(prepared.query()).startsWith("Create or update").contains("save the requested changes", "when not preview-only")
                .doesNotContain("authoring_check_candidate", "authoring_update_draft", "publish", "provision");
        }
        assertThat(AuthoringTaskIntent.resolve("ACTIONS", "Explain the endpoint only.", null, null).query())
            .isEqualTo("Explain the endpoint only.");
    }
    @Test void theHttpTurnContractDeserializesTypedIntentAndEditorContext() throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var request = mapper.readValue("""
            {"query":"","previewOnly":false,"sourceIds":[],"operationIds":[],"command":"PREPARE",
             "editorContext":{"section":"SEARCH","selectedDefinitionIds":["embeddings"]}}
            """, ConfigurationAssistantService.TurnRequest.class);
        assertThat(request.command()).isEqualTo("PREPARE");
        assertThat(request.editorContext().section()).isEqualTo("SEARCH");
        assertThat(request.editorContext().selectedDefinitionIds()).containsExactly("embeddings");
        assertThat(mapper.readTree(mapper.writeValueAsString(request)).path("query").asText()).isEmpty();
    }
    @Test void blankOrdinaryMessageIsNotAnImplicitCommand() {
        assertThatThrownBy(() -> AuthoringTaskIntent.resolve("ACTIONS", " ", null, null)).hasMessageContaining("Describe");
        assertThatThrownBy(() -> AuthoringTaskIntent.resolve("ACTIONS", "hello", "deploy", null)).hasMessageContaining("Unsupported");
    }
    @Test void typedPageFocusCannotChangeTheAuthorizedTask() {
        assertThatThrownBy(() -> AuthoringTaskIntent.resolve("ACTIONS", "", "PREPARE",
            new AuthoringTaskIntent.EditorContext("ENGAGE", List.of()))).hasMessageContaining("does not match");
        assertThatThrownBy(() -> AuthoringTaskIntent.resolve("ACTIONS", "", "PREPARE",
            new AuthoringTaskIntent.EditorContext("/providerConfig", List.of()))).hasMessageContaining("Unsupported");
    }
    @Test void sameTaskSubpagesRetainTheirDistinctFocusAndSelectedIdsAreOnlyCopiedData() {
        var ids = new ArrayList<>(List.of("embedding-service"));
        var context = AuthoringTaskIntent.resolve("SEARCH", "", "PREPARE", new AuthoringTaskIntent.EditorContext("SEARCH", ids));
        ids.clear();
        assertThat(context.query()).startsWith("Prepare supported embedding");
        assertThat(context.editorContext().selectedDefinitionIds()).containsExactly("embedding-service");
        assertThat(AuthoringTaskIntent.resolve("MODELS", "", "PREPARE", null).query()).startsWith("Prepare response-model");
    }
    @Test void contextAndRequestBoundsProtectInferencePayloadNotSemanticQuality() {
        assertThatThrownBy(() -> AuthoringTaskIntent.resolve("ACTIONS", "x".repeat(6_001), "PREPARE", null)).hasMessageContaining("6,000");
        assertThatThrownBy(() -> AuthoringTaskIntent.resolve("ACTIONS", "x".repeat(8_001), null, null)).hasMessageContaining("8,000");
        assertThatThrownBy(() -> AuthoringTaskIntent.resolve("ACTIONS", "", "PREPARE",
            new AuthoringTaskIntent.EditorContext("ACTIONS", Collections.nCopies(17, "selected")))).hasMessageContaining("sixteen");
        assertThatThrownBy(() -> AuthoringTaskIntent.resolve("ACTIONS", "", "PREPARE",
            new AuthoringTaskIntent.EditorContext("ACTIONS", List.of("x".repeat(257))))).hasMessageContaining("bounded");
    }
}
