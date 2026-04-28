package cc.mcstory.lmcore.api;

public final class ActionStepResult {
    private final boolean success;
    private final String message;
    private final String originalInput;
    private final String value;

    private ActionStepResult(boolean success, String message, String originalInput, String value) {
        this.success = success;
        this.message = message == null ? "" : message;
        this.originalInput = originalInput == null ? "" : originalInput;
        this.value = value == null ? "" : value;
    }

    public static ActionStepResult success(String originalInput, String value) {
        return new ActionStepResult(true, "ok", originalInput, value);
    }

    public static ActionStepResult failure(String originalInput, String message) {
        return new ActionStepResult(false, message, originalInput, "");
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
