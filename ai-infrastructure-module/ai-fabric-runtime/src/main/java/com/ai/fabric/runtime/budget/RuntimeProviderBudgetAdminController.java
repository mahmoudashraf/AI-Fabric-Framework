package com.ai.fabric.runtime.budget;

import com.ai.fabric.budget.BudgetException;
import com.ai.fabric.budget.ProviderBudgetLedger.ValidityExtensionCommand;
import com.ai.fabric.budget.ProviderBudgetLedger.ValidityExtensionReceipt;
import com.ai.fabric.runtime.auth.RuntimeAuthCallerType;
import com.ai.fabric.runtime.auth.RuntimeAuthMode;
import com.ai.fabric.runtime.auth.RuntimeAuthSubjectType;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(RuntimeProviderBudgetAdminController.PATH)
@ConditionalOnProperty(prefix = "loomai.provider-budget", name = "enabled", havingValue = "true")
public final class RuntimeProviderBudgetAdminController {
    public static final String PATH = "/api/admin/provider-budget";
    public static final String WRITE_SCOPE = "runtime:admin:provider-budget:write";
    public static final String POLICY_SCOPE = "runtime:admin:provider-budget:spending-policy";
    private final RuntimeBudgetBindingService budgets;
    private final RuntimeBudgetAdminReadback administration;

    public RuntimeProviderBudgetAdminController(RuntimeBudgetBindingService budgets, RuntimeBudgetAdminReadback administration) {
        this.budgets = budgets; this.administration = administration;
    }

    @GetMapping
    public RuntimeBudgetAdminReadback.Readback read(HttpServletRequest request) { return administration.read(request); }

    @GetMapping("/spending-policy")
    public RuntimeSpendingPolicy.Status spendingPolicy(HttpServletRequest request) {
        administration.authorize(request, PATH + "/spending-policy",
            com.ai.fabric.runtime.web.admin.RuntimeAdminScopeCatalog.RUNTIME_ADMIN_OVERVIEW);
        return budgets.spendingPolicy();
    }

