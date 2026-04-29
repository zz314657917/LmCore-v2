package cc.mcstory.lmcore.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class ExecutionRequest {
    private final String source;
    private final String reason;
    private final String traceId;
    private final List<ExecutionStep> steps;

    private ExecutionRequest(String source, String reason, String traceId, List<ExecutionStep> steps) {
        this.source = source == null ? "" : source;
        this.reason = reason == null ? "" : reason;
        this.traceId = traceId == null ? "" : traceId;
        this.steps = steps == null
                ? Collections.<ExecutionStep>emptyList()
                : Collections.unmodifiableList(new ArrayList<ExecutionStep>(steps));
    }

    public static ExecutionRequest of(String source, String reason, String traceId, List<ExecutionStep> steps) {
        return new ExecutionRequest(source, reason, traceId, steps);
    }

    public String getSource() {
        return source;
    }

    public String getReason() {
        return reason;
    }

    public String getTraceId() {
        return traceId;
    }

    public List<ExecutionStep> getSteps() {
        return steps;
    }

    public String originalInput() {
        return "source=" + source + ", reason=" + reason + ", traceId=" + traceId + ", executions=" + steps.size();
    }
}
