package cc.mcstory.lmcore.internal.runtime;

import cc.mcstory.lmcore.api.ActionRequest;
import cc.mcstory.lmcore.api.ActionResult;
import cc.mcstory.lmcore.api.ActionService;
import cc.mcstory.lmcore.api.ActionStep;
import cc.mcstory.lmcore.api.ActionStepResult;
import cc.mcstory.lmcore.api.EconomyResult;
import cc.mcstory.lmcore.api.EconomyService;
import cc.mcstory.lmcore.api.ExpressionContext;
import cc.mcstory.lmcore.api.ExpressionResult;
import cc.mcstory.lmcore.api.ExpressionService;
import cc.mcstory.lmcore.api.ItemGiveResult;
import cc.mcstory.lmcore.api.ItemResolveResult;
import cc.mcstory.lmcore.api.ItemService;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.logging.Logger;

public final class DefaultActionService implements ActionService {
    private final ExpressionService expressions;
    private final EconomyService economy;
    private final ItemService items;
    private final Logger logger;
    private volatile boolean logFailure = true;

    public DefaultActionService(ExpressionService expressions,
                                EconomyService economy,
                                ItemService items,
                                boolean logFailure) {
        this(expressions, economy, items, null, logFailure);
    }

    public DefaultActionService(ExpressionService expressions,
                                EconomyService economy,
                                ItemService items,
                                Logger logger,
                                boolean logFailure) {
        this.expressions = expressions;
        this.economy = economy;
        this.items = items;
        this.logger = logger;
        this.logFailure = logFailure;
    }

    public void configure(boolean logFailure) {
        this.logFailure = logFailure;
    }

    @Override
    public ActionResult validate(ExpressionContext context, ActionRequest request) {
        return run(context, request, false);
    }

    @Override
    public ActionResult execute(ExpressionContext context, ActionRequest request) {
        ActionResult validation = validate(context, request);
        if (!validation.isSuccess()) {
            logFailure(validation);
            return validation;
        }
        ActionResult result = executeValidated(context == null ? ExpressionContext.empty() : context, request);
        if (!result.isSuccess()) {
            logFailure(result);
        }
        return result;
    }

    @Override
    public String statusMessage() {
        return "enabled, log-failure=" + logFailure;
    }

    private ActionResult run(ExpressionContext context, ActionRequest request, boolean execute) {
        ExpressionContext current = context == null ? ExpressionContext.empty() : context;
        if (request == null) {
            return ActionResult.failure("", "action request is null", Collections.<ActionStepResult>emptyList());
        }
        if (request.getSource().trim().isEmpty() || request.getReason().trim().isEmpty() || request.getTraceId().trim().isEmpty()) {
            return ActionResult.failure(request.originalInput(), "source, reason and traceId are required", Collections.<ActionStepResult>emptyList());
        }
        List<ActionStepResult> steps = new ArrayList<ActionStepResult>();
        for (ActionStep step : request.getSteps()) {
            ActionStepResult result = execute ? executeStep(current, request, step) : validateStep(current, step);
            steps.add(result);
            if (!result.isSuccess()) {
                return ActionResult.failure(request.originalInput(), result.getMessage(), steps);
            }
        }
        return ActionResult.success(request.originalInput(), steps);
    }

    private ActionResult executeValidated(ExpressionContext context, ActionRequest request) {
        List<ActionStepResult> steps = new ArrayList<ActionStepResult>();
        List<Refund> refunds = new ArrayList<Refund>();
        for (ActionStep step : request.getSteps()) {
            ActionStepResult result = executeStep(context, request, step);
            steps.add(result);
            if (result.isSuccess() && step.getType() == ActionStep.Type.ECONOMY_WITHDRAW) {
                refunds.add(new Refund(step, result.getValue()));
            }
            if (!result.isSuccess()) {
                refundWithdrawals(context, request, refunds, steps);
                return ActionResult.failure(request.originalInput(), result.getMessage(), steps);
            }
        }
        return ActionResult.success(request.originalInput(), steps);
    }

