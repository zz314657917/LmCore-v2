package cc.mcstory.lmcore.api;

public interface ExpressionService {
    ExpressionResult evaluate(ExpressionContext context, String expression);

    ExpressionResult render(ExpressionContext context, String text);

    void registerProvider(ValueProvider provider);

    boolean unregisterProvider(String name);

    String statusMessage();
}
