package cc.mcstory.lmcore.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class CostRequest {
    private final String source;
    private final String reason;
    private final String traceId;
    private final List<CostStep> steps;

    private CostRequest(String source, String reason, String traceId, List<CostStep> steps) {
        this.source = source == null ? "" : source;
        this.reason = reason == null ? "" : reason;
        this.traceId = traceId == null ? "" : traceId;
        this.steps = steps == null
                ? Collections.<CostStep>emptyList()
                : Collections.unmodifiableList(new ArrayList<CostStep>(steps));
    }

    public static CostRequest of(String source, String reason, String traceId, List<CostStep> steps) {
        return new CostRequest(source, reason, traceId, steps);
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

    public List<CostStep> getSteps() {
        return steps;
    }

    public String originalInput() {
        return "source=" + source + ", reason=" + reason + ", traceId=" + traceId + ", costs=" + steps.size();
    }
}
