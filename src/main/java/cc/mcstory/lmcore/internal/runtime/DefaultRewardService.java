package cc.mcstory.lmcore.internal.runtime;

import cc.mcstory.lmcore.api.ActionRequest;
import cc.mcstory.lmcore.api.ActionResult;
import cc.mcstory.lmcore.api.ActionService;
import cc.mcstory.lmcore.api.ActionStep;
import cc.mcstory.lmcore.api.ExpressionContext;
import cc.mcstory.lmcore.api.RewardRequest;
import cc.mcstory.lmcore.api.RewardService;
import cc.mcstory.lmcore.api.RewardStep;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class DefaultRewardService implements RewardService {
    private final ActionService actions;

    public DefaultRewardService(ActionService actions) {
        this.actions = actions;
    }

    @Override
    public ActionResult validate(ExpressionContext context, RewardRequest request) {
        if (request == null) {
            return ActionResult.failure("", "reward request is null", Collections.<cc.mcstory.lmcore.api.ActionStepResult>emptyList());
        }
        return actions.validate(context, toActionRequest(request));
    }

    @Override
    public ActionResult grant(ExpressionContext context, RewardRequest request) {
        if (request == null) {
            return ActionResult.failure("", "reward request is null", Collections.<cc.mcstory.lmcore.api.ActionStepResult>emptyList());
        }
        return actions.execute(context, toActionRequest(request));
    }

    @Override
    public String statusMessage() {
        return "enabled, action-backed";
    }

    private ActionRequest toActionRequest(RewardRequest request) {
        List<ActionStep> steps = new ArrayList<ActionStep>();
        for (RewardStep step : request.getSteps()) {
            if (step == null) {
                continue;
            }
            if (step.getType() == RewardStep.Type.ECONOMY_DEPOSIT) {
                steps.add(ActionStep.deposit(step.getCurrency(), step.getAmountExpression()));
            } else if (step.getType() == RewardStep.Type.ITEM_GIVE) {
                steps.add(ActionStep.giveItem(step.getItemExpression()));
            }
        }
        return ActionRequest.of(request.getSource(), request.getReason(), request.getTraceId(), steps);
    }
}