    @PostMapping("/spending-policy")
    public RuntimeSpendingPolicy.Status changeSpendingPolicy(HttpServletRequest request,
                                                            @RequestBody RuntimeSpendingPolicy.Change command) {
        var actor = administration.authorize(request, PATH + "/spending-policy", POLICY_SCOPE);
        if (actor.getSubjectType() != RuntimeAuthSubjectType.INTERNAL_PLATFORM_USER
            || actor.getAuthMode() != RuntimeAuthMode.PLATFORM_PROXY_SESSION
            || actor.getCallerType() != RuntimeAuthCallerType.PLATFORM_PROXY)
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN, "PLATFORM_OPERATOR_REQUIRED");
        return budgets.setSpendingPolicy(command, actor.getSubjectId());
    }

    @PostMapping("/initialize")
    public RuntimeBudgetBindingService.StoreReceipt initialize(HttpServletRequest request, @RequestBody RuntimeBudgetAllocation allocation) {
        administration.authorize(request, PATH + "/initialize", WRITE_SCOPE);
        return budgets.initialize(allocation);
    }

    @PostMapping("/activate")
    public RuntimeBudgetBindingService.StoreReceipt activate(HttpServletRequest request, @RequestBody RuntimeBudgetBindingService.Activation activation) {
        administration.authorize(request, PATH + "/activate", WRITE_SCOPE);
        return budgets.activate(activation);
    }

    @PostMapping("/validity-extensions")
    public ValidityExtensionReceipt extendValidity(HttpServletRequest request, @RequestBody ValidityExtensionCommand command) {
        administration.authorize(request, request.getRequestURI(), WRITE_SCOPE);
        return budgets.extendValidity(command);
    }

    @GetMapping("/task-pool")
    public com.ai.fabric.budget.ProviderBudgetLedger.TaskPool taskPool(HttpServletRequest request) {
        administration.authorize(request, PATH + "/task-pool",
            com.ai.fabric.runtime.web.admin.RuntimeAdminScopeCatalog.RUNTIME_ADMIN_OVERVIEW);
        return budgets.taskPool().orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(
            HttpStatus.NOT_FOUND, "RUNTIME_BUDGET_TASK_POOL_NOT_FUNDED"));
    }

    @PostMapping("/top-ups")
    public com.ai.fabric.budget.ProviderBudgetLedger.TopUpReceipt topUp(HttpServletRequest request,
        @RequestBody com.ai.fabric.budget.ProviderBudgetLedger.TopUpCommand command) {
        administration.authorize(request, request.getRequestURI(), WRITE_SCOPE);
        return budgets.topUp(command);
    }

    @GetMapping("/top-ups/{topUpId}")
    public com.ai.fabric.budget.ProviderBudgetLedger.TopUpReceipt readTopUp(HttpServletRequest request, @PathVariable String topUpId) {
        administration.authorize(request, request.getRequestURI(),
            com.ai.fabric.runtime.web.admin.RuntimeAdminScopeCatalog.RUNTIME_ADMIN_OVERVIEW);
        return budgets.readTopUp(topUpId).orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(
            HttpStatus.NOT_FOUND, "RUNTIME_BUDGET_TOP_UP_NOT_FOUND"));
    }

    @PostMapping("/pricing-amendments")
    public RuntimeBudgetPricingAmendment.Receipt amendPricing(HttpServletRequest request,
        @RequestBody RuntimeBudgetPricingAmendment.Command command) {
        administration.authorize(request, request.getRequestURI(), WRITE_SCOPE);
        return budgets.amendPricing(command);
    }

    @GetMapping("/pricing-amendments/{amendmentId}")
    public RuntimeBudgetPricingAmendment.Receipt readPricingAmendment(HttpServletRequest request, @PathVariable String amendmentId) {
        administration.authorize(request, request.getRequestURI(),
            com.ai.fabric.runtime.web.admin.RuntimeAdminScopeCatalog.RUNTIME_ADMIN_OVERVIEW);
        return budgets.pricingAmendment().filter(value -> value.amendmentId().equals(amendmentId))
            .orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND,
                "RUNTIME_BUDGET_PRICING_AMENDMENT_NOT_FOUND"));
    }

    @GetMapping("/validity-extensions/{extensionId}")
    public ValidityExtensionReceipt readValidityExtension(HttpServletRequest request, @PathVariable String extensionId) {
        administration.authorize(request, request.getRequestURI(),
            com.ai.fabric.runtime.web.admin.RuntimeAdminScopeCatalog.RUNTIME_ADMIN_OVERVIEW);
        return budgets.readValidityExtension(extensionId)
            .orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND, "RUNTIME_BUDGET_VALIDITY_EXTENSION_NOT_FOUND"));
    }

    @ExceptionHandler(RuntimeBudgetBindingException.class)
    public ResponseEntity<Map<String, String>> bindingFailure(RuntimeBudgetBindingException failure) {
        HttpStatus status = switch (failure.code()) {
            case ALLOCATION_SCOPE_MISMATCH -> HttpStatus.FORBIDDEN;
            case ALLOCATION_FINGERPRINT_MISMATCH -> HttpStatus.BAD_REQUEST;
            case STORAGE_UNAVAILABLE, DISABLED -> HttpStatus.SERVICE_UNAVAILABLE;
            default -> HttpStatus.CONFLICT;
        };
        return ResponseEntity.status(status).body(Map.of("code", "RUNTIME_BUDGET_" + failure.code().name()));
    }

    @ExceptionHandler(BudgetException.class)
    public ResponseEntity<Map<String, String>> ledgerFailure(BudgetException failure) {
        HttpStatus status = failure.code() == BudgetException.Code.STORAGE_UNAVAILABLE ? HttpStatus.SERVICE_UNAVAILABLE
            : failure.code() == BudgetException.Code.INVALID_REQUEST ? HttpStatus.BAD_REQUEST : HttpStatus.CONFLICT;
        return ResponseEntity.status(status).body(Map.of("code", "PROVIDER_BUDGET_" + failure.code().name()));
    }
}
