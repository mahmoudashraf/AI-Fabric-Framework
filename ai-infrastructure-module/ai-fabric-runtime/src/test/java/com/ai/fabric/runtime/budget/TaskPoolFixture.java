package com.ai.fabric.runtime.budget;

import com.ai.fabric.budget.ProviderBudgetLedger.ChatReceipt;
import java.util.UUID;
import static org.mockito.Mockito.*;

/** Keep the selection of the task-only pool internal to the budget package. */
public final class TaskPoolFixture {
    private TaskPoolFixture() {}

    public static void allow(RuntimeBudgetBindingService budgets, String code) {
        when(budgets.recordVerifiedTaskIngress(any(), eq(code), eq(true)))
            .thenReturn(new ChatReceipt(UUID.randomUUID(), 1, true));
    }

    public static void verifyStart(RuntimeBudgetBindingService budgets, String code) {
        verify(budgets).recordVerifiedTaskIngress(any(), eq(code), eq(true));
    }
}
