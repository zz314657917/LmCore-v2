package cc.mcstory.lmcore.internal.economy;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class EconomyAmountsTest {
    @Test
    public void positiveAmountRejectsNonFiniteZeroNegativeAndHugeValues() {
        double[] invalid = new double[]{
                Double.NaN,
                Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY,
                -0.0D,
                0.0D,
                -1.0D,
                EconomyAmounts.MAX_AMOUNT + 1.0D
        };
        for (double amount : invalid) {
            assertFalse("amount should be invalid: " + amount, EconomyAmounts.isPositive(amount));
        }
    }

    @Test
    public void positiveAmountAllowsFiniteScientificNotationValue() {
        assertTrue(EconomyAmounts.isPositive(1.0E2D));
        assertTrue(EconomyAmounts.isPositive(EconomyAmounts.MAX_AMOUNT));
    }

    @Test
    public void settableAmountAllowsZeroButRejectsNonFiniteAndHugeValues() {
        assertTrue(EconomyAmounts.isSettable(0.0D));
        assertTrue(EconomyAmounts.isSettable(1.0D));
        assertFalse(EconomyAmounts.isSettable(-0.0D));
        assertFalse(EconomyAmounts.isSettable(Double.NaN));
        assertFalse(EconomyAmounts.isSettable(Double.POSITIVE_INFINITY));
        assertFalse(EconomyAmounts.isSettable(EconomyAmounts.MAX_AMOUNT + 1.0D));
    }
}
