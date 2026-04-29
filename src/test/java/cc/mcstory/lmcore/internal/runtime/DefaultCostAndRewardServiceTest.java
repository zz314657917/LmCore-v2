package cc.mcstory.lmcore.internal.runtime;

import cc.mcstory.lmcore.api.ActionResult;
import cc.mcstory.lmcore.api.CostRequest;
import cc.mcstory.lmcore.api.CostService;
import cc.mcstory.lmcore.api.CostStep;
import cc.mcstory.lmcore.api.CurrencyRef;
import cc.mcstory.lmcore.api.EconomyResult;
import cc.mcstory.lmcore.api.EconomyService;
import cc.mcstory.lmcore.api.ExpressionContext;
import cc.mcstory.lmcore.api.ItemGiveResult;
import cc.mcstory.lmcore.api.ItemLibraryProvider;
import cc.mcstory.lmcore.api.ItemResolveResult;
import cc.mcstory.lmcore.api.ItemService;
import cc.mcstory.lmcore.api.PlaceholderService;
import cc.mcstory.lmcore.api.RewardRequest;
import cc.mcstory.lmcore.api.RewardService;
import cc.mcstory.lmcore.api.RewardStep;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class DefaultCostAndRewardServiceTest {
    private static final UUID PLAYER_ID = UUID.fromString("00000000-0000-0000-0000-000000000777");

    @Test
    public void costValidateDoesNotWithdrawAndChargeWithdrawsWithTrace() {
        MutableEconomy economy = new MutableEconomy(100.0D);
        CostService costs = new DefaultCostService(actionService(economy, new NoopItems()));
        ExpressionContext context = ExpressionContext.builder()
                .playerId(PLAYER_ID)
                .value("level", "2")
                .build();
        CostRequest request = CostRequest.of(
                "lmshop",
                "buy",
                "trace-cost-1",
                Collections.singletonList(CostStep.withdraw(CurrencyRef.vault(), "{formula:10 * level}"))
        );

        ActionResult validate = costs.validate(context, request);
        assertTrue(validate.isSuccess());
        assertEquals(100.0D, economy.balance, 0.001D);
        assertEquals(0, economy.withdrawCalls);

        ActionResult charge = costs.charge(context, request);
        assertTrue(charge.isSuccess());
        assertEquals(80.0D, economy.balance, 0.001D);
        assertEquals(1, economy.withdrawCalls);
        assertEquals("lmshop:buy:trace-cost-1", economy.lastReason);
    }

    @Test
    public void rewardGrantDepositsAndGivesItemWithTrace() {
        MutableEconomy economy = new MutableEconomy(10.0D);
        RecordingItems items = new RecordingItems();
        RewardService rewards = new DefaultRewardService(actionService(economy, items));
        Player player = player();
        ExpressionContext context = ExpressionContext.builder()
                .player(player)
                .value("bonus", "15")
                .build();
        RewardRequest request = RewardRequest.of(
                "lmloot",
                "draw",
                "trace-reward-1",
                Arrays.asList(
                        RewardStep.deposit(CurrencyRef.playerPoints(), "{formula:bonus + 5}"),
                        RewardStep.giveItem("mm-test_reward")
                )
        );

        ActionResult validate = rewards.validate(context, request);
        assertTrue(validate.isSuccess());
        assertEquals(10.0D, economy.balance, 0.001D);
        assertEquals(0, economy.depositCalls);
        assertEquals(0, items.giveCalls);

        ActionResult grant = rewards.grant(context, request);
        assertTrue(grant.isSuccess());
        assertEquals(30.0D, economy.balance, 0.001D);
        assertEquals(1, economy.depositCalls);
        assertEquals("lmloot:draw:trace-reward-1", economy.lastReason);
        assertEquals(2, items.resolveCalls);
        assertEquals(1, items.giveCalls);
        assertEquals("mm-test_reward", items.lastExpression);
    }

    private DefaultActionService actionService(EconomyService economy, ItemService items) {
        DefaultExpressionService expressions = new DefaultExpressionService(economy, new NoopPlaceholders(), new Random(1L));
        expressions.configure(true, 8, 4096);
        return new DefaultActionService(expressions, economy, items, true);
    }

    private Player player() {
        return (Player) Proxy.newProxyInstance(
                DefaultCostAndRewardServiceTest.class.getClassLoader(),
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

        @Override
        public ItemResolveResult resolveLibraryItem(Player player, String expression) {
            return ItemResolveResult.failure(ItemLibraryProvider.MYTHIC_MOBS, "", 0, "not implemented");
        }

        @Override
        public ItemGiveResult giveLibraryItem(Player player, String expression) {
            return ItemGiveResult.failure(ItemLibraryProvider.MYTHIC_MOBS, "", expression, 0, "not implemented");
        }
    }

    private static final class RecordingItems extends NoopItems {
        private int resolveCalls;
        private int giveCalls;
        private String lastExpression;

        @Override
        public ItemResolveResult resolveLibraryItem(Player player, String expression) {
            resolveCalls++;
            lastExpression = expression;
            return ItemResolveResult.success(ItemLibraryProvider.MYTHIC_MOBS, "test_reward", 1, Collections.<ItemStack>emptyList());
        }

        @Override
        public ItemGiveResult giveLibraryItem(Player player, String expression) {
            giveCalls++;
            lastExpression = expression;
            return ItemGiveResult.success(ItemLibraryProvider.MYTHIC_MOBS, "test_reward", expression, 1, 1, 0, "ok");
        }
    }

    private static final class MutableEconomy implements EconomyService {
        private double balance;
        private int withdrawCalls;
        private int depositCalls;
        private String lastReason;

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
            return balance >= amount;
        }

        @Override
        public boolean has(UUID playerId, CurrencyRef currency, double amount) {
            return balance >= amount;
        }

        @Override
        public EconomyResult withdraw(OfflinePlayer player, CurrencyRef currency, double amount, String reason) {
            return withdraw(player == null ? null : player.getUniqueId(), currency, amount, reason);
        }

        @Override
        public EconomyResult withdraw(UUID playerId, CurrencyRef currency, double amount, String reason) {
            withdrawCalls++;
            lastReason = reason;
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
            lastReason = reason;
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
            return amount + " " + currency.key();
        }

        @Override
        public String statusMessage() {
            return "test";
        }
    }
}
