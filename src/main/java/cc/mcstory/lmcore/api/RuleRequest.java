package cc.mcstory.lmcore.api;

public final class RuleRequest {
    public enum Type {
        PERMISSION,
        BALANCE,
        EXPRESSION
    }

    private final Type type;
    private final String originalInput;
    private final String permission;
    private final CurrencyRef currency;
    private final String amountExpression;
    private final String leftExpression;
    private final String operator;
    private final String rightExpression;

    private RuleRequest(Type type,
                        String originalInput,
                        String permission,
                        CurrencyRef currency,
                        String amountExpression,
                        String leftExpression,
                        String operator,
                        String rightExpression) {
        this.type = type;
        this.originalInput = originalInput == null ? "" : originalInput;
        this.permission = permission == null ? "" : permission;
        this.currency = currency;
        this.amountExpression = amountExpression == null ? "" : amountExpression;
        this.leftExpression = leftExpression == null ? "" : leftExpression;
        this.operator = operator == null ? "" : operator;
        this.rightExpression = rightExpression == null ? "" : rightExpression;
    }

    public static RuleRequest permission(String permission) {
        return new RuleRequest(Type.PERMISSION, "permission:" + permission, permission, null, "", "", "", "");
    }

    public static RuleRequest balance(CurrencyRef currency, String amountExpression) {
        CurrencyRef resolved = currency == null ? CurrencyRef.vault() : currency;
        return new RuleRequest(
                Type.BALANCE,
                "balance:" + resolved.key() + ":" + amountExpression,
                "",
                resolved,
                amountExpression,
                "",
                "",
                ""
        );
    }

    public static RuleRequest expression(String leftExpression, String operator, String rightExpression) {
        return new RuleRequest(
                Type.EXPRESSION,
                "expression:" + leftExpression + ":" + operator + ":" + rightExpression,
                "",
                null,
                "",
                leftExpression,
                operator,
                rightExpression
        );
    }

    public Type getType() {
        return type;
    }

    public String getOriginalInput() {
        return originalInput;
    }

    public String getPermission() {
        return permission;
    }

    public CurrencyRef getCurrency() {
        return currency;
    }

    public String getAmountExpression() {
        return amountExpression;
    }

    public String getLeftExpression() {
        return leftExpression;
    }

    public String getOperator() {
        return operator;
    }

    public String getRightExpression() {
        return rightExpression;
    }
}
