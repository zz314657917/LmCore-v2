package cc.mcstory.lmcore.api;

public interface ValueProvider {
    String name();

    ExpressionResult resolve(ExpressionContext context, String rawInput);
}
