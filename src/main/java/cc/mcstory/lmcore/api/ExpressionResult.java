package cc.mcstory.lmcore.api;

public final class ExpressionResult {
    private final boolean success;
    private final String message;
    private final String originalInput;
    private final String value;

    private ExpressionResult(boolean success, String message, String originalInput, String value) {
        this.success = success;
        this.message = message == null ? "" : message;
        this.originalInput = originalInput == null ? "" : originalInput;
        this.value = value == null ? "" : value;
    }

    public static ExpressionResult success(String originalInput, String value) {
        return new ExpressionResult(true, "ok", originalInput, value);
    }

    public static ExpressionResult failure(String originalInput, String message) {
        return new ExpressionResult(false, message, originalInput, "");
    }

    public boolean isSuccess() {
        return success;
    }

    public String getMessage() {
        return message;
    }

    public String getOriginalInput() {
        return originalInput;
    }

    public String getValue() {
        return value;
    }

    public double asDouble() {
        return Double.parseDouble(value);
    }
}
