package cc.mcstory.lmcore.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class ActionResult {
    private final boolean success;
    private final String message;
    private final String originalInput;
    private final List<ActionStepResult> stepResults;

    private ActionResult(boolean success, String message, String originalInput, List<ActionStepResult> stepResults) {
        this.success = success;
        this.message = message == null ? "" : message;
        this.originalInput = originalInput == null ? "" : originalInput;
        this.stepResults = stepResults == null
                ? Collections.<ActionStepResult>emptyList()
                : Collections.unmodifiableList(new ArrayList<ActionStepResult>(stepResults));
    }

    public static ActionResult success(String originalInput, List<ActionStepResult> stepResults) {
        return new ActionResult(true, "ok", originalInput, stepResults);
    }

    public static ActionResult failure(String originalInput, String message, List<ActionStepResult> stepResults) {
        return new ActionResult(false, message, originalInput, stepResults);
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

    public List<ActionStepResult> getStepResults() {
        return stepResults;
    }
}
