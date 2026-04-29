package cc.mcstory.lmcore.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class ExecutionResult {
    private final boolean success;
    private final String message;
    private final String originalInput;
    private final List<ExecutionStepResult> stepResults;

    private ExecutionResult(boolean success, String message, String originalInput, List<ExecutionStepResult> stepResults) {
        this.success = success;
        this.message = message == null ? "" : message;
        this.originalInput = originalInput == null ? "" : originalInput;
        this.stepResults = stepResults == null
                ? Collections.<ExecutionStepResult>emptyList()
                : Collections.unmodifiableList(new ArrayList<ExecutionStepResult>(stepResults));
    }

    public static ExecutionResult success(String originalInput, List<ExecutionStepResult> stepResults) {
        return new ExecutionResult(true, "ok", originalInput, stepResults);
    }

    public static ExecutionResult failure(String originalInput, String message, List<ExecutionStepResult> stepResults) {
        return new ExecutionResult(false, message, originalInput, stepResults);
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

    public List<ExecutionStepResult> getStepResults() {
        return stepResults;
    }
}
