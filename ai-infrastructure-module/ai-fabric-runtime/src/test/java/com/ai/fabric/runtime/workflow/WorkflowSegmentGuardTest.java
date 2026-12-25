package com.ai.fabric.runtime.workflow;

import ai.fabric.intent.orchestration.OrchestrationResult;
import ai.fabric.intent.orchestration.control.OrchestrationControlException;
import ai.fabric.intent.orchestration.control.OrchestrationTurnGuard;
import ai.fabric.intent.orchestration.workflow.WorkflowBoundary;
import ai.fabric.intent.orchestration.workflow.WorkflowAllowance;
import static com.ai.fabric.runtime.workflow.WorkflowSegmentGuard.Strategy.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.time.*;
import java.util.EnumSet;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class WorkflowSegmentGuardTest {
    final Instant now = Instant.parse("2026-01-01T00:00:00Z");
    final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    final OrchestrationTurnGuard turn = mock(OrchestrationTurnGuard.class);
    final Runnable fence = mock(Runnable.class);
    final Runnable renew = mock(Runnable.class);

    @ParameterizedTest @EnumSource(WorkflowBoundary.class)
    void revokedIssuerBlocksEveryProtectedBoundary(WorkflowBoundary reason) {
        var guard = new WorkflowSegmentGuard(clock, now.plusSeconds(10), turn, fence, RENEWABLE, renew);
        doThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED)).when(renew).run();
        guard.verifyBoundary(WorkflowBoundary.ASSIGNMENT_PROFILE);
        var local = EnumSet.of(WorkflowBoundary.ASSIGNMENT_PROFILE, WorkflowBoundary.ASSIGNMENT_PENDING,
            WorkflowBoundary.ASSIGNMENT_RESULT, WorkflowBoundary.LOOP, WorkflowBoundary.CORRECTION,
            WorkflowBoundary.READ_ACCOUNTING, WorkflowBoundary.ACTION_PLAN, WorkflowBoundary.DISPATCH_PREPARATION);
        if (local.contains(reason)) {
            guard.verifyBoundary(reason);
            verify(fence, times(2)).run();
            verifyNoInteractions(renew);
        } else {
            assertThatThrownBy(() -> guard.verifyBoundary(reason)).isInstanceOf(OrchestrationControlException.class);
            assertThat(guard.failure()).isEqualTo("AUTHORING_REAUTHENTICATION_REQUIRED");
            assertThatThrownBy(guard::verifyCheckpoint).isInstanceOf(OrchestrationControlException.class);
            verify(renew).run();
        }
    }

    @Test void controlsAndDeadlineAreRecheckedAfterTheNetworkWait() {
        var cancelled = new AtomicBoolean();
        var guard = new WorkflowSegmentGuard(clock, now.plusSeconds(10), turn, () -> {
            if (cancelled.get()) throw new OrchestrationControlException("CANCEL", "Stopped");
        }, RENEWABLE, () -> cancelled.set(true));
        assertThatThrownBy(() -> guard.verifyBeforeAction(null, null)).isInstanceOf(OrchestrationControlException.class);
        verify(turn, never()).verifyBeforeAction(any(), any());
        var elapsed = mock(Clock.class);
        when(elapsed.instant()).thenReturn(now, now, now.plusSeconds(10));
        var expired = new WorkflowSegmentGuard(elapsed, now.plusSeconds(10), turn, fence, CONTINUOUS, renew);
        assertThatThrownBy(expired::verifyBeforeResultCommit).isInstanceOf(WorkflowAllowance.Stop.class);
        verify(turn, never()).verifyBeforeResultCommit();
    }

    @Test void delegatedHasNoNetworkAndCannotExtendPastClose() {
        var guard = new WorkflowSegmentGuard(clock, now.plusSeconds(10), turn, fence, DELEGATED, null);
        guard.verifyBoundary(WorkflowBoundary.MODEL);
        guard.verifyBeforeAction(null, null);
        guard.afterAction(null, null, null);
        var result = mock(OrchestrationResult.class);
        guard.verifyBeforeResultCommit(result);
        verify(turn).verifyBeforeAction(null, null);
        verify(turn).afterAction(null, null, null);
        verify(turn).verifyBeforeResultCommit(result);
        verify(fence, times(3)).run();
        guard.close();
        assertThatThrownBy(guard::verifyCheckpoint).isInstanceOf(OrchestrationControlException.class);
        assertThatThrownBy(() -> new WorkflowSegmentGuard(clock, now, turn, fence, RENEWABLE, null))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void compatibilityPolicyStillChecksAssignmentAndDoesNotReuseAuthority() {
        var guard = new WorkflowSegmentGuard(clock, now.plusSeconds(10), turn, fence, CONTINUOUS, renew);
        guard.verifyBoundary(WorkflowBoundary.ASSIGNMENT_PROFILE);
        guard.verifyBoundary(WorkflowBoundary.ASSIGNMENT_PROFILE);
        verify(renew, times(2)).run();
    }
}
