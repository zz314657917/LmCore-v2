package cc.mcstory.lmcore.api;

public final class CostStep {
    private final CurrencyRef currency;
    private final String amountExpression;

    private CostStep(CurrencyRef currency, String amountExpression) {
        this.currency = currency == null ? CurrencyRef.vault() : currency;
        this.amountExpression = amountExpression == null ? "" : amountExpression;
    }

    public static CostStep withdraw(CurrencyRef currency, String amountExpression) {
        return new CostStep(currency, amountExpression);
    }

    public CurrencyRef getCurrency() {
        return currency;
    }

    public String getAmountExpression() {
        return amountExpression;
    }

    public String originalInput() {
        return "WITHDRAW:" + currency.key() + ":" + amountExpression;
    }
}