    private ActionStepResult validateStep(ExpressionContext context, ActionStep step) {
        if (step == null) {
            return ActionStepResult.failure("", "action step is null");
        }
        if (step.getType() == ActionStep.Type.ECONOMY_WITHDRAW || step.getType() == ActionStep.Type.ECONOMY_DEPOSIT) {
            return validateEconomyStep(context, step);
        }
        if (step.getType() == ActionStep.Type.ITEM_GIVE) {
            return validateItemStep(context, step);
        }
        return ActionStepResult.failure(step.originalInput(), "unknown action step");
    }

    private ActionStepResult executeStep(ExpressionContext context, ActionRequest request, ActionStep step) {
        if (step.getType() == ActionStep.Type.ECONOMY_WITHDRAW || step.getType() == ActionStep.Type.ECONOMY_DEPOSIT) {
            return executeEconomyStep(context, request, step);
        }
        if (step.getType() == ActionStep.Type.ITEM_GIVE) {
            return executeItemStep(context, step);
        }
        return ActionStepResult.failure(step.originalInput(), "unknown action step");
    }

    private ActionStepResult validateEconomyStep(ExpressionContext context, ActionStep step) {
        if (context.getPlayerId() == null) {
            return ActionStepResult.failure(step.originalInput(), "player id is required");
        }
        if (economy == null || !economy.isAvailable(step.getCurrency())) {
            return ActionStepResult.failure(step.originalInput(), "currency is not available: " + step.getCurrency().key());
        }
        ExpressionResult amountResult = amount(context, step);
        if (!amountResult.isSuccess()) {
            return ActionStepResult.failure(step.originalInput(), amountResult.getMessage());
        }
        double amount;
        try {
            amount = parseAmount(amountResult.getValue());
        } catch (IllegalArgumentException exception) {
            return ActionStepResult.failure(step.originalInput(), exception.getMessage());
        }
        if (amount <= 0.0D) {
            return ActionStepResult.failure(step.originalInput(), "amount must be positive");
        }
        if (step.getType() == ActionStep.Type.ECONOMY_WITHDRAW) {
            boolean has = context.getPlayer() != null
                    ? economy.has(context.getPlayer(), step.getCurrency(), amount)
                    : economy.has(context.getPlayerId(), step.getCurrency(), amount);
            if (!has) {
                return ActionStepResult.failure(step.originalInput(), "insufficient balance");
            }
        }
        return ActionStepResult.success(step.originalInput(), amountResult.getValue());
    }

    private ActionStepResult executeEconomyStep(ExpressionContext context, ActionRequest request, ActionStep step) {
        if (context.getPlayerId() == null) {
            return ActionStepResult.failure(step.originalInput(), "player id is required");
        }
        if (economy == null || !economy.isAvailable(step.getCurrency())) {
            return ActionStepResult.failure(step.originalInput(), "currency is not available: " + step.getCurrency().key());
        }
        ExpressionResult amountResult = amount(context, step);
        if (!amountResult.isSuccess()) {
            return ActionStepResult.failure(step.originalInput(), amountResult.getMessage());
        }
        double amount;
        try {
            amount = parseAmount(amountResult.getValue());
        } catch (IllegalArgumentException exception) {
            return ActionStepResult.failure(step.originalInput(), exception.getMessage());
        }
        if (amount <= 0.0D) {
            return ActionStepResult.failure(step.originalInput(), "amount must be positive");
        }
        if (step.getType() == ActionStep.Type.ECONOMY_WITHDRAW) {
            boolean has = context.getPlayer() != null
                    ? economy.has(context.getPlayer(), step.getCurrency(), amount)
                    : economy.has(context.getPlayerId(), step.getCurrency(), amount);
            if (!has) {
                return ActionStepResult.failure(step.originalInput(), "insufficient balance");
            }
        }
        String reason = request.getSource() + ":" + request.getReason() + ":" + request.getTraceId();
        EconomyResult result;
        if (step.getType() == ActionStep.Type.ECONOMY_WITHDRAW) {
            result = context.getPlayer() != null
                    ? economy.withdraw(context.getPlayer(), step.getCurrency(), amount, reason)
                    : economy.withdraw(context.getPlayerId(), step.getCurrency(), amount, reason);
        } else {
            result = context.getPlayer() != null
                    ? economy.deposit(context.getPlayer(), step.getCurrency(), amount, reason)
                    : economy.deposit(context.getPlayerId(), step.getCurrency(), amount, reason);
        }
        return result.isSuccess()
                ? ActionStepResult.success(step.originalInput(), amountResult.getValue())
                : ActionStepResult.failure(step.originalInput(), result.getMessage());
    }

