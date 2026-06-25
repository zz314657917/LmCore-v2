package cc.mcstory.lmcore.internal.runtime;

import cc.mcstory.lmcore.api.ExpressionContext;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class FormulaParserTest {
    @Test
    public void parsesValidFormulaWithinBudget() {
        ExpressionContext context = ExpressionContext.builder()
                .value("level", "3")
                .build();

        double value = parse("100 + level * (2 + 3)", context);

        assertEquals(115.0D, value, 0.0001D);
    }

    @Test
    public void rejectsTooLongFormula() {
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> parse(repeat('1', FormulaParser.MAX_EXPRESSION_LENGTH + 1), ExpressionContext.empty())
        );

        assertTrue(exception.getMessage().contains("too long"));
    }

    @Test
    public void rejectsTooDeepParentheses() {
        StringBuilder expression = new StringBuilder();
        for (int i = 0; i < FormulaParser.MAX_NESTING_DEPTH + 1; i++) {
            expression.append('(');
        }
        expression.append('1');
        for (int i = 0; i < FormulaParser.MAX_NESTING_DEPTH + 1; i++) {
            expression.append(')');
        }

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> parse(expression.toString(), ExpressionContext.empty())
        );

        assertTrue(exception.getMessage().contains("nesting"));
    }

    @Test
    public void rejectsTooManyTokens() {
        StringBuilder expression = new StringBuilder("1");
        for (int i = 0; i < 256; i++) {
            expression.append("+1");
        }

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> parse(expression.toString(), ExpressionContext.empty())
        );

        assertTrue(exception.getMessage().contains("token"));
    }

    @Test
    public void rejectsTooManyUnaryOperations() {
        StringBuilder expression = new StringBuilder();
        for (int i = 0; i < FormulaParser.MAX_OPERATIONS + 1; i++) {
            expression.append('+');
        }
        expression.append('1');

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> parse(expression.toString(), ExpressionContext.empty())
        );

        assertTrue(exception.getMessage().contains("operation"));
    }

    @Test
    public void rejectsTooManyVariables() {
        ExpressionContext.Builder context = ExpressionContext.builder();
        StringBuilder expression = new StringBuilder();
        for (int i = 0; i < FormulaParser.MAX_VARIABLES + 1; i++) {
            if (i > 0) {
                expression.append('+');
            }
            String name = "v" + i;
            expression.append(name);
            context.value(name, "1");
        }

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> parse(expression.toString(), context.build())
        );

        assertTrue(exception.getMessage().contains("variable"));
    }

    @Test
    public void rejectsNonFiniteVariableValues() {
        String[] values = new String[]{"NaN", "Infinity", "+Infinity", "-Infinity", "1.0E309"};
        for (String value : values) {
            ExpressionContext context = ExpressionContext.builder()
                    .value("amount", value)
                    .build();

            IllegalArgumentException exception = assertThrows(
                    IllegalArgumentException.class,
                    () -> parse("amount + 1", context)
            );

            assertTrue("value should be rejected: " + value, exception.getMessage().contains("not finite"));
        }
    }

    @Test
    public void rejectsNonFiniteOperationResult() {
        ExpressionContext context = ExpressionContext.builder()
                .value("huge", String.valueOf(Double.MAX_VALUE))
                .build();

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> parse("huge * 2", context)
        );

        assertTrue(exception.getMessage().contains("not finite"));
    }

    @Test
    public void preservesFiniteNegativeZero() {
        assertEquals(-0.0D, parse("-0", ExpressionContext.empty()), 0.0D);
    }

    private double parse(String expression, ExpressionContext context) {
        return new FormulaParser(expression, context).parse();
    }

    private String repeat(char value, int count) {
        StringBuilder builder = new StringBuilder(count);
        for (int i = 0; i < count; i++) {
            builder.append(value);
        }
        return builder.toString();
    }
}
