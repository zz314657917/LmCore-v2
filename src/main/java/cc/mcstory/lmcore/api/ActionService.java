package cc.mcstory.lmcore.api;

public interface ActionService {
    ActionResult validate(ExpressionContext context, ActionRequest request);

    ActionResult execute(ExpressionContext context, ActionRequest request);

    String statusMessage();
}
