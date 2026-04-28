package cc.mcstory.lmcore.internal.item;

final class ItemLibraryParseResult {
    private final boolean success;
    private final ParsedItemLibraryExpression expression;
    private final String message;

    private ItemLibraryParseResult(boolean success, ParsedItemLibraryExpression expression, String message) {
        this.success = success;
        this.expression = expression;
        this.message = message == null ? "" : message;
    }

    static ItemLibraryParseResult success(ParsedItemLibraryExpression expression) {
        return new ItemLibraryParseResult(true, expression, "ok");
    }

    static ItemLibraryParseResult failure(String message) {
        return new ItemLibraryParseResult(false, null, message);
    }

    boolean isSuccess() {
        return success;
    }

    ParsedItemLibraryExpression getExpression() {
        return expression;
    }

    String getMessage() {
        return message;
    }
}
