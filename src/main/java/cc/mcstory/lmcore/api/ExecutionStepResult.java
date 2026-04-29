package cc.mcstory.lmcore.api;

public final class ExecutionStepResult {
    private final boolean success;
    private final String message;
    private final String type;
    private final String originalInput;
    private final String value;

    private ExecutionStepResult(boolean success, String message, String type, String originalInput, String value) {
        this.success = success;
        this.message = message == null ? "" : message;
        this.type = type == null ? "" : type;
        this.originalInput = originalInput == null ? "" : originalInput;
        this.value = value == null ? "" : value;
    }

    public static ExecutionStepResult success(String type, String originalInput, String value) {
        return new ExecutionStepResult(true, "ok", type, originalInput, value);
    }

    public static ExecutionStepResult failure(String type, String originalInput, String message) {
        return new ExecutionStepResult(false, message, type, originalInput, "");
    }

    public boolean isSuccess() {
        return success;
    }

    public String getMessage() {
        return message;
    }

    public String getType() {
        return type;
    }

    public String getOriginalInput() {
        return originalInput;
    }

    public String getValue() {
        return value;
    }
}
