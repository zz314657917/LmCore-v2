package cc.mcstory.lmcore.api;

public interface CostService {
    ActionResult validate(ExpressionContext context, CostRequest request);

    ActionResult charge(ExpressionContext context, CostRequest request);

    String statusMessage();
}
