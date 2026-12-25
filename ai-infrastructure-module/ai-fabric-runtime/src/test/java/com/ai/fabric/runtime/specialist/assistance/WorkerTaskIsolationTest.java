package com.ai.fabric.runtime.specialist.assistance;

import ai.fabric.execution.specialist.SpecialistId;
import com.ai.fabric.runtime.tasks.ManagedTasksBundle;
import com.ai.fabric.runtime.workflow.WorkflowAssistanceBundle;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.assertj.core.api.ThrowableAssert;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class WorkerTaskIsolationTest {
    @Test void rejectsCrossBundleAccessBeforeManifestLoading() {
        var workflows = mock(WorkflowAssistanceBundle.class);
        when(workflows.externalWorker()).thenReturn(true);
        when(workflows.externalIds()).thenReturn(Set.of("manager"));
        when(workflows.byId("manager")).thenReturn(new WorkflowAssistanceBundle.Profile("manager", "Manager",
            SpecialistId.parse("worker-manager@1"), Set.of(), Set.of("progress", "dispatch", "worker_record_proposal"), List.of()));
        var tasks = mock(ManagedTasksBundle.class);
        var task = mock(ManagedTasksBundle.Task.class);
        when(tasks.enabled()).thenReturn(true);
        when(tasks.tasks()).thenReturn(List.of(task));
        when(task.specialistRef()).thenReturn("task-decide@1");
        var config = new SpecialistAssistanceConfiguration();
        var assistance = mock(SpecialistAssistanceBundle.class);
        var mapper = new ObjectMapper();
        ThrowableAssert.ThrowingCallable load = () -> config.publishedSpecialistManifestLoader(mapper, assistance, tasks, workflows);
        assertThatCode(load).doesNotThrowAnyException();
        when(task.readActions()).thenReturn(Set.of("progress"));
        assertThatThrownBy(load).hasMessageContaining("reserved commands");
        when(task.readActions()).thenReturn(Set.of());
        when(task.writeActions()).thenReturn(Set.of("dispatch"));
        assertThatThrownBy(load).hasMessageContaining("reserved commands");
        when(task.writeActions()).thenReturn(Set.of());
        when(task.requiredScopes()).thenReturn(Set.of("action:worker_record_proposal"));
        assertThatThrownBy(load).hasMessageContaining("reserved commands");
        when(task.requiredScopes()).thenReturn(Set.of());
        when(task.specialistRef()).thenReturn("worker-manager@1");
        assertThatThrownBy(load).hasMessageContaining("reserved commands");
    }
}
