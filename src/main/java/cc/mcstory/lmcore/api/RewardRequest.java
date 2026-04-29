package cc.mcstory.lmcore.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class RewardRequest {
    private final String source;
    private final String reason;
    private final String traceId;
    private final List<RewardStep> steps;

    private RewardRequest(String source, String reason, String traceId, List<RewardStep> steps) {
        this.source = source == null ? "" : source;
        this.reason = reason == null ? "" : reason;
        this.traceId = traceId == null ? "" : traceId;
        this.steps = steps == null
                ? Collections.<RewardStep>emptyList()
                : Collections.unmodifiableList(new ArrayList<RewardStep>(steps));
    }

    public static RewardRequest of(String source, String reason, String traceId, List<RewardStep> steps) {
        return new RewardRequest(source, reason, traceId, steps);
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

    public List<RewardStep> getSteps() {
        return steps;
    }

    public String originalInput() {
        return "source=" + source + ", reason=" + reason + ", traceId=" + traceId + ", rewards=" + steps.size();
    }
}
