package cc.mcstory.lmcore.internal.runtime;

import cc.mcstory.lmcore.api.ActionRequest;
import cc.mcstory.lmcore.api.ActionResult;
import cc.mcstory.lmcore.api.ActionStep;
import cc.mcstory.lmcore.api.CurrencyRef;
import cc.mcstory.lmcore.api.EconomyResult;
import cc.mcstory.lmcore.api.EconomyService;
import cc.mcstory.lmcore.api.ExpressionContext;
import cc.mcstory.lmcore.api.ExpressionResult;
import cc.mcstory.lmcore.api.ExpressionService;
import cc.mcstory.lmcore.api.ItemGiveResult;
import cc.mcstory.lmcore.api.ItemLibraryProvider;
import cc.mcstory.lmcore.api.ItemResolveResult;
import cc.mcstory.lmcore.api.ItemService;
import cc.mcstory.lmcore.api.PlaceholderService;
import cc.mcstory.lmcore.api.RuleRequest;
import cc.mcstory.lmcore.api.RuleResult;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.Test;

import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class DefaultRuleAndActionServiceTest {
    private static final UUID PLAYER_ID = UUID.fromString("00000000-0000-0000-0000-000000000654");

    @Test
    public void permissionRuleFailsWithStableReasonWhenPlayerMissing() {
        DefaultRuleService rules = new DefaultRuleService(expressionService(new MutableEconomy(100.0D)));

        RuleResult result = rules.evaluate(ExpressionContext.empty(), RuleRequest.permission("vip.use"));

        assertFalse(result.isSuccess());
        assertEquals("permission:vip.use", result.getOriginalInput());
        assertTrue(result.getMessage().contains("player is required"));
    }

    @Test
    public void balanceRuleUsesExpressionAmountAndCurrencyRef() {
        DefaultRuleService rules = new DefaultRuleService(expressionService(new MutableEconomy(100.0D)));
        ExpressionContext context = ExpressionContext.builder()
                .playerId(PLAYER_ID)
                .value("level", "2")
                .build();

        RuleResult result = rules.evaluate(context, RuleRequest.balance(CurrencyRef.vault(), "{formula:20 * level}"));

        assertTrue(result.isSuccess());
        assertEquals("balance:vault:{formula:20 * level}", result.getOriginalInput());
    }

    @Test
    public void validateDoesNotMutateAndExecuteMutatesOnlyAfterValidation() {
        MutableEconomy economy = new MutableEconomy(100.0D);
        DefaultActionService actions = new DefaultActionService(
                expressionService(economy),
                economy,
                new NoopItems(),
                true
        );
        ExpressionContext context = ExpressionContext.builder().playerId(PLAYER_ID).build();
        ActionRequest request = ActionRequest.of(
                "unit-test",
                "buy",
                "trace-1",
                Collections.singletonList(ActionStep.withdraw(CurrencyRef.vault(), "{formula:10 * 2}"))
        );

        ActionResult validate = actions.validate(context, request);
        assertTrue(validate.isSuccess());
        assertEquals(100.0D, economy.balance, 0.001D);
        assertEquals(0, economy.withdrawCalls);

        ActionResult execute = actions.execute(context, request);
        assertTrue(execute.isSuccess());
        assertEquals(80.0D, economy.balance, 0.001D);
        assertEquals(1, economy.withdrawCalls);
    }

    @Test
    public void executeStopsBeforeMutationWhenValidationFails() {
        MutableEconomy economy = new MutableEconomy(5.0D);
        DefaultActionService actions = new DefaultActionService(
                expressionService(economy),
                economy,
                new NoopItems(),
                true
        );
        ExpressionContext context = ExpressionContext.builder().playerId(PLAYER_ID).build();
        ActionRequest request = ActionRequest.of(
                "unit-test",
                "buy",
                "trace-2",
                Collections.singletonList(ActionStep.withdraw(CurrencyRef.vault(), "10"))
        );

        ActionResult result = actions.execute(context, request);

        assertFalse(result.isSuccess());
        assertEquals(5.0D, economy.balance, 0.001D);
        assertEquals(0, economy.withdrawCalls);
    }

    @Test
    public void executeRechecksResolvedDynamicAmountBeforeMutating() {
        MutableEconomy economy = new MutableEconomy(100.0D);
        DefaultActionService actions = new DefaultActionService(
                new SequenceExpressionService("5", "-5"),
                economy,
                new NoopItems(),
                true
        );
        ExpressionContext context = ExpressionContext.builder().playerId(PLAYER_ID).build();
        ActionRequest request = ActionRequest.of(
                "unit-test",
                "buy",
                "trace-dynamic",
                Collections.singletonList(ActionStep.withdraw(CurrencyRef.vault(), "{dynamic}"))
        );

        ActionResult result = actions.execute(context, request);

        assertFalse(result.isSuccess());
        assertTrue(result.getMessage().contains("invalid amount"));
        assertEquals(100.0D, economy.balance, 0.001D);
        assertEquals(0, economy.withdrawCalls);
    }

    @Test
    public void validateRejectsNonFiniteAndOutOfRangeEconomyAmounts() {
        String[] invalidAmounts = new String[]{
                "NaN",
                "Infinity",
                "+Infinity",
                "-Infinity",
                "-0.0",
                "1.0E309",
                "1000000000000.01"
        };
        for (String invalidAmount : invalidAmounts) {
            MutableEconomy economy = new MutableEconomy(1000000000000000.0D);
            DefaultActionService actions = new DefaultActionService(
                    expressionService(economy),
                    economy,
                    new NoopItems(),
                    true
            );
            ExpressionContext context = ExpressionContext.builder().playerId(PLAYER_ID).build();
            ActionRequest request = ActionRequest.of(
                    "unit-test",
                    "buy",
                    "trace-invalid-" + invalidAmount,
                    Collections.singletonList(ActionStep.withdraw(CurrencyRef.vault(), invalidAmount))
            );

            ActionResult result = actions.validate(context, request);

            assertFalse("amount should be rejected: " + invalidAmount, result.isSuccess());
            assertTrue("message should explain invalid amount: " + invalidAmount,
                    result.getMessage().contains("invalid amount"));
            assertEquals("has should not be called for rejected amount: " + invalidAmount, 0, economy.hasCalls);
            assertEquals(0, economy.withdrawCalls);
            assertEquals(0, economy.depositCalls);
        }
    }

    @Test
    public void scientificNotationWithinLimitIsAccepted() {
        MutableEconomy economy = new MutableEconomy(150.0D);
        DefaultActionService actions = new DefaultActionService(
                expressionService(economy),
                economy,
                new NoopItems(),
                true
        );
        ExpressionContext context = ExpressionContext.builder().playerId(PLAYER_ID).build();
        ActionRequest request = ActionRequest.of(
                "unit-test",
                "buy",
                "trace-scientific",
                Collections.singletonList(ActionStep.withdraw(CurrencyRef.vault(), "1e2"))
        );

        ActionResult result = actions.execute(context, request);

        assertTrue(result.isSuccess());
        assertEquals(50.0D, economy.balance, 0.001D);
        assertEquals(1, economy.withdrawCalls);
    }

    @Test
    public void executeRefundsWithdrawalsWhenLaterRewardFails() {
        MutableEconomy economy = new MutableEconomy(100.0D);
        DefaultActionService actions = new DefaultActionService(
                expressionService(economy),
                economy,
                new ResolveThenFailItems(),
                true
        );
        ExpressionContext context = ExpressionContext.builder().player(player()).build();
        ActionRequest request = ActionRequest.of(
                "unit-test",
                "reward",
                "trace-3",
                java.util.Arrays.asList(
                        ActionStep.withdraw(CurrencyRef.vault(), "20"),
                        ActionStep.giveItem("mm-missing")
                )
        );

        ActionResult result = actions.execute(context, request);

        assertFalse(result.isSuccess());
        assertEquals(100.0D, economy.balance, 0.001D);
        assertEquals(1, economy.withdrawCalls);
        assertEquals(1, economy.depositCalls);
    }

    private DefaultExpressionService expressionService(EconomyService economy) {
        DefaultExpressionService service = new DefaultExpressionService(economy, new NoopPlaceholders(), new Random(1L));
        service.configure(true, 8, 4096);
        return service;
    }

    private Player player() {
        return (Player) Proxy.newProxyInstance(
                DefaultRuleAndActionServiceTest.class.getClassLoader(),
                new Class<?>[]{Player.class},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        if ("getUniqueId".equals(method.getName())) {
                            return PLAYER_ID;
                        }
                        if ("getName".equals(method.getName())) {
                            return "Tester";
                        }
                        Class<?> returnType = method.getReturnType();
                        if (returnType == boolean.class) {
                            return false;
                        }
                        if (returnType == int.class) {
                            return 0;
                        }
                        if (returnType == double.class) {
                            return 0.0D;
                        }
                        return null;
                    }
                }
        );
    }

    private static final class NoopPlaceholders implements PlaceholderService {
        @Override
        public boolean isAvailable() {
            return false;
        }

        @Override
        public String parse(Player player, String text) {
            return text;
        }

        @Override
        public List<String> parseList(Player player, List<String> lines) {
            return lines == null ? Collections.<String>emptyList() : lines;
        }

        @Override
        public String statusMessage() {
            return "test";
        }
    }

    private static class NoopItems implements ItemService {
        @Override
        public cc.mcstory.lmcore.api.CoreItemBuilder builder(Material material) {
            return new cc.mcstory.lmcore.api.CoreItemBuilder(material);
        }

        @Override
        public cc.mcstory.lmcore.api.CoreItemBuilder builder(Material material, int amount) {
            return new cc.mcstory.lmcore.api.CoreItemBuilder(material, amount);
        }

        @Override
        public cc.mcstory.lmcore.api.CoreItemBuilder builder(Material material, int amount, short durability) {
            return new cc.mcstory.lmcore.api.CoreItemBuilder(material, amount, durability);
        }

        @Override
        public cc.mcstory.lmcore.api.CoreItemBuilder builder(ItemStack itemStack) {
            return new cc.mcstory.lmcore.api.CoreItemBuilder(itemStack);
        }

        @Override
        public ItemStack emptySlot() {
            return null;
        }

        @Override
        public ItemStack playerHead(String playerName, String displayName, List<String> lore) {
            return null;
        }

        @Override
        public ItemStack playerHead(UUID uuid, String displayName, List<String> lore) {
            return null;
        }
    }

    private static final class ResolveThenFailItems extends NoopItems {
        @Override
        public ItemResolveResult resolveLibraryItem(Player player, String expression) {
            return ItemResolveResult.success(ItemLibraryProvider.MYTHIC_MOBS, "missing", 1, Collections.<ItemStack>emptyList());
        }

        @Override
        public ItemGiveResult giveLibraryItem(Player player, String expression) {
            return ItemGiveResult.failure(ItemLibraryProvider.MYTHIC_MOBS, "missing", expression, 1, "give failed");
        }
    }

    private static final class SequenceExpressionService implements ExpressionService {
        private final String[] values;
        private int index;

        private SequenceExpressionService(String... values) {
            this.values = values;
        }

        @Override
        public ExpressionResult evaluate(ExpressionContext context, String expression) {
            String value = values[Math.min(index, values.length - 1)];
            index++;
            return ExpressionResult.success(expression, value);
        }

        @Override
        public ExpressionResult render(ExpressionContext context, String text) {
            return evaluate(context, text);
        }

        @Override
        public void registerProvider(cc.mcstory.lmcore.api.ValueProvider provider) {
        }

        @Override
        public boolean unregisterProvider(String name) {
            return false;
        }

        @Override
        public String statusMessage() {
            return "test";
        }
    }

    private static final class MutableEconomy implements EconomyService {
        private double balance;
        private int hasCalls;
        private int withdrawCalls;
        private int depositCalls;

        private MutableEconomy(double balance) {
            this.balance = balance;
        }

        @Override
        public boolean isAvailable(CurrencyRef currency) {
            return true;
        }

        @Override
        public List<String> availableProviders() {
            return Collections.singletonList("vault");
        }

        @Override
        public double getBalance(OfflinePlayer player, CurrencyRef currency) {
            return balance;
        }

        @Override
        public double getBalance(UUID playerId, CurrencyRef currency) {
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
            return balance >= amount;
        }

        @Override
        public EconomyResult withdraw(OfflinePlayer player, CurrencyRef currency, double amount, String reason) {
            return withdraw(player == null ? null : player.getUniqueId(), currency, amount, reason);
        }

        @Override
        public EconomyResult withdraw(UUID playerId, CurrencyRef currency, double amount, String reason) {
            withdrawCalls++;
            double before = balance;
            if (balance < amount) {
                return EconomyResult.failure(currency.key(), "insufficient balance", before, balance);
            }
            balance -= amount;
            return EconomyResult.success(currency.key(), "success", before, balance);
        }

        @Override
        public EconomyResult deposit(OfflinePlayer player, CurrencyRef currency, double amount, String reason) {
            return deposit(player == null ? null : player.getUniqueId(), currency, amount, reason);
        }

        @Override
        public EconomyResult deposit(UUID playerId, CurrencyRef currency, double amount, String reason) {
            depositCalls++;
            double before = balance;
            balance += amount;
            return EconomyResult.success(currency.key(), "success", before, balance);
        }

        @Override
        public EconomyResult set(OfflinePlayer player, CurrencyRef currency, double amount, String reason) {
            return set(player == null ? null : player.getUniqueId(), currency, amount, reason);
        }

        @Override
        public EconomyResult set(UUID playerId, CurrencyRef currency, double amount, String reason) {
            double before = balance;
            balance = amount;
            return EconomyResult.success(currency.key(), "success", before, balance);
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
