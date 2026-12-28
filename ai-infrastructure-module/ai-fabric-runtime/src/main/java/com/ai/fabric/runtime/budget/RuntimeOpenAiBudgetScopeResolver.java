package com.ai.fabric.runtime.budget;

import com.ai.fabric.budget.openai.OpenAiBudgetScopeResolver;
import com.ai.fabric.budget.openai.OpenAiBudgetException;
import com.ai.fabric.budget.openai.ReviewedOpenAiRateCard;
import java.util.Objects;

/** Deployment-scoped native transport binding, including background embeddings; no request/thread authority. */
public final class RuntimeOpenAiBudgetScopeResolver implements OpenAiBudgetScopeResolver {
    private final RuntimeBudgetBindingService budgets;

    public RuntimeOpenAiBudgetScopeResolver(RuntimeBudgetBindingService budgets) {
        this.budgets = Objects.requireNonNull(budgets);
    }

    @Override
    public Binding requireBinding(String credentialIdentity) {
        var expected = budgets.approval();
        if (!expected.scope().credentialIdentity().equals(credentialIdentity)) {
            throw new OpenAiBudgetException(OpenAiBudgetException.Code.CREDENTIAL_SCOPE_MISMATCH);
        }
        if (!ReviewedOpenAiRateCard.isReviewedReference(expected.scope().rateCardReference())) {
            throw new OpenAiBudgetException(OpenAiBudgetException.Code.RATE_CARD_MISMATCH);
        }
        return new Binding(expected.id(), expected.scope());
    }

    @Override public Binding requireBinding(String credentialIdentity, String model) {
        return priced(requireBinding(credentialIdentity), model);
    }

    private Binding priced(Binding original, String model) {
        if (!ReviewedOpenAiRateCard.ASTRA_MODEL.equals(model)) return original;
        var amendment = budgets.pricingAmendment().orElseThrow(() ->
            new OpenAiBudgetException(OpenAiBudgetException.Code.RATE_CARD_MISMATCH));
        return new Binding(original.approvalId(), original.scope(), amendment.additionalRateCardReference(), amendment.amendmentId());
    }

    @Override public Binding requireTrackedBinding(String identity, String model,
        com.ai.fabric.budget.ProviderBudgetLedger.TrackedTurn trackedTurn) {
        var approval = budgets.requireTrackedTurn(trackedTurn, null, null);
        if (!approval.scope().credentialIdentity().equals(identity))
            throw new OpenAiBudgetException(OpenAiBudgetException.Code.CREDENTIAL_SCOPE_MISMATCH);
        if (!ReviewedOpenAiRateCard.isReviewedReference(approval.scope().rateCardReference()))
            throw new OpenAiBudgetException(OpenAiBudgetException.Code.RATE_CARD_MISMATCH);
        return priced(new Binding(approval.id(), approval.scope()), model);
    }
}