    private ActionStepResult validateItemStep(ExpressionContext context, ActionStep step) {
        Player player = context.getPlayer();
        if (player == null) {
            return ActionStepResult.failure(step.originalInput(), "player is required");
        }
        if (items == null) {
            return ActionStepResult.failure(step.originalInput(), "item service is not available");
        }
        ItemResolveResult result = items.resolveLibraryItem(player, step.getItemExpression());
        return result.isSuccess()
                ? ActionStepResult.success(step.originalInput(), String.valueOf(result.getAmount()))
                : ActionStepResult.failure(step.originalInput(), result.getMessage());
    }

    private ActionStepResult executeItemStep(ExpressionContext context, ActionStep step) {
        Player player = context.getPlayer();
        if (player == null) {
            return ActionStepResult.failure(step.originalInput(), "player is required");
        }
        ItemGiveResult result = items.giveLibraryItem(player, step.getItemExpression());
        return result.isSuccess()
                ? ActionStepResult.success(step.originalInput(), String.valueOf(result.getGivenAmount()))
                : ActionStepResult.failure(step.originalInput(), result.getMessage());
    }

    private ExpressionResult amount(ExpressionContext context, ActionStep step) {
        String expression = step.getAmountExpression();
        if (isWrappedExpression(expression)) {
            return expressions.evaluate(context, expression);
        }
        return ExpressionResult.success(expression, expression);
    }

    private boolean isWrappedExpression(String value) {
        String trimmed = value == null ? "" : value.trim();
        return trimmed.startsWith("{") && trimmed.endsWith("}");
    }

    private double parseAmount(String value) {
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("amount is not numeric: " + value);
        }
    }

    private void logFailure(ActionResult result) {
        if (logFailure && logger != null) {
            logger.warning("LmCore action failed: " + result.getMessage() + " (" + result.getOriginalInput() + ")");
        }
    }

    private void refundWithdrawals(ExpressionContext context,
                                   ActionRequest request,
                                   List<Refund> refunds,
                                   List<ActionStepResult> stepResults) {
        for (int i = refunds.size() - 1; i >= 0; i--) {
            Refund refund = refunds.get(i);
            double amount;
            try {
                amount = parseAmount(refund.amount);
            } catch (IllegalArgumentException exception) {
                stepResults.add(ActionStepResult.failure(refund.step.originalInput(), "refund amount invalid: " + refund.amount));
                continue;
            }
            String reason = request.getSource() + ":refund:" + request.getReason() + ":" + request.getTraceId();
            EconomyResult result = context.getPlayer() != null
                    ? economy.deposit(context.getPlayer(), refund.step.getCurrency(), amount, reason)
                    : economy.deposit(context.getPlayerId(), refund.step.getCurrency(), amount, reason);
            if (result.isSuccess()) {
                stepResults.add(ActionStepResult.success("refund:" + refund.step.originalInput(), refund.amount));
            } else {
                stepResults.add(ActionStepResult.failure("refund:" + refund.step.originalInput(), result.getMessage()));
            }
        }
    }

    private static final class Refund {
        private final ActionStep step;
        private final String amount;

        private Refund(ActionStep step, String amount) {
            this.step = step;
            this.amount = amount;
        }
    }
}
