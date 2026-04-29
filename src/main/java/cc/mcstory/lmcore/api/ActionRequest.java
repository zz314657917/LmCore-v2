package cc.mcstory.lmcore.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class ActionRequest {
    private final String source;
    private final String reason;
    private final String traceId;
    private final List<ActionStep> steps;

    private ActionRequest(String source, String reason, String traceId, List<ActionStep> steps) {
        this.source = source == null ? "" : source;
        this.reason = reason == null ? "" : reason;
        this.traceId = traceId == null ? "" : traceId;
        this.steps = steps == null
                ? Collections.<ActionStep>emptyList()
                : Collections.unmodifiableList(new ArrayList<ActionStep>(steps));
    }

    public static ActionRequest of(String source, String reason, String traceId, List<ActionStep> steps) {
        return new ActionRequest(source, reason, traceId, steps);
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

    public List<ActionStep> getSteps() {
        return steps;
    }

    public String originalInput() {
        return "source=" + source + ", reason=" + reason + ", traceId=" + traceId + ", steps=" + steps.size();
    }
}
