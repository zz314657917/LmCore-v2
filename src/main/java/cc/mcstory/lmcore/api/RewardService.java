package cc.mcstory.lmcore.api;

public interface RewardService {
    ActionResult validate(ExpressionContext context, RewardRequest request);

    ActionResult grant(ExpressionContext context, RewardRequest request);

    String statusMessage();
}
