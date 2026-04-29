package cc.mcstory.lmcore.api;

public interface RuleService {
    RuleResult evaluate(ExpressionContext context, RuleRequest request);

    String statusMessage();
}
