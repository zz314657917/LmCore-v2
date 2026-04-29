package cc.mcstory.lmcore.api;

public interface ExecutionService {
    ExecutionResult validate(ExpressionContext context, ExecutionRequest request);

    ExecutionResult execute(ExpressionContext context, ExecutionRequest request);

    String statusMessage();
}
