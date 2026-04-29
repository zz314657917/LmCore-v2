package cc.mcstory.lmcore.internal.runtime;

import cc.mcstory.lmcore.api.ExpressionContext;

final class FormulaParser {
    private final String input;
    private final ExpressionContext context;
    private int index;

    FormulaParser(String input, ExpressionContext context) {
        this.input = input == null ? "" : input;
        this.context = context == null ? ExpressionContext.empty() : context;
    }

    double parse() {
        double value = parseExpression();
        skipWhitespace();
        if (index < input.length()) {
            throw new IllegalArgumentException("unexpected token: " + input.charAt(index));
        }
        return value;
    }

    private double parseExpression() {
        double value = parseTerm();
        while (true) {
            skipWhitespace();
            if (match('+')) {
                value += parseTerm();
            } else if (match('-')) {
                value -= parseTerm();
            } else {
                return value;
            }
        }
    }

    private double parseTerm() {
        double value = parseUnary();
        while (true) {
            skipWhitespace();
            if (match('*')) {
                value *= parseUnary();
            } else if (match('/')) {
                double divisor = parseUnary();
                if (Math.abs(divisor) < 0.0000000001D) {
                    throw new IllegalArgumentException("division by zero");
                }
                value /= divisor;
            } else {
                return value;
            }
        }
    }

    private double parseUnary() {
        skipWhitespace();
        if (match('+')) {
            return parseUnary();
        }
        if (match('-')) {
            return -parseUnary();
        }
        return parsePrimary();
    }

    private double parsePrimary() {
        skipWhitespace();
        if (match('(')) {
            double value = parseExpression();
            skipWhitespace();
            if (!match(')')) {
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
        return Double.parseDouble(input.substring(start, index));
    }

    private double parseVariable() {
        int start = index;
        index++;
        while (index < input.length() && isIdentifierPart(input.charAt(index))) {
            index++;
        }
        String name = input.substring(start, index);
        String value = context.getValue(name);
        if (value == null) {
            throw new IllegalArgumentException("unknown variable: " + name);
        }
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("variable is not numeric: " + name);
        }
    }

    private boolean match(char expected) {
        if (index < input.length() && input.charAt(index) == expected) {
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
}
