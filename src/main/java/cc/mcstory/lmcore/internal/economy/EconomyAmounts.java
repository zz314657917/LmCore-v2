package cc.mcstory.lmcore.internal.economy;

public final class EconomyAmounts {
    public static final double MAX_AMOUNT = 1000000000000.0D;

    private EconomyAmounts() {
    }

    public static double parsePositive(String value) {
        String input = value == null ? "" : value.trim();
        double amount;
        try {
            amount = Double.parseDouble(input);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("amount is not numeric: " + value);
        }
        requirePositive(amount);
        return amount;
    }

    public static void requirePositive(double amount) {
        if (!isPositive(amount)) {
            throw new IllegalArgumentException("invalid amount");
        }
    }

    public static void requireSettable(double amount) {
        if (!isSettable(amount)) {
            throw new IllegalArgumentException("invalid amount");
        }
    }

    public static boolean isPositive(double amount) {
        return Double.isFinite(amount) && amount > 0.0D && amount <= MAX_AMOUNT;
    }

    public static boolean isSettable(double amount) {
        return Double.isFinite(amount) && !isNegativeZero(amount) && amount >= 0.0D && amount <= MAX_AMOUNT;
    }

    public static boolean isWhole(double amount) {
        return isSettable(amount) && Math.rint(amount) == amount;
    }

    private static boolean isNegativeZero(double amount) {
        return Double.doubleToRawLongBits(amount) == Double.doubleToRawLongBits(-0.0D);
    }
}
