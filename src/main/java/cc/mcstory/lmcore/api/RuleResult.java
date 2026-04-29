package cc.mcstory.lmcore.api;

public final class RuleResult {
    private final boolean success;
    private final String message;
    private final String originalInput;
    private final String value;

    private RuleResult(boolean success, String message, String originalInput, String value) {
        this.success = success;
        this.message = message == null ? "" : message;
        this.originalInput = originalInput == null ? "" : originalInput;
        this.value = value == null ? "" : value;
    }

    public static RuleResult success(String originalInput, String value) {
        return new RuleResult(true, "ok", originalInput, value);
    }

    public static RuleResult failure(String originalInput, String message) {
        return new RuleResult(false, message, originalInput, "");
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
}
