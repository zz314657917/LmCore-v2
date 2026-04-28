package cc.mcstory.lmcore.internal.runtime;

import cc.mcstory.lmcore.api.ExpressionContext;
import cc.mcstory.lmcore.api.ExpressionResult;
import cc.mcstory.lmcore.api.ExpressionService;
import cc.mcstory.lmcore.api.RuleRequest;
import cc.mcstory.lmcore.api.RuleResult;
import cc.mcstory.lmcore.api.RuleService;
import org.bukkit.entity.Player;

public final class DefaultRuleService implements RuleService {
    private final ExpressionService expressions;

    public DefaultRuleService(ExpressionService expressions) {
        this.expressions = expressions;
    }

    @Override
    public RuleResult evaluate(ExpressionContext context, RuleRequest request) {
        ExpressionContext current = context == null ? ExpressionContext.empty() : context;
        if (request == null) {
            return RuleResult.failure("", "rule request is null");
        }
        try {
            if (request.getType() == RuleRequest.Type.PERMISSION) {
                return evaluatePermission(current, request);
            }
            if (request.getType() == RuleRequest.Type.BALANCE) {
                return evaluateBalance(current, request);
            }
            if (request.getType() == RuleRequest.Type.EXPRESSION) {
                return evaluateExpression(current, request);
            }
        } catch (Exception exception) {
            return RuleResult.failure(request.getOriginalInput(), rootMessage(exception));
        }
        return RuleResult.failure(request.getOriginalInput(), "unknown rule type");
    }

    @Override
    public String statusMessage() {
        return "enabled";
    }

    private RuleResult evaluatePermission(ExpressionContext context, RuleRequest request) {
        Player player = context.getPlayer();
        if (player == null) {
            return RuleResult.failure(request.getOriginalInput(), "player is required for permission rule");
        }
        boolean allowed = player.hasPermission(request.getPermission());
        return allowed
                ? RuleResult.success(request.getOriginalInput(), "true")
                : RuleResult.failure(request.getOriginalInput(), "missing permission: " + request.getPermission());
    }

    private RuleResult evaluateBalance(ExpressionContext context, RuleRequest request) {
        ExpressionResult amount = evaluateValue(context, request.getAmountExpression());
        if (!amount.isSuccess()) {
            return RuleResult.failure(request.getOriginalInput(), amount.getMessage());
        }
        ExpressionResult has = expressions.evaluate(
                context,
                "{has:" + request.getCurrency().key() + ":" + amount.getValue() + "}"
        );
        if (!has.isSuccess()) {
            return RuleResult.failure(request.getOriginalInput(), has.getMessage());
        }
        return "true".equalsIgnoreCase(has.getValue())
                ? RuleResult.success(request.getOriginalInput(), "true")
                : RuleResult.failure(request.getOriginalInput(), "insufficient balance: " + request.getCurrency().key());
    }

    private RuleResult evaluateExpression(ExpressionContext context, RuleRequest request) {
        ExpressionResult left = evaluateValue(context, request.getLeftExpression());
        if (!left.isSuccess()) {
            return RuleResult.failure(request.getOriginalInput(), left.getMessage());
        }
        ExpressionResult right = evaluateValue(context, request.getRightExpression());
        if (!right.isSuccess()) {
            return RuleResult.failure(request.getOriginalInput(), right.getMessage());
        }
        boolean passed = compare(left.getValue(), request.getOperator(), right.getValue());
        return passed
                ? RuleResult.success(request.getOriginalInput(), "true")
                : RuleResult.failure(request.getOriginalInput(), "expression rule not matched");
    }

    private boolean compare(String left, String operator, String right) {
        if ("==".equals(operator)) {
            return left.equals(right) || numericCompare(left, right) == 0;
        }
        if ("!=".equals(operator)) {
            return !(left.equals(right) || numericCompare(left, right) == 0);
        }
        int compare = numericCompare(left, right);
        if (">".equals(operator)) {
            return compare > 0;
        }
        if (">=".equals(operator)) {
            return compare >= 0;
        }
        if ("<".equals(operator)) {
            return compare < 0;
        }
        if ("<=".equals(operator)) {
            return compare <= 0;
        }
        throw new IllegalArgumentException("unknown operator: " + operator);
    }

    private ExpressionResult evaluateValue(ExpressionContext context, String input) {
        String value = input == null ? "" : input.trim();
        if (value.startsWith("{") && value.endsWith("}")) {
            return expressions.evaluate(context, value);
        }
        return ExpressionResult.success(value, value);
    }

    private int numericCompare(String left, String right) {
        try {
            return Double.compare(Double.parseDouble(left), Double.parseDouble(right));
        } catch (NumberFormatException exception) {
            return left.compareTo(right);
        }
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }
}
