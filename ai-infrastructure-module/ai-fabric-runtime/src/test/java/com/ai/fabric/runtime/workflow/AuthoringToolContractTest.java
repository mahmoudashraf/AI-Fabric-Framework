package com.ai.fabric.runtime.workflow;

import ai.fabric.intent.action.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuthoringToolContractTest {
    @Test void previewAndSaveUseTheSameExecutableContract() throws Exception {
        var bundle = mock(WorkflowAssistanceBundle.class);
        var client = mock(AuthoringPlatformClient.class);
        when(bundle.authoring()).thenReturn(true);
        when(client.enabled()).thenReturn(true);
        var mapper = new ObjectMapper();
        var actions = new AuthoringToolActionContributor(bundle, client, mapper).getHandlers().stream()
            .map(AIActionHandler::getActionMetadata).toList();
        var editors = actions.stream().filter(a -> a.getParameterSchemas().containsKey("changes")).toList();
        assertThat(editors).extracting(AIActionMetaData::getName)
            .containsExactlyInAnyOrder("authoring_check_candidate", "authoring_update_draft");
        var items = editors.getFirst().getParameterSchemas().get("changes").getItems();
        assertThat(items.getExample()).isEqualTo(Map.of("operation", "SET",
            "path", "/promptConfig/aiBehaviour/tone/presetId", "value", "warm"));
        for (var action : editors) {
            assertThat(action.getParameterSchemas().get("changes").getItems()).isEqualTo(items);
            for (var item : List.of(items.getExample(), Map.of("operation","REMOVE","path","/x"),
                    Map.of("operation","REMOVE_ITEM","path","/list","key","one"),
                    Map.of("operation","UPSERT","path","/list","key","one","value",Map.of("name","one")),
                    Map.of("operation","SET","path","/x","value",false))) {
                ActionParameterContractValidator.validateProvided(action, Map.of("changes", List.of(item)));
            }
            for (var item : List.of(Map.of("op","SET","path","/x","value","warm"),
                    Map.of("operation","SET","path","/x"), Map.of("operation","UPSERT","path","/list","value",Map.of()),
                    Map.of("operation","REMOVE_ITEM","path","/list"), Map.of("operation","CLEAR","path","/x"),
                    Map.of("operation","REMOVE"))) {
                assertThatThrownBy(() -> ActionParameterContractValidator.validateProvided(action, Map.of("changes", List.of(item))))
                    .isInstanceOf(ActionParameterContractValidator.ActionParameterContractException.class);
            }
        }
        verify(client, never()).call(any(), any(), any());
    }
}
