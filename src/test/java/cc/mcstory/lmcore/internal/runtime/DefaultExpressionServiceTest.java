package cc.mcstory.lmcore.internal.runtime;

import cc.mcstory.lmcore.api.CurrencyRef;
import cc.mcstory.lmcore.api.EconomyResult;
import cc.mcstory.lmcore.api.EconomyService;
import cc.mcstory.lmcore.api.ExpressionContext;
import cc.mcstory.lmcore.api.ExpressionResult;
import cc.mcstory.lmcore.api.PlaceholderService;
import org.bukkit.OfflinePlayer;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class DefaultExpressionServiceTest {
    private static final UUID PLAYER_ID = UUID.fromString("00000000-0000-0000-0000-000000000321");

    @Test
    public void formulaSupportsPrecedenceParenthesesNegativeNumbersAndVariables() {
        DefaultExpressionService service = expressionService(new RecordingEconomy());
        ExpressionContext context = ExpressionContext.builder()
                .playerId(PLAYER_ID)
                .value("level", "3")
                .build();

        ExpressionResult price = service.evaluate(context, "{formula:100 + level * 20}");
        assertEquals("160", price.getValue());
        assertEquals("{formula:100 + level * 20}", price.getOriginalInput());
        assertEquals("-36", service.evaluate(context, "{formula:(10 + 2) * -3}").getValue());
    }

    @Test
    public void formulaRejectsDivisionByZero() {
        ExpressionResult result = expressionService(new RecordingEconomy())
                .evaluate(ExpressionContext.empty(), "{formula:10 / 0}");

        assertFalse(result.isSuccess());
        assertTrue(result.getMessage().contains("division by zero"));
    }

    @Test
    public void weightReturnsPredictableOneBasedIndex() {
        DefaultExpressionService service = expressionService(new RecordingEconomy());

        ExpressionResult result = service.evaluate(ExpressionContext.empty(), "{weight:100:10:20:10}");

        assertTrue(result.isSuccess());
        assertEquals("2", result.getValue());
    }

    @Test
    public void numericProvidersRejectNonFiniteInputsAndResults() {
        DefaultExpressionService service = expressionService(new RecordingEconomy());
        String[] expressions = new String[]{
                "{min:NaN:1}",
                "{max:Infinity:1}",
                "{randomDouble:1.0E309:2}",
                "{randomDouble:-1.7976931348623157E308:1.7976931348623157E308}",
                "{weight:1.0E309:1}",
                "{formula:huge * 2}"
        };
        ExpressionContext context = ExpressionContext.builder()
                .value("huge", String.valueOf(Double.MAX_VALUE))
                .build();

        for (String expression : expressions) {
            ExpressionResult result = service.evaluate(context, expression);

            assertFalse("expression should be rejected: " + expression, result.isSuccess());
            assertTrue("message should mention non-finite number: " + expression,
                    result.getMessage().contains("finite"));
        }
    }

    @Test
    public void balanceRejectsNonFiniteEconomyValues() {
        RecordingEconomy economy = new RecordingEconomy();
        economy.balance = Double.POSITIVE_INFINITY;
        DefaultExpressionService service = expressionService(economy);
        ExpressionContext context = ExpressionContext.builder().playerId(PLAYER_ID).build();

        ExpressionResult result = service.evaluate(context, "{balance:vault}");

        assertFalse(result.isSuccess());
        assertTrue(result.getMessage().contains("finite"));
    }

    @Test
    public void nestedExpressionRespectsMaxDepth() {
        DefaultExpressionService service = expressionService(new RecordingEconomy());
        service.configure(true, 0, 4096);

        ExpressionResult result = service.evaluate(ExpressionContext.empty(), "{formula:{min:1:2}+1}");

        assertFalse(result.isSuccess());
        assertTrue(result.getMessage().contains("max depth"));
    }

    @Test
    public void balanceAndHasPreserveTypedCurrencyReference() {
        RecordingEconomy economy = new RecordingEconomy();
        economy.balance = 25.0D;
        DefaultExpressionService service = expressionService(economy);
        ExpressionContext context = ExpressionContext.builder().playerId(PLAYER_ID).build();

        ExpressionResult balance = service.evaluate(context, "{balance:player_currency:点券}");
        assertEquals("player_currency:点券", economy.lastCurrencyKey);
        ExpressionResult has = service.evaluate(context, "{has:player_currency:点券:20}");
        assertEquals("player_currency:点券", economy.lastCurrencyKey);
        ExpressionResult lacks = service.evaluate(context, "{has:vault:30}");

        assertTrue(balance.isSuccess());
        assertEquals("25", balance.getValue());
        assertTrue(has.isSuccess());
        assertEquals("true", has.getValue());
        assertTrue(lacks.isSuccess());
        assertEquals("false", lacks.getValue());
    }

    @Test
    public void hasExpressionRejectsInvalidEconomyAmountBeforeServiceCall() {
        RecordingEconomy economy = new RecordingEconomy();
        economy.balance = Double.POSITIVE_INFINITY;
        DefaultExpressionService service = expressionService(economy);
        ExpressionContext context = ExpressionContext.builder().playerId(PLAYER_ID).build();

        ExpressionResult result = service.evaluate(context, "{has:vault:NaN}");

        assertFalse(result.isSuccess());
        assertTrue(result.getMessage().contains("invalid amount"));
        assertEquals(0, economy.hasCalls);
    }

    private DefaultExpressionService expressionService(EconomyService economy) {
        DefaultExpressionService service = new DefaultExpressionService(economy, new NoopPlaceholders(), new Random(1L));
        service.configure(true, 8, 4096);
        return service;
    }

    private static final class NoopPlaceholders implements PlaceholderService {
        @Override
        public boolean isAvailable() {
            return false;
        }

        @Override
        public String parse(org.bukkit.entity.Player player, String text) {
            return text;
        }

        @Override
        public List<String> parseList(org.bukkit.entity.Player player, List<String> lines) {
            return lines == null ? Collections.<String>emptyList() : lines;
        }

        @Override
        public String statusMessage() {
            return "test";
        }
    }

    private static final class RecordingEconomy implements EconomyService {
        private double balance;
        private String lastCurrencyKey;
        private int hasCalls;

        @Override
        public boolean isAvailable(CurrencyRef currency) {
            return true;
        }

        @Override
        public List<String> availableProviders() {
            return Arrays.asList("vault", "player_points", "player_currency");
        }

        @Override
        public double getBalance(OfflinePlayer player, CurrencyRef currency) {
            return balance;
        }

        @Override
        public double getBalance(UUID playerId, CurrencyRef currency) {
            lastCurrencyKey = currency.key();
            return balance;
        }

        @Override
        public boolean has(OfflinePlayer player, CurrencyRef currency, double amount) {
            hasCalls++;
            return balance >= amount;
        }

        @Override
        public boolean has(UUID playerId, CurrencyRef currency, double amount) {
            hasCalls++;
            lastCurrencyKey = currency.key();
            return balance >= amount;
        }

        @Override
        public EconomyResult withdraw(OfflinePlayer player, CurrencyRef currency, double amount, String reason) {
            return EconomyResult.failure(currency.key(), "unused", balance, balance);
        }

        @Override
        public EconomyResult withdraw(UUID playerId, CurrencyRef currency, double amount, String reason) {
            return EconomyResult.failure(currency.key(), "unused", balance, balance);
        }

        @Override
        public EconomyResult deposit(OfflinePlayer player, CurrencyRef currency, double amount, String reason) {
            return EconomyResult.failure(currency.key(), "unused", balance, balance);
        }

        @Override
        public EconomyResult deposit(UUID playerId, CurrencyRef currency, double amount, String reason) {
            return EconomyResult.failure(currency.key(), "unused", balance, balance);
        }

        @Override
        public EconomyResult set(OfflinePlayer player, CurrencyRef currency, double amount, String reason) {
            return EconomyResult.failure(currency.key(), "unused", balance, balance);
        }

        @Override
        public EconomyResult set(UUID playerId, CurrencyRef currency, double amount, String reason) {
            return EconomyResult.failure(currency.key(), "unused", balance, balance);
        }

        @Override
        public String format(CurrencyRef currency, double amount) {
            return String.valueOf(amount);
        }

        @Override
        public String statusMessage() {
            return "test";
        }
    }
}
