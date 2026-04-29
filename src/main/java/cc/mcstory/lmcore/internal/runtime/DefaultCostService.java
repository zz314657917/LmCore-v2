package cc.mcstory.lmcore.internal.runtime;

import cc.mcstory.lmcore.api.ActionRequest;
import cc.mcstory.lmcore.api.ActionResult;
import cc.mcstory.lmcore.api.ActionService;
import cc.mcstory.lmcore.api.ActionStep;
import cc.mcstory.lmcore.api.CostRequest;
import cc.mcstory.lmcore.api.CostService;
import cc.mcstory.lmcore.api.CostStep;
import cc.mcstory.lmcore.api.ExpressionContext;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class DefaultCostService implements CostService {
    private final ActionService actions;

    public DefaultCostService(ActionService actions) {
        this.actions = actions;
    }

    @Override
    public ActionResult validate(ExpressionContext context, CostRequest request) {
        if (request == null) {
            return ActionResult.failure("", "cost request is null", Collections.<cc.mcstory.lmcore.api.ActionStepResult>emptyList());
        }
        return actions.validate(context, toActionRequest(request));
    }

    @Override
    public ActionResult charge(ExpressionContext context, CostRequest request) {
        if (request == null) {
            return ActionResult.failure("", "cost request is null", Collections.<cc.mcstory.lmcore.api.ActionStepResult>emptyList());
        }
        return actions.execute(context, toActionRequest(request));
    }

    @Override
    public String statusMessage() {
        return "enabled, action-backed";
    }

    private ActionRequest toActionRequest(CostRequest request) {
        List<ActionStep> steps = new ArrayList<ActionStep>();
        for (CostStep step : request.getSteps()) {
            if (step != null) {
                steps.add(ActionStep.withdraw(step.getCurrency(), step.getAmountExpression()));
            }
        }
        return ActionRequest.of(request.getSource(), request.getReason(), request.getTraceId(), steps);
    }
}
