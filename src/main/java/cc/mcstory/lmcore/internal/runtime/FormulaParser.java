package cc.mcstory.lmcore.internal.runtime;

import cc.mcstory.lmcore.api.ExpressionContext;

import java.util.HashSet;
import java.util.Set;

final class FormulaParser {
    static final int MAX_EXPRESSION_LENGTH = 4096;
    static final int MAX_NESTING_DEPTH = 64;
    static final int MAX_TOKENS = 512;
    static final int MAX_OPERATIONS = 512;
    static final int MAX_VARIABLES = 128;

    private final String input;
    private final ExpressionContext context;
    private final Set<String> variables = new HashSet<String>();
    private int index;
    private int tokens;
    private int operations;

    FormulaParser(String input, ExpressionContext context) {
        this.input = input == null ? "" : input;
        this.context = context == null ? ExpressionContext.empty() : context;
    }

    double parse() {
        if (input.length() > MAX_EXPRESSION_LENGTH) {
            throw new IllegalArgumentException("formula is too long");
        }
        double value = parseExpression(0);
        skipWhitespace();
        if (index < input.length()) {
            throw new IllegalArgumentException("unexpected token: " + input.charAt(index));
        }
        return requireFinite(value);
    }

    private double parseExpression(int depth) {
        double value = parseTerm(depth);
        while (true) {
            skipWhitespace();
            if (matchOperator('+')) {
                value = requireFinite(value + parseTerm(depth));
            } else if (matchOperator('-')) {
                value = requireFinite(value - parseTerm(depth));
            } else {
                return value;
            }
        }
    }

    private double parseTerm(int depth) {
        double value = parseUnary(depth);
        while (true) {
            skipWhitespace();
            if (matchOperator('*')) {
                value = requireFinite(value * parseUnary(depth));
            } else if (matchOperator('/')) {
                double divisor = parseUnary(depth);
                if (Math.abs(divisor) < 0.0000000001D) {
                    throw new IllegalArgumentException("division by zero");
                }
                value = requireFinite(value / divisor);
            } else {
                return value;
            }
        }
    }

    private double parseUnary(int depth) {
        skipWhitespace();
        if (matchOperator('+')) {
            return parseUnary(depth);
        }
        if (matchOperator('-')) {
            return requireFinite(-parseUnary(depth));
        }
        return parsePrimary(depth);
    }

    private double parsePrimary(int depth) {
        skipWhitespace();
        if (matchToken('(')) {
            int nextDepth = depth + 1;
            if (nextDepth > MAX_NESTING_DEPTH) {
                throw new IllegalArgumentException("formula nesting is too deep");
            }
            double value = parseExpression(nextDepth);
            skipWhitespace();
            if (!matchToken(')')) {
                throw new IllegalArgumentException("missing closing parenthesis");
            }
            return value;
        }
        if (index >= input.length()) {
            throw new IllegalArgumentException("missing value");
        }
        char current = input.charAt(index);
        if (isNumberStart(current)) {
            return parseNumber();
        }
        if (isIdentifierStart(current)) {
            return parseVariable();
        }
        throw new IllegalArgumentException("unexpected token: " + current);
    }

    private double parseNumber() {
        recordToken();
        int start = index;
        boolean dotSeen = false;
        while (index < input.length()) {
            char current = input.charAt(index);
            if (current == '.') {
                if (dotSeen) {
                    break;
                }
                dotSeen = true;
                index++;
                continue;
            }
            if (!Character.isDigit(current)) {
                break;
            }
            index++;
        }
        try {
            return requireFinite(Double.parseDouble(input.substring(start, index)));
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("number is not numeric: " + input.substring(start, index));
        }
    }

    private double parseVariable() {
        recordToken();
        int start = index;
        index++;
        while (index < input.length() && isIdentifierPart(input.charAt(index))) {
            index++;
        }
        String name = input.substring(start, index);
        recordVariable(name);
        String value = context.getValue(name);
        if (value == null) {
            throw new IllegalArgumentException("unknown variable: " + name);
        }
        try {
            return requireFinite(Double.parseDouble(value));
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("variable is not numeric: " + name);
        }
    }

    private boolean matchToken(char expected) {
        if (index < input.length() && input.charAt(index) == expected) {
            recordToken();
            index++;
            return true;
        }
        return false;
    }

    private boolean matchOperator(char expected) {
        if (index < input.length() && input.charAt(index) == expected) {
            recordOperation();
            recordToken();
            index++;
            return true;
        }
        return false;
    }

    private void skipWhitespace() {
        while (index < input.length() && Character.isWhitespace(input.charAt(index))) {
            index++;
        }
    }

    private boolean isNumberStart(char value) {
        return Character.isDigit(value) || value == '.';
    }

    private boolean isIdentifierStart(char value) {
        return Character.isLetter(value) || value == '_' || value == '$';
    }

    private boolean isIdentifierPart(char value) {
        return Character.isLetterOrDigit(value) || value == '_' || value == '-' || value == '.' || value == '$';
    }

    private void recordToken() {
        tokens++;
        if (tokens > MAX_TOKENS) {
            throw new IllegalArgumentException("formula token limit exceeded");
        }
    }

    private void recordOperation() {
        operations++;
        if (operations > MAX_OPERATIONS) {
            throw new IllegalArgumentException("formula operation limit exceeded");
        }
    }

    private void recordVariable(String name) {
        variables.add(name);
        if (variables.size() > MAX_VARIABLES) {
            throw new IllegalArgumentException("formula variable limit exceeded");
        }
    }

    private double requireFinite(double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("formula result is not finite");
        }
        return value;
    }
}
