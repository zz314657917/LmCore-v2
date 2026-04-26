package cc.mcstory.lmcore.api;

public final class EconomyResult {
    private final boolean success;
    private final String provider;
    private final String message;
    private final double balanceBefore;
    private final double balanceAfter;

    private EconomyResult(boolean success, String provider, String message, double balanceBefore, double balanceAfter) {
        this.success = success;
        this.provider = provider;
        this.message = message;
        this.balanceBefore = balanceBefore;
        this.balanceAfter = balanceAfter;
    }

    public static EconomyResult success(String provider, String message, double balanceBefore, double balanceAfter) {
        return new EconomyResult(true, provider, message, balanceBefore, balanceAfter);
    }

    public static EconomyResult failure(String provider, String message, double balanceBefore, double balanceAfter) {
        return new EconomyResult(false, provider, message, balanceBefore, balanceAfter);
    }

    public boolean isSuccess() {
        return success;
    }

    public String getProvider() {
        return provider;
    }

    public String getMessage() {
        return message;
    }

    public double getBalanceBefore() {
        return balanceBefore;
    }

    public double getBalanceAfter() {
        return balanceAfter;
    }
}
