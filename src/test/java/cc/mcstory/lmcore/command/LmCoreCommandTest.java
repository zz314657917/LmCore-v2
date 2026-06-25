package cc.mcstory.lmcore.command;

import cc.mcstory.lmcore.api.AiService;
import cc.mcstory.lmcore.api.ActionRequest;
import cc.mcstory.lmcore.api.ActionResult;
import cc.mcstory.lmcore.api.ActionService;
import cc.mcstory.lmcore.api.ActionStepResult;
import cc.mcstory.lmcore.api.ChatService;
import cc.mcstory.lmcore.api.ChatPlayerChatSelftestResult;
import cc.mcstory.lmcore.api.ChatSelftestResult;
import cc.mcstory.lmcore.api.ChatMessageType;
import cc.mcstory.lmcore.api.CompatService;
import cc.mcstory.lmcore.api.CostRequest;
import cc.mcstory.lmcore.api.CostService;
import cc.mcstory.lmcore.api.DatabaseRegistryService;
import cc.mcstory.lmcore.api.DatabaseService;
import cc.mcstory.lmcore.api.DiagnosticsService;
import cc.mcstory.lmcore.api.EconomyService;
import cc.mcstory.lmcore.api.EconomyResult;
import cc.mcstory.lmcore.api.ExecutionRequest;
import cc.mcstory.lmcore.api.ExecutionResult;
import cc.mcstory.lmcore.api.ExecutionService;
import cc.mcstory.lmcore.api.ExecutionStepResult;
import cc.mcstory.lmcore.api.ExpressionContext;
import cc.mcstory.lmcore.api.ExpressionResult;
import cc.mcstory.lmcore.api.ExpressionService;
import cc.mcstory.lmcore.api.ItemGiveResult;
import cc.mcstory.lmcore.api.ItemLibraryProvider;
import cc.mcstory.lmcore.api.ItemResolveResult;
import cc.mcstory.lmcore.api.ItemService;
import cc.mcstory.lmcore.api.MessageService;
import cc.mcstory.lmcore.api.PlaceholderService;
import cc.mcstory.lmcore.api.PlayerCurrencyService;
import cc.mcstory.lmcore.api.PlayerDirectoryService;
import cc.mcstory.lmcore.api.PlayerStateHandle;
import cc.mcstory.lmcore.api.PlayerStateLoadState;
import cc.mcstory.lmcore.api.PlayerStateSaveResult;
import cc.mcstory.lmcore.api.PlayerStateSelftestResult;
import cc.mcstory.lmcore.api.PlayerStateStore;
import cc.mcstory.lmcore.api.PlayerStateSyncOptions;
import cc.mcstory.lmcore.api.PlayerStateSyncService;
import cc.mcstory.lmcore.api.RedisEventEnvelope;
import cc.mcstory.lmcore.api.RedisEventHandler;
import cc.mcstory.lmcore.api.RedisEventService;
import cc.mcstory.lmcore.api.RedisSubscription;
import cc.mcstory.lmcore.api.RewardRequest;
import cc.mcstory.lmcore.api.RewardService;
import cc.mcstory.lmcore.api.RuleRequest;
import cc.mcstory.lmcore.api.RuleResult;
import cc.mcstory.lmcore.api.RuleService;
import cc.mcstory.lmcore.api.SchedulerService;
import cc.mcstory.lmcore.api.ServerIdentityService;
import cc.mcstory.lmcore.api.ValueProvider;
import cc.mcstory.lmcore.api.CurrencyRef;
import cc.mcstory.lmcore.internal.CoreLifecycle;
import cc.mcstory.lmcore.internal.playerstate.PlayerStateTransferBarrierStatus;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class LmCoreCommandTest {
    private static final UUID PLAYER_ID = UUID.fromString("00000000-0000-0000-0000-000000000123");

    @Test
    public void commandEntryPointIsRouterBackedByContext() {
        boolean hasContext = false;
        for (Field field : LmCoreCommand.class.getDeclaredFields()) {
            String fieldType = field.getType().getName();
            if ("cc.mcstory.lmcore.command.LmCoreCommandContext".equals(fieldType)) {
                hasContext = true;
            }
            assertTrue("LmCoreCommand should not keep direct dependency field: " + field.getName(),
                    !fieldType.startsWith("cc.mcstory.lmcore.api.")
                            && !fieldType.startsWith("cc.mcstory.lmcore.internal.")
                            && !"org.bukkit.plugin.java.JavaPlugin".equals(fieldType));
        }
        assertTrue("LmCoreCommand should route through LmCoreCommandContext", hasContext);
    }

    @Test
    public void permissionDeniedMessageIsUnchanged() {
        CapturingMessages messages = new CapturingMessages();
        LmCoreCommand command = command(messages, new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                0
        ));

        command.onCommand(sender(false), null, "lmcore", new String[]{"status"});

        assertEquals(Collections.singletonList("&c你没有权限执行这个命令。"), messages.lines);
    }

    @Test
    public void unknownCommandPrintsSameOutputAsHelp() {
        CapturingMessages helpMessages = new CapturingMessages();
        LmCoreCommand helpCommand = command(helpMessages, new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                0
        ));
        CapturingMessages unknownMessages = new CapturingMessages();
        LmCoreCommand unknownCommand = command(unknownMessages, new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                0
        ));

        helpCommand.onCommand(sender(true), null, "lmcore", new String[]{"help"});
        unknownCommand.onCommand(sender(true), null, "lmcore", new String[]{"missing"});

        assertEquals(helpMessages.lines, unknownMessages.lines);
    }

    @Test
    public void topLevelTabCompleteOrderIsUnchanged() {
        LmCoreCommand command = command(new CapturingMessages(), new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                0
        ));

        List<String> completions = command.onTabComplete(sender(true), null, "lmcore", new String[]{""});

        assertEquals(Arrays.asList("status", "redis", "deps", "reload", "cleanlogs", "playerstate", "chat", "item", "economy", "runtime", "testdb", "testai", "help"), completions);
    }

    @Test
    public void playerStateStatusCommandPrintsDiagnostics() {
        CapturingMessages messages = new CapturingMessages();
        LmCoreCommand command = command(messages, new TestPlayerStates(
                Arrays.asList("LmSkillView/skill-upgrade-levels local=READY | db-owner=server-a"),
                Collections.<String>emptyList(),
                0
        ));

        command.onCommand(sender(true), null, "lmcore", new String[]{
                "playerstate",
                "status",
                PLAYER_ID.toString()
        });

        String output = messages.lines.toString();
        assertTrue(output.contains("正在查询玩家状态"));
        assertTrue(output.contains("LmSkillView/skill-upgrade-levels local=READY | db-owner=server-a"));
    }

    @Test
    public void playerStateReaperCommandReportsExpiredCount() {
        CapturingMessages messages = new CapturingMessages();
        LmCoreCommand command = command(messages, new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                2
        ));

        command.onCommand(sender(true), null, "lmcore", new String[]{
                "playerstate",
                "reaper",
                "run"
        });

        assertTrue(messages.lines.toString().contains("已标记 2 个过期 transfer intent"));
    }

    @Test
    public void playerStateSchemaCommandPrintsSchemaDiagnostics() {
        CapturingMessages messages = new CapturingMessages();
        LmCoreCommand command = command(messages, new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                Arrays.asList("lmcore_player_state_session: columns=ok, primary-key=PLUGIN_KEY,STATE_KEY,PLAYER_UUID"),
                0
        ));

        command.onCommand(sender(true), null, "lmcore", new String[]{
                "playerstate",
                "schema"
        });

        String output = messages.lines.toString();
        assertTrue(output.contains("正在检查 player-state schema"));
        assertTrue(output.contains("lmcore_player_state_session: columns=ok"));
    }

    @Test
    public void playerStateSelftestCommandReportsPass() {
        CapturingMessages messages = new CapturingMessages();
        LmCoreCommand command = command(messages, new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                0,
                new PlayerStateSelftestResult(
                        true,
                        PlayerStateLoadState.READY,
                        PlayerStateSaveResult.SUCCESS,
                        true,
                        true,
                        true,
                        true,
                        "LmCore",
                        "lmcore-selftest",
                        "marker-1",
                        42,
                        null
                )
        ));

        command.onCommand(sender(true), null, "lmcore", new String[]{
                "playerstate",
                "selftest",
                PLAYER_ID.toString()
        });

        String output = messages.lines.toString();
        assertTrue(output.contains("PlayerState selftest PASS"));
        assertTrue(output.contains("ensure=READY"));
        assertTrue(output.contains("save=SUCCESS"));
        assertTrue(output.contains("flush=true"));
        assertTrue(output.contains("release=true"));
        assertTrue(output.contains("persisted=true"));
        assertTrue(output.contains("cleanup=true"));
    }

    @Test
    public void playerStateSelftestCommandReportsFailure() {
        CapturingMessages messages = new CapturingMessages();
        LmCoreCommand command = command(messages, new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                0,
                new PlayerStateSelftestResult(
                        false,
                        PlayerStateLoadState.FAILED,
                        null,
                        false,
                        false,
                        false,
                        true,
                        "LmCore",
                        "lmcore-selftest",
                        "marker-2",
                        0,
                        "database unavailable"
                )
        ));

        command.onCommand(sender(true), null, "lmcore", new String[]{
                "playerstate",
                "selftest",
                PLAYER_ID.toString()
        });

        String output = messages.lines.toString();
        assertTrue(output.contains("PlayerState selftest FAIL"));
        assertTrue(output.contains("ensure=FAILED"));
        assertTrue(output.contains("error=database unavailable"));
    }

    @Test
    public void statusCommandPrintsTransferBarrierRisk() {
        CapturingMessages messages = new CapturingMessages();
        LmCoreCommand command = command(
                messages,
                new TestPlayerStates(
                        Collections.<String>emptyList(),
                        Collections.<String>emptyList(),
                        0
                ),
                new TestBarrierStatus(Arrays.asList(
                        "详细状态: disabled, server.proxy-bridge shared secret is shorter than 32 UTF-8 bytes",
                        "风险提示: PROXY_BARRIER_SECRET_INVALID"
                ))
        );

        command.onCommand(sender(true), null, "lmcore", new String[]{"status"});

        String output = messages.lines.toString();
        assertTrue(output.contains("玩家状态转服屏障"));
        assertTrue(output.contains("PROXY_BARRIER_SECRET_INVALID"));
    }

    @Test
    public void statusCommandPrintsRuntimeCompatibilityContract() {
        CapturingMessages messages = new CapturingMessages();
        LmCoreCommand command = command(
                messages,
                new TestPlayerStates(
                        Collections.<String>emptyList(),
                        Collections.<String>emptyList(),
                        0
                ),
                null,
                stub(ItemService.class),
                stub(ExpressionService.class),
                new TestServerIdentityService("cell-06", "survival", "Cell 06",
                        "source=waterfall-bridge, bridge-enabled=true, endpoint=127.0.0.1:19132, server-id=cell-06, server-group=survival, last-error=none"),
                new TestPlayerDirectoryService("bridge available, endpoint=127.0.0.1:19132, count=2"));

        command.onCommand(sender(true), null, "lmcore", new String[]{"status"});

        String output = messages.lines.toString();
        assertTrue(output.contains("运行兼容"));
        assertTrue(output.contains("Plugin bytecode target"));
        assertTrue(output.contains("Java 8"));
        assertTrue(output.contains("single-jar dual-version"));
        assertTrue(output.contains("Proxy bridge identity"));
        assertTrue(output.contains("readiness=ready"));
        assertTrue(output.contains("server=cell-06/survival"));
        assertTrue(output.contains("Proxy bridge player directory"));
    }

    @Test
    public void redisSelftestPublishesAndReceivesMatchingEnvelope() {
        CapturingMessages messages = new CapturingMessages();
        ImmediateScheduler scheduler = new ImmediateScheduler();
        TestRedisEventService redis = new TestRedisEventService(true, true, scheduler);
        LmCoreCommand command = command(
                messages,
                new TestPlayerStates(
                        Collections.<String>emptyList(),
                        Collections.<String>emptyList(),
                        0
                ),
                null,
                stub(ItemService.class),
                stub(ExpressionService.class),
                new TestServerIdentityService("cell-06", "survival", "Cell 06", "test"),
                stub(PlayerDirectoryService.class),
                redis,
                scheduler);

        command.onCommand(sender(true), null, "lmcore", new String[]{"redis", "selftest", "lmcore.selftest.test"});

        String output = messages.lines.toString();
        assertTrue(output.contains("Redis selftest started"));
        assertTrue(output.contains("Redis selftest PASS"));
        assertTrue(output.contains("topic=lmcore.selftest.test"));
        assertTrue(output.contains("server=cell-06"));
        assertTrue(output.contains("received=true"));
        assertEquals("lmcore.selftest.test", redis.published.topic());
        assertEquals("cell-06", redis.published.targetServerId());
        assertTrue(redis.subscription.closed());
    }

    @Test
    public void redisSelftestReportsDisabledBeforePublishing() {
        CapturingMessages messages = new CapturingMessages();
        ImmediateScheduler scheduler = new ImmediateScheduler();
        TestRedisEventService redis = new TestRedisEventService(false, true, scheduler);
        LmCoreCommand command = command(
                messages,
                new TestPlayerStates(
                        Collections.<String>emptyList(),
                        Collections.<String>emptyList(),
                        0
                ),
                null,
                stub(ItemService.class),
                stub(ExpressionService.class),
                stub(ServerIdentityService.class),
                stub(PlayerDirectoryService.class),
                redis,
                scheduler);

        command.onCommand(sender(true), null, "lmcore", new String[]{"redis", "selftest"});

        String output = messages.lines.toString();
        assertTrue(output.contains("Redis selftest FAIL: redis disabled"));
        assertEquals(null, redis.published);
    }

    @Test
    public void redisSelftestReportsTimeoutAndClosesSubscription() {
        CapturingMessages messages = new CapturingMessages();
        ImmediateScheduler scheduler = new ImmediateScheduler();
        TestRedisEventService redis = new TestRedisEventService(true, false, scheduler);
        LmCoreCommand command = command(
                messages,
                new TestPlayerStates(
                        Collections.<String>emptyList(),
                        Collections.<String>emptyList(),
                        0
                ),
                null,
                stub(ItemService.class),
                stub(ExpressionService.class),
                new TestServerIdentityService("cell-06", "survival", "Cell 06", "test"),
                stub(PlayerDirectoryService.class),
                redis,
                scheduler);

        command.onCommand(sender(true), null, "lmcore", new String[]{"redis", "selftest", "lmcore.selftest.timeout"});

        String output = messages.lines.toString();
        assertTrue(output.contains("Redis selftest started"));
        assertTrue(output.contains("Redis selftest FAIL: timeout"));
        assertTrue(output.contains("status=enabled=true"));
        assertTrue(redis.subscription.closed());
    }

    @Test
    public void playerStateTabCompleteIncludesSchemaCommand() {
        LmCoreCommand command = command(new CapturingMessages(), new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                0
        ));

        List<String> completions = command.onTabComplete(sender(true), null, "lmcore", new String[]{"playerstate", "s"});

        assertTrue(completions.contains("schema"));
        assertTrue(completions.contains("status"));
        assertTrue(completions.contains("selftest"));
    }

    @Test
    public void itemGiveCommandUsesJoinedExpressionAndReportsResult() {
        CapturingMessages messages = new CapturingMessages();
        TestItemService items = new TestItemService(ItemGiveResult.success(
                ItemLibraryProvider.MYTHIC_MOBS,
                "SkeletonKingSword",
                "mm-SkeletonKingSword *2",
                2,
                1,
                1,
                "ok"
        ));
        LmCoreCommand command = command(messages, new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                0
        ), null, items);

        command.onCommand(sender(true), null, "lmcore", new String[]{
                "item",
                "give",
                "Tester",
                "mm-SkeletonKingSword",
                "*2"
        });

        String output = messages.lines.toString();
        assertTrue(output.contains("SkeletonKingSword"));
        assertTrue(output.contains("2"));
        assertEquals("mm-SkeletonKingSword *2", items.expression);
    }

    @Test
    public void itemGiveCommandReportsFailure() {
        CapturingMessages messages = new CapturingMessages();
        TestItemService items = new TestItemService(ItemGiveResult.failure(
                ItemLibraryProvider.MYTHIC_MOBS,
                "",
                "mm-missing",
                0,
                "物品不存在"
        ));
        LmCoreCommand command = command(messages, new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                0
        ), null, items);

        command.onCommand(sender(true), null, "lmcore", new String[]{
                "item",
                "give",
                "Tester",
                "mm-missing"
        });

        assertTrue(messages.lines.toString().contains("物品不存在"));
    }

    @Test
    public void itemGiveCommandReportsUsageWhenExpressionMissing() {
        CapturingMessages messages = new CapturingMessages();
        TestItemService items = new TestItemService(ItemGiveResult.success(
                ItemLibraryProvider.MYTHIC_MOBS,
                "SkeletonKingSword",
                "mm-SkeletonKingSword",
                1,
                1,
                0,
                "ok"
        ));
        LmCoreCommand command = command(messages, new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                0
        ), null, items);

        command.onCommand(sender(true), null, "lmcore", new String[]{
                "item",
                "give",
                "Tester"
        });

        assertTrue(messages.lines.toString().contains("用法: /lmcore item give"));
        assertEquals(null, items.expression);
    }

    @Test
    public void itemGiveCommandReportsMissingOnlinePlayer() {
        CapturingMessages messages = new CapturingMessages();
        TestItemService items = new TestItemService(ItemGiveResult.success(
                ItemLibraryProvider.MYTHIC_MOBS,
                "SkeletonKingSword",
                "mm-SkeletonKingSword",
                1,
                1,
                0,
                "ok"
        ));
        LmCoreCommand command = command(messages, new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                0
        ), null, items);

        command.onCommand(sender(true), null, "lmcore", new String[]{
                "item",
                "give",
                "MissingPlayer",
                "mm-SkeletonKingSword"
        });

        assertTrue(messages.lines.toString().contains("找不到在线玩家: MissingPlayer"));
        assertEquals(null, items.expression);
    }

    @Test
    public void itemResolveCommandReportsMissingLibraryWithoutGiving() {
        CapturingMessages messages = new CapturingMessages();
        TestItemService items = new TestItemService(
                ItemGiveResult.failure(ItemLibraryProvider.UNKNOWN, "", "", 0, "unused"),
                ItemResolveResult.failure(
                        ItemLibraryProvider.NEIGE_ITEMS,
                        "missing_probe",
                        1,
                        "NeigeItems plugin is missing or disabled"
                )
        );
        LmCoreCommand command = command(messages, new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                0
        ), null, items);

        command.onCommand(sender(true), null, "lmcore", new String[]{
                "item",
                "resolve",
                "Tester",
                "ni-missing_probe"
        });

        String output = messages.lines.toString();
        assertTrue(output.contains("NeigeItems plugin is missing or disabled"));
        assertTrue(output.contains("provider=ni"));
        assertTrue(output.contains("expression=ni-missing_probe"));
        assertEquals("ni-missing_probe", items.resolveExpression);
        assertEquals(null, items.expression);
    }

    @Test
    public void itemGiveSelftestReportsPassAndCleansInventoryDelta() {
        CapturingMessages messages = new CapturingMessages();
        ItemStack[] contents = new ItemStack[]{
                new ItemStack(Material.STONE, 3),
                null,
                null
        };
        TestItemService items = new TestItemService(ItemGiveResult.success(
                ItemLibraryProvider.NEIGE_ITEMS,
                "ExampleItem",
                "ni-ExampleItem::{}*1",
                1,
                1,
                0,
                "ok"
        ), ItemResolveResult.success(
                ItemLibraryProvider.NEIGE_ITEMS,
                "ExampleItem",
                1,
                Collections.singletonList(new ItemStack(Material.STONE, 1))
        ));
        items.itemToAddOnGive = new ItemStack(Material.STONE, 1);
        LmCoreCommand command = command(messages, new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                0
        ), null, items);

        command.onCommand(sender(true, inventory(contents)), null, "lmcore", new String[]{
                "item",
                "give-selftest",
                "Tester",
                "ni-ExampleItem::{}*1"
        });

        String output = messages.lines.toString();
        assertTrue(output, output.contains("Item give selftest PASS"));
        assertTrue(output, output.contains("provider=ni"));
        assertTrue(output, output.contains("id=ExampleItem"));
        assertTrue(output, output.contains("given=1"));
        assertTrue(output, output.contains("dropped=0"));
        assertTrue(output, output.contains("cleanup=1"));
        assertTrue(output, output.contains("player=Tester"));
        assertEquals("ni-ExampleItem::{}*1", items.resolveExpression);
        assertEquals("ni-ExampleItem::{}*1", items.expression);
        assertEquals(3, contents[0].getAmount());
        assertEquals(null, contents[1]);
    }

    @Test
    public void itemGiveSelftestCleansOnlyStackedDelta() {
        CapturingMessages messages = new CapturingMessages();
        ItemStack[] contents = new ItemStack[]{
                new ItemStack(Material.STONE, 3),
                null,
                null
        };
        TestItemService items = new TestItemService(ItemGiveResult.success(
                ItemLibraryProvider.NEIGE_ITEMS,
                "ExampleItem",
                "ni-ExampleItem::{}*2",
                2,
                2,
                0,
                "ok"
        ), ItemResolveResult.success(
                ItemLibraryProvider.NEIGE_ITEMS,
                "ExampleItem",
                2,
                Collections.singletonList(new ItemStack(Material.STONE, 2))
        ));
        items.itemToStackOnGive = new ItemStack(Material.STONE, 2);
        LmCoreCommand command = command(messages, new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                0
        ), null, items);

        command.onCommand(sender(true, inventory(contents)), null, "lmcore", new String[]{
                "item",
                "give-selftest",
                "Tester",
                "ni-ExampleItem::{}*2"
        });

        String output = messages.lines.toString();
        assertTrue(output, output.contains("Item give selftest PASS"));
        assertTrue(output, output.contains("requested=2"));
        assertTrue(output, output.contains("given=2"));
        assertTrue(output, output.contains("cleanup=2"));
        assertEquals("ni-ExampleItem::{}*2", items.resolveExpression);
        assertEquals("ni-ExampleItem::{}*2", items.expression);
        assertEquals(3, contents[0].getAmount());
        assertEquals(null, contents[1]);
    }

    @Test
    public void itemGiveSelftestReportsResolveFailureWithoutGiving() {
        CapturingMessages messages = new CapturingMessages();
        TestItemService items = new TestItemService(ItemGiveResult.success(
                ItemLibraryProvider.NEIGE_ITEMS,
                "missing",
                "ni-missing",
                1,
                1,
                0,
                "unused"
        ), ItemResolveResult.failure(
                ItemLibraryProvider.NEIGE_ITEMS,
                "missing",
                1,
                "NeigeItems item not found"
        ));
        LmCoreCommand command = command(messages, new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                0
        ), null, items);

        command.onCommand(sender(true, inventory(new ItemStack[3])), null, "lmcore", new String[]{
                "item",
                "give-selftest",
                "Tester",
                "ni-missing"
        });

        String output = messages.lines.toString();
        assertTrue(output, output.contains("Item give selftest FAIL"));
        assertTrue(output, output.contains("resolve failed"));
        assertTrue(output, output.contains("NeigeItems item not found"));
        assertTrue(output, output.contains("provider=ni"));
        assertTrue(output, output.contains("expression=ni-missing"));
        assertEquals("ni-missing", items.resolveExpression);
        assertEquals(null, items.expression);
    }

    @Test
    public void itemGiveSelftestReportsGiveFailureAfterResolve() {
        CapturingMessages messages = new CapturingMessages();
        TestItemService items = new TestItemService(ItemGiveResult.failure(
                ItemLibraryProvider.NEIGE_ITEMS,
                "missing",
                "ni-missing",
                1,
                "NeigeItems item not found"
        ), ItemResolveResult.success(
                ItemLibraryProvider.NEIGE_ITEMS,
                "missing",
                1,
                Collections.singletonList(new ItemStack(Material.STONE, 1))
        ));
        LmCoreCommand command = command(messages, new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                0
        ), null, items);

        command.onCommand(sender(true, inventory(new ItemStack[3])), null, "lmcore", new String[]{
                "item",
                "give-selftest",
                "Tester",
                "ni-missing"
        });

        String output = messages.lines.toString();
        assertTrue(output, output.contains("Item give selftest FAIL"));
        assertTrue(output, output.contains("give failed"));
        assertTrue(output, output.contains("NeigeItems item not found"));
        assertTrue(output, output.contains("provider=ni"));
        assertTrue(output, output.contains("expression=ni-missing"));
        assertEquals("ni-missing", items.resolveExpression);
        assertEquals("ni-missing", items.expression);
    }

    @Test
    public void itemGiveSelftestRefusesFullInventoryBeforeGiving() {
        CapturingMessages messages = new CapturingMessages();
        TestItemService items = new TestItemService(ItemGiveResult.success(
                ItemLibraryProvider.NEIGE_ITEMS,
                "ExampleItem",
                "ni-ExampleItem::{}*1",
                1,
                1,
                0,
                "ok"
        ), ItemResolveResult.success(
                ItemLibraryProvider.NEIGE_ITEMS,
                "ExampleItem",
                1,
                Collections.singletonList(new ItemStack(Material.STONE, 1))
        ));
        LmCoreCommand command = command(messages, new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                0
        ), null, items);

        command.onCommand(sender(true, inventory(new ItemStack[]{
                new ItemStack(Material.STONE, 64),
                new ItemStack(Material.DIRT, 64)
        })), null, "lmcore", new String[]{
                "item",
                "give-selftest",
                "Tester",
                "ni-ExampleItem::{}*1"
        });

        String output = messages.lines.toString();
        assertTrue(output, output.contains("Item give selftest FAIL"));
        assertTrue(output, output.contains("cannot fit resolved items"));
        assertEquals("ni-ExampleItem::{}*1", items.resolveExpression);
        assertEquals(null, items.expression);
    }

    @Test
    public void itemGiveSelftestRefusesInsufficientCapacityBeforeGiving() {
        CapturingMessages messages = new CapturingMessages();
        ItemStack[] contents = new ItemStack[]{
                new ItemStack(Material.STONE, 64),
                null
        };
        TestItemService items = new TestItemService(ItemGiveResult.success(
                ItemLibraryProvider.NEIGE_ITEMS,
                "ExampleItem",
                "ni-ExampleItem::{}*2",
                2,
                2,
                0,
                "ok"
        ), ItemResolveResult.success(
                ItemLibraryProvider.NEIGE_ITEMS,
                "ExampleItem",
                2,
                Collections.singletonList(new ItemStack(Material.STONE, 65))
        ));
        LmCoreCommand command = command(messages, new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                0
        ), null, items);

        command.onCommand(sender(true, inventory(contents)), null, "lmcore", new String[]{
                "item",
                "give-selftest",
                "Tester",
                "ni-ExampleItem::{}*2"
        });

        String output = messages.lines.toString();
        assertTrue(output, output.contains("Item give selftest FAIL"));
        assertTrue(output, output.contains("cannot fit resolved items"));
        assertEquals("ni-ExampleItem::{}*2", items.resolveExpression);
        assertEquals(null, items.expression);
        assertEquals(64, contents[0].getAmount());
        assertEquals(null, contents[1]);
    }

    @Test
    public void itemTabCompleteIncludesGiveSelftest() {
        LmCoreCommand command = command(new CapturingMessages(), new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                0
        ));

        List<String> subcommands = command.onTabComplete(sender(true), null, "lmcore", new String[]{"item", "g"});
        List<String> providers = command.onTabComplete(sender(true), null, "lmcore", new String[]{"item", "give-selftest", "Tester", ""});

        assertTrue(subcommands.contains("give"));
        assertTrue(subcommands.contains("give-selftest"));
        assertTrue(providers.contains("mm-"));
        assertTrue(providers.contains("ni-"));
    }

    @Test
    public void itemSelftestReportsBukkitBuilderCompatibility() {
        CapturingMessages messages = new CapturingMessages();
        TestItemService items = new TestItemService(ItemGiveResult.failure(
                ItemLibraryProvider.UNKNOWN,
                "",
                "",
                0,
                "unused"
        ));
        LmCoreCommand command = command(messages, new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                0
        ), null, items);

        command.onCommand(sender(true), null, "lmcore", new String[]{
                "item",
                "selftest",
                "Tester",
                "DIAMOND"
        });

        String output = messages.lines.toString();
        assertTrue(output, output.contains("Item selftest PASS"));
        assertTrue(output, output.contains("material=STONE"));
        assertTrue(output, output.contains("amount=2"));
        assertEquals(null, items.expression);
    }

    @Test
    public void economySelftestReportsAvailabilityWithoutMutatingBalance() {
        CapturingMessages messages = new CapturingMessages();
        TestEconomy economy = new TestEconomy();
        LmCoreCommand command = command(messages, new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                0
        ), null, stub(ItemService.class), stub(ExpressionService.class), economy);

        command.onCommand(sender(true), null, "lmcore", new String[]{
                "economy",
                "selftest",
                "Tester",
                "vault",
                "player_points",
                "player_currency:money"
        });

        String output = messages.lines.toString();
        assertTrue(output.contains("Economy selftest PASS"));
        assertTrue(output.contains("currency=vault"));
        assertTrue(output.contains("available=false"));
        assertTrue(output.contains("currency=player_points"));
        assertTrue(output.contains("currency=player_currency:money"));
        assertTrue(output.contains("available=true"));
        assertTrue(output.contains("balance=25"));
        assertEquals(0, economy.withdrawCalls);
        assertEquals(0, economy.depositCalls);
        assertEquals(0, economy.setCalls);
    }

    @Test
    public void chatSelftestReportsBukkitFallbackCapture() {
        CapturingMessages messages = new CapturingMessages();
        TestChatService chat = new TestChatService(ChatSelftestResult.success(
                false,
                true,
                ChatMessageType.PUBLIC,
                "hello fallback"
        ));
        LmCoreCommand command = command(messages, new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                0
        ), null, stub(ItemService.class), stub(ExpressionService.class), stub(EconomyService.class), chat);

        command.onCommand(sender(true), null, "lmcore", new String[]{
                "chat",
                "selftest",
                "Tester",
                "hello",
                "fallback"
        });

        String output = messages.lines.toString();
        assertTrue(output.contains("Chat selftest PASS"));
        assertTrue(output.contains("PlayerChat=missing"));
        assertTrue(output.contains("bukkit-fallback=true"));
        assertTrue(output.contains("captured=true"));
        assertTrue(output.contains("type=PUBLIC"));
        assertEquals("hello fallback", chat.message);
    }

    @Test
    public void chatPlayerChatSelftestReportsReflectEventCapture() {
        CapturingMessages messages = new CapturingMessages();
        TestChatService chat = new TestChatService(
                ChatSelftestResult.success(false, true, ChatMessageType.PUBLIC, "ignored"),
                ChatPlayerChatSelftestResult.success(true, true, "lmcore-selftest", "Tester",
                        "hello playerchat", "hello playerchat")
        );
        LmCoreCommand command = command(messages, new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                0
        ), null, stub(ItemService.class), stub(ExpressionService.class), stub(EconomyService.class), chat);

        command.onCommand(sender(true), null, "lmcore", new String[]{
                "chat",
                "playerchat-selftest",
                "Tester",
                "hello",
                "playerchat"
        });

        String output = messages.lines.toString();
        assertTrue(output.contains("PlayerChat selftest PASS"));
        assertTrue(output.contains("PlayerChat=available"));
        assertTrue(output.contains("player-chat-enabled=true"));
        assertTrue(output.contains("channel=true"));
        assertTrue(output.contains("type=CHANNEL"));
        assertTrue(output.contains("tell=true"));
        assertTrue(output.contains("type=TELL"));
        assertEquals("hello playerchat", chat.playerChatMessage);
    }

    @Test
    public void runtimeEvalCommandIsReadOnlyAndReportsValue() {
        CapturingMessages messages = new CapturingMessages();
        TestExpressionService expressions = new TestExpressionService(ExpressionResult.success("{formula:100 + 60}", "160"));
        LmCoreCommand command = command(messages, new TestPlayerStates(
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                0
        ), null, stub(ItemService.class), expressions);

        command.onCommand(sender(true), null, "lmcore", new String[]{
                "runtime",
                "eval",
                "Tester",
                "{formula:100",
                "+",
                "60}"
        });

        assertEquals("{formula:100 + 60}", expressions.expression);
        assertEquals(PLAYER_ID, expressions.context.getPlayerId());
        assertTrue(messages.lines.toString().contains("表达式计算完成"));
        assertTrue(messages.lines.toString().contains("value=160"));
    }

    @Test
    public void runtimeSelftestCommandValidatesServicesAndExecutesOnlyMessage() {
        CapturingMessages messages = new CapturingMessages();
        TestExpressionService expressions = new TestExpressionService();
        TestRuleService rules = new TestRuleService();
        TestActionService actions = new TestActionService();
        TestCostService costs = new TestCostService();
        TestRewardService rewards = new TestRewardService();
        TestExecutionService execution = new TestExecutionService();
        TestEconomy economy = new TestEconomy();
        LmCoreCommand command = command(
                messages,
                new TestPlayerStates(Collections.<String>emptyList(), Collections.<String>emptyList(), 0),
                null,
                stub(ItemService.class),
                expressions,
                stub(ServerIdentityService.class),
                stub(PlayerDirectoryService.class),
                economy,
                stub(ChatService.class),
                stub(RedisEventService.class),
                new ImmediateScheduler(),
                rules,
                actions,
                costs,
                rewards,
                execution
        );

        command.onCommand(sender(true), null, "lmcore", new String[]{
                "runtime",
                "selftest",
                "Tester"
        });

        String output = messages.lines.toString();
        assertTrue(output.contains("Runtime selftest PASS"));
        assertTrue(output.contains("expression=true, value=120"));
        assertTrue(output.contains("rule=true, value=true"));
        assertTrue(output.contains("action.validate=true, steps=1"));
        assertTrue(output.contains("cost.validate=true, steps=1"));
        assertTrue(output.contains("reward.validate=true, steps=1"));
        assertTrue(output.contains("execution.validate=true, steps=1"));
        assertTrue(output.contains("execution.execute=true, side-effects=message-only"));
        assertTrue(output.contains("unsupported-blocked=true"));
        assertEquals("{formula:100+20}", expressions.lastEvaluateExpression);
        assertEquals("{formula:10*2}", rules.request.getLeftExpression());
        assertEquals("LmCore", actions.request.getSource());
        assertEquals("LmCore", costs.request.getSource());
        assertEquals("LmCore", rewards.request.getSource());
        assertEquals(1, execution.executeCalls);
        assertEquals(0, economy.withdrawCalls);
        assertEquals(0, economy.depositCalls);
    }

    private LmCoreCommand command(MessageService messages, PlayerStateSyncService playerStates) {
        return command(messages, playerStates, null);
    }

    private LmCoreCommand command(MessageService messages,
                                  PlayerStateSyncService playerStates,
                                  PlayerStateTransferBarrierStatus barrierStatus) {
        return command(messages, playerStates, barrierStatus, stub(ItemService.class));
    }

    private LmCoreCommand command(MessageService messages,
                                  PlayerStateSyncService playerStates,
                                  PlayerStateTransferBarrierStatus barrierStatus,
                                  ItemService items) {
        return command(messages, playerStates, barrierStatus, items, stub(ExpressionService.class));
    }

    private LmCoreCommand command(MessageService messages,
                                  PlayerStateSyncService playerStates,
                                  PlayerStateTransferBarrierStatus barrierStatus,
                                  ItemService items,
                                  ExpressionService expressions) {
        return command(messages, playerStates, barrierStatus, items, expressions, stub(EconomyService.class));
    }

    private LmCoreCommand command(MessageService messages,
                                  PlayerStateSyncService playerStates,
                                  PlayerStateTransferBarrierStatus barrierStatus,
                                  ItemService items,
                                  ExpressionService expressions,
                                  EconomyService economy) {
        return command(messages, playerStates, barrierStatus, items, expressions, economy, stub(ChatService.class));
    }

    private LmCoreCommand command(MessageService messages,
                                  PlayerStateSyncService playerStates,
                                  PlayerStateTransferBarrierStatus barrierStatus,
                                  ItemService items,
                                  ExpressionService expressions,
                                  EconomyService economy,
                                  ChatService chat) {
        return command(messages, playerStates, barrierStatus, items, expressions,
                stub(ServerIdentityService.class), stub(PlayerDirectoryService.class), economy, chat);
    }

    private LmCoreCommand command(MessageService messages,
                                  PlayerStateSyncService playerStates,
                                  PlayerStateTransferBarrierStatus barrierStatus,
                                  ItemService items,
                                  ExpressionService expressions,
                                  ServerIdentityService serverIdentity,
                                  PlayerDirectoryService playerDirectory) {
        return command(messages, playerStates, barrierStatus, items, expressions, serverIdentity, playerDirectory,
                stub(EconomyService.class));
    }

    private LmCoreCommand command(MessageService messages,
                                  PlayerStateSyncService playerStates,
                                  PlayerStateTransferBarrierStatus barrierStatus,
                                  ItemService items,
                                  ExpressionService expressions,
                                  ServerIdentityService serverIdentity,
                                  PlayerDirectoryService playerDirectory,
                                  RedisEventService redis,
                                  SchedulerService scheduler) {
        return command(messages, playerStates, barrierStatus, items, expressions, serverIdentity, playerDirectory,
                stub(EconomyService.class), redis, scheduler);
    }

    private LmCoreCommand command(MessageService messages,
                                  PlayerStateSyncService playerStates,
                                  PlayerStateTransferBarrierStatus barrierStatus,
                                  ItemService items,
                                  ExpressionService expressions,
                                  ServerIdentityService serverIdentity,
                                  PlayerDirectoryService playerDirectory,
                                  EconomyService economy) {
        return command(messages, playerStates, barrierStatus, items, expressions, serverIdentity, playerDirectory,
                economy, stub(ChatService.class));
    }

    private LmCoreCommand command(MessageService messages,
                                  PlayerStateSyncService playerStates,
                                  PlayerStateTransferBarrierStatus barrierStatus,
                                  ItemService items,
                                  ExpressionService expressions,
                                  ServerIdentityService serverIdentity,
                                  PlayerDirectoryService playerDirectory,
                                  EconomyService economy,
                                  ChatService chat) {
        return command(messages, playerStates, barrierStatus, items, expressions, serverIdentity, playerDirectory,
                economy, chat, stub(RedisEventService.class), new ImmediateScheduler());
    }

    private LmCoreCommand command(MessageService messages,
                                  PlayerStateSyncService playerStates,
                                  PlayerStateTransferBarrierStatus barrierStatus,
                                  ItemService items,
                                  ExpressionService expressions,
                                  ServerIdentityService serverIdentity,
                                  PlayerDirectoryService playerDirectory,
                                  EconomyService economy,
                                  RedisEventService redis,
                                  SchedulerService scheduler) {
        return command(messages, playerStates, barrierStatus, items, expressions, serverIdentity, playerDirectory,
                economy, stub(ChatService.class), redis, scheduler);
    }

    private LmCoreCommand command(MessageService messages,
                                  PlayerStateSyncService playerStates,
                                  PlayerStateTransferBarrierStatus barrierStatus,
                                  ItemService items,
                                  ExpressionService expressions,
                                  ServerIdentityService serverIdentity,
                                  PlayerDirectoryService playerDirectory,
                                  EconomyService economy,
                                  ChatService chat,
                                  RedisEventService redis,
                                  SchedulerService scheduler) {
        return command(messages, playerStates, barrierStatus, items, expressions, serverIdentity, playerDirectory,
                economy, chat, redis, scheduler, stub(RuleService.class), stub(ActionService.class),
                stub(CostService.class), stub(RewardService.class), stub(ExecutionService.class));
    }

    private LmCoreCommand command(MessageService messages,
                                  PlayerStateSyncService playerStates,
                                  PlayerStateTransferBarrierStatus barrierStatus,
                                  ItemService items,
                                  ExpressionService expressions,
                                  ServerIdentityService serverIdentity,
                                  PlayerDirectoryService playerDirectory,
                                  EconomyService economy,
                                  ChatService chat,
                                  RedisEventService redis,
                                  SchedulerService scheduler,
                                  RuleService rules,
                                  ActionService actions,
                                  CostService costs,
                                  RewardService rewards,
                                  ExecutionService execution) {
        LmCoreCommandContext context = new LmCoreCommandContext(
                null,
                stub(CoreLifecycle.class),
                serverIdentity,
                playerDirectory,
                stub(DatabaseRegistryService.class),
                playerStates,
                barrierStatus,
                redis,
                stub(AiService.class),
                chat,
                stub(PlayerCurrencyService.class),
                economy,
                expressions,
                rules,
                actions,
                costs,
                rewards,
                execution,
                stub(PlaceholderService.class),
                stub(CompatService.class),
                items,
                messages,
                scheduler,
                stub(DiagnosticsService.class),
                null
        );
        return new LmCoreCommand(context);
    }

    private static CommandSender sender(final boolean allowed) {
        return sender(allowed, null);
    }

    private static CommandSender sender(final boolean allowed, final Inventory inventory) {
        return (CommandSender) Proxy.newProxyInstance(
                LmCoreCommandTest.class.getClassLoader(),
                new Class<?>[]{CommandSender.class, Player.class},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        if ("hasPermission".equals(method.getName())) {
                            return allowed;
                        }
                        if ("getName".equals(method.getName())) {
                            return "Tester";
                        }
                        if ("getUniqueId".equals(method.getName())) {
                            return PLAYER_ID;
                        }
                        if ("getInventory".equals(method.getName())) {
                            return inventory;
                        }
                        if ("updateInventory".equals(method.getName())) {
                            return null;
                        }
                        Class<?> returnType = method.getReturnType();
                        if (returnType == boolean.class) {
                            return false;
                        }
                        if (returnType == int.class) {
                            return 0;
                        }
                        return null;
                    }
                }
        );
    }

    private static PlayerInventory inventory(final ItemStack[] contents) {
        return (PlayerInventory) Proxy.newProxyInstance(
                LmCoreCommandTest.class.getClassLoader(),
                new Class<?>[]{PlayerInventory.class},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        String name = method.getName();
                        if ("getContents".equals(name)) {
                            return contents;
                        }
                        if ("getSize".equals(name)) {
                            return contents.length;
                        }
                        if ("getItem".equals(name)) {
                            return contents[((Integer) args[0]).intValue()];
                        }
                        if ("setItem".equals(name)) {
                            contents[((Integer) args[0]).intValue()] = (ItemStack) args[1];
                            return null;
                        }
                        Class<?> returnType = method.getReturnType();
                        if (returnType == boolean.class) {
                            return false;
                        }
                        if (returnType == int.class) {
                            return 0;
                        }
                        return null;
                    }
                }
        );
    }

    private static final class TestItemService implements ItemService {
        private final ItemGiveResult result;
        private final ItemResolveResult resolveResult;
        private String expression;
        private String resolveExpression;
        private ItemStack itemToAddOnGive;
        private ItemStack itemToStackOnGive;

        private TestItemService(ItemGiveResult result) {
            this(result, ItemResolveResult.failure(ItemLibraryProvider.UNKNOWN, "", 0, "unused"));
        }

        private TestItemService(ItemGiveResult result, ItemResolveResult resolveResult) {
            this.result = result;
            this.resolveResult = resolveResult;
        }

        @Override
        public cc.mcstory.lmcore.api.CoreItemBuilder builder(org.bukkit.Material material) {
            return new cc.mcstory.lmcore.api.CoreItemBuilder(material);
        }

        @Override
        public cc.mcstory.lmcore.api.CoreItemBuilder builder(org.bukkit.Material material, int amount) {
            return new cc.mcstory.lmcore.api.CoreItemBuilder(material, amount);
        }

        @Override
        public cc.mcstory.lmcore.api.CoreItemBuilder builder(org.bukkit.Material material, int amount, short durability) {
            return new cc.mcstory.lmcore.api.CoreItemBuilder(material, amount, durability);
        }

        @Override
        public cc.mcstory.lmcore.api.CoreItemBuilder builder(org.bukkit.inventory.ItemStack itemStack) {
            return new cc.mcstory.lmcore.api.CoreItemBuilder(itemStack);
        }

        @Override
        public org.bukkit.inventory.ItemStack emptySlot() {
            return new ItemStack(Material.STONE);
        }

        @Override
        public org.bukkit.inventory.ItemStack playerHead(String playerName, String displayName, List<String> lore) {
            return new ItemStack(Material.STONE);
        }

        @Override
        public org.bukkit.inventory.ItemStack playerHead(UUID uuid, String displayName, List<String> lore) {
            return new ItemStack(Material.STONE);
        }

        @Override
        public ItemResolveResult resolveLibraryItem(Player player, String expression) {
            this.resolveExpression = expression;
            return resolveResult;
        }

        @Override
        public ItemGiveResult giveLibraryItem(Player player, String expression) {
            this.expression = expression;
            if (itemToStackOnGive != null) {
                Inventory inventory = player.getInventory();
                for (int i = 0; i < inventory.getSize(); i++) {
                    ItemStack item = inventory.getItem(i);
                    if (item != null
                            && item.getType() == itemToStackOnGive.getType()
                            && item.getDurability() == itemToStackOnGive.getDurability()) {
                        ItemStack clone = item.clone();
                        clone.setAmount(item.getAmount() + itemToStackOnGive.getAmount());
                        inventory.setItem(i, clone);
                        return result;
                    }
                }
            }
            if (itemToAddOnGive != null) {
                Inventory inventory = player.getInventory();
                for (int i = 0; i < inventory.getSize(); i++) {
                    if (inventory.getItem(i) == null) {
                        inventory.setItem(i, itemToAddOnGive.clone());
                        break;
                    }
                }
            }
            return result;
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T stub(Class<T> type) {
        return (T) Proxy.newProxyInstance(
                LmCoreCommandTest.class.getClassLoader(),
                new Class<?>[]{type},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        Class<?> returnType = method.getReturnType();
                        if (returnType == String.class) {
                            return "";
                        }
                        if (returnType == boolean.class) {
                            return false;
                        }
                        if (returnType == int.class || returnType == long.class) {
                            return 0;
                        }
                        if (List.class.isAssignableFrom(returnType)) {
                            return Collections.emptyList();
                        }
                        if (returnType == DatabaseService.class) {
                            return stub(DatabaseService.class);
                        }
                        return null;
                    }
                }
        );
    }

    private static final class CapturingMessages implements MessageService {
        private final List<String> lines = new ArrayList<String>();

        @Override
        public String prefix() {
            return "[LmCore]";
        }

        @Override
        public String color(String text) {
            return text;
        }

        @Override
        public List<String> colorList(List<String> lines) {
            return lines;
        }

        @Override
        public void send(CommandSender sender, String message) {
            lines.add(message);
        }

        @Override
        public void sendPrefixed(CommandSender sender, String message) {
            lines.add(message);
        }

        @Override
        public void sendClickable(Player player, String text, String hoverText, String command, boolean suggestCommand) {
            lines.add(text);
        }

        @Override
        public void sendPage(CommandSender sender, String title, List<String> lines, int page, int pageSize, String commandPrefix) {
            this.lines.add(title);
            this.lines.addAll(lines);
        }
    }

    private static final class ImmediateScheduler implements SchedulerService {
        @Override
        public BukkitTask runSync(Plugin owner, Runnable task) {
            task.run();
            return null;
        }

        @Override
        public BukkitTask runAsync(Plugin owner, Runnable task) {
            task.run();
            return null;
        }

        @Override
        public BukkitTask runLater(Plugin owner, Runnable task, long delayTicks) {
            task.run();
            return null;
        }

        @Override
        public BukkitTask runTimer(Plugin owner, Runnable task, long delayTicks, long periodTicks) {
            task.run();
            return null;
        }

        @Override
        public void cancelTasks(Plugin owner) {
        }
    }

    private static final class TestPlayerStates implements PlayerStateSyncService {
        private final List<String> statusLines;
        private final List<String> transferLines;
        private final List<String> schemaLines;
        private final int expired;
        private final PlayerStateSelftestResult selftestResult;

        private TestPlayerStates(List<String> statusLines, List<String> transferLines, int expired) {
            this(statusLines, transferLines, Collections.<String>emptyList(), expired);
        }

        private TestPlayerStates(List<String> statusLines, List<String> transferLines, List<String> schemaLines, int expired) {
            this(statusLines, transferLines, schemaLines, expired, new PlayerStateSelftestResult(
                    true,
                    PlayerStateLoadState.READY,
                    PlayerStateSaveResult.SUCCESS,
                    true,
                    true,
                    true,
                    true,
                    "LmCore",
                    "lmcore-selftest",
                    "marker",
                    1,
                    null
            ));
        }

        private TestPlayerStates(List<String> statusLines,
                                 List<String> transferLines,
                                 List<String> schemaLines,
                                 int expired,
                                 PlayerStateSelftestResult selftestResult) {
            this.statusLines = statusLines;
            this.transferLines = transferLines;
            this.schemaLines = schemaLines;
            this.expired = expired;
            this.selftestResult = selftestResult;
        }

        @Override
        public <T> PlayerStateHandle<T> register(Plugin owner, PlayerStateStore<T> store, PlayerStateSyncOptions options) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String statusMessage() {
            return "";
        }

        @Override
        public List<String> statusLines() {
            return Collections.emptyList();
        }

        @Override
        public List<String> playerStatusLines(UUID playerId) {
            return statusLines;
        }

        @Override
        public List<String> playerTransferLines(UUID playerId, int limit) {
            return transferLines;
        }

        @Override
        public List<String> schemaLines() {
            return schemaLines;
        }

        @Override
        public int runTransferReaper() {
            return expired;
        }

        @Override
        public PlayerStateSelftestResult selftest(UUID playerId, long timeoutMillis) {
            return selftestResult;
        }

        @Override
        public boolean releaseAll(UUID playerId, boolean flushFirst, long timeoutMillis) {
            return false;
        }
    }

    private static final class TestBarrierStatus implements PlayerStateTransferBarrierStatus {
        private final List<String> lines;

        private TestBarrierStatus(List<String> lines) {
            this.lines = lines;
        }

        @Override
        public String statusMessage() {
            return lines.isEmpty() ? "" : lines.get(0);
        }

        @Override
        public List<String> statusLines() {
            return lines;
        }
    }

    private static final class TestEconomy implements EconomyService {
        private int withdrawCalls;
        private int depositCalls;
        private int setCalls;

        @Override
        public boolean isAvailable(CurrencyRef currency) {
            return currency != null && CurrencyRef.PLAYER_CURRENCY.equals(currency.getProvider());
        }

        @Override
        public List<String> availableProviders() {
            return Collections.singletonList(CurrencyRef.PLAYER_CURRENCY);
        }

        @Override
        public double getBalance(OfflinePlayer player, CurrencyRef currency) {
            return isAvailable(currency) ? 25.0D : 0.0D;
        }

        @Override
        public double getBalance(UUID playerId, CurrencyRef currency) {
            return isAvailable(currency) ? 25.0D : 0.0D;
        }

        @Override
        public boolean has(OfflinePlayer player, CurrencyRef currency, double amount) {
            return isAvailable(currency) && amount <= 25.0D;
        }

        @Override
        public boolean has(UUID playerId, CurrencyRef currency, double amount) {
            return isAvailable(currency) && amount <= 25.0D;
        }

        @Override
        public EconomyResult withdraw(OfflinePlayer player, CurrencyRef currency, double amount, String reason) {
            withdrawCalls++;
            return EconomyResult.failure(currency.key(), "unexpected", 25.0D, 25.0D);
        }

        @Override
        public EconomyResult withdraw(UUID playerId, CurrencyRef currency, double amount, String reason) {
            withdrawCalls++;
            return EconomyResult.failure(currency.key(), "unexpected", 25.0D, 25.0D);
        }

        @Override
        public EconomyResult deposit(OfflinePlayer player, CurrencyRef currency, double amount, String reason) {
            depositCalls++;
            return EconomyResult.failure(currency.key(), "unexpected", 25.0D, 25.0D);
        }

        @Override
        public EconomyResult deposit(UUID playerId, CurrencyRef currency, double amount, String reason) {
            depositCalls++;
            return EconomyResult.failure(currency.key(), "unexpected", 25.0D, 25.0D);
        }

        @Override
        public EconomyResult set(OfflinePlayer player, CurrencyRef currency, double amount, String reason) {
            setCalls++;
            return EconomyResult.failure(currency.key(), "unexpected", 25.0D, 25.0D);
        }

        @Override
        public EconomyResult set(UUID playerId, CurrencyRef currency, double amount, String reason) {
            setCalls++;
            return EconomyResult.failure(currency.key(), "unexpected", 25.0D, 25.0D);
        }

        @Override
        public String format(CurrencyRef currency, double amount) {
            return String.valueOf(amount);
        }

        @Override
        public String statusMessage() {
            return "enabled, providers=[player_currency]";
        }
    }

    private static final class TestChatService implements ChatService {
        private final ChatSelftestResult result;
        private final ChatPlayerChatSelftestResult playerChatResult;
        private String message;
        private String playerChatMessage;

        private TestChatService(ChatSelftestResult result) {
            this(result, ChatPlayerChatSelftestResult.failure(false, true, false, false,
                    "lmcore-selftest", "", "", "", "not configured"));
        }

        private TestChatService(ChatSelftestResult result, ChatPlayerChatSelftestResult playerChatResult) {
            this.result = result;
            this.playerChatResult = playerChatResult;
        }

        @Override
        public boolean isPlayerChatAvailable() {
            return result.isPlayerChatAvailable();
        }

        @Override
        public boolean isBukkitFallbackEnabled() {
            return result.isBukkitFallbackEnabled();
        }

        @Override
        public void registerCapture(Plugin owner, cc.mcstory.lmcore.api.ChatCaptureHandler handler) {
        }

        @Override
        public void unregisterCapture(Plugin owner) {
        }

        @Override
        public String statusMessage() {
            return "PlayerChat=missing, player-chat-enabled=true, bukkit-fallback=true";
        }

        @Override
        public ChatSelftestResult selftestBukkitFallback(Plugin owner, Player player, String message) {
            this.message = message;
            return result;
        }

        @Override
        public ChatPlayerChatSelftestResult selftestPlayerChat(Plugin owner, Player player, String message) {
            this.playerChatMessage = message;
            return playerChatResult;
        }
    }

    private static final class TestRedisEventService implements RedisEventService {
        private final boolean enabled;
        private final boolean deliver;
        private final SchedulerService scheduler;
        private TestRedisSubscription subscription;
        private RedisEventEnvelope published;

        private TestRedisEventService(boolean enabled, boolean deliver, SchedulerService scheduler) {
            this.enabled = enabled;
            this.deliver = deliver;
            this.scheduler = scheduler;
        }

        @Override
        public RedisSubscription subscribe(Plugin owner, String topic, RedisEventHandler handler) {
            subscription = new TestRedisSubscription(topic, handler, owner);
            return subscription;
        }

        @Override
        public void publish(Plugin owner, final RedisEventEnvelope envelope) {
            published = envelope;
            if (!deliver || subscription == null || subscription.closed()) {
                return;
            }
            if (!subscription.topic().equalsIgnoreCase(envelope.topic())) {
                return;
            }
            scheduler.runSync(subscription.owner, new Runnable() {
                @Override
                public void run() {
                    if (!subscription.closed()) {
                        subscription.handler.handle(envelope);
                    }
                }
            });
        }

        @Override
        public boolean enabled() {
            return enabled;
        }

        @Override
        public boolean operational() {
            return enabled;
        }

        @Override
        public String statusMessage() {
            return "enabled=" + enabled + ", operational=" + enabled + ", channel=lmcore:events, topics="
                    + (subscription == null ? 0 : 1) + ", last-error=ok";
        }

        @Override
        public List<String> topics() {
            return subscription == null ? Collections.<String>emptyList() : Collections.singletonList(subscription.topic());
        }
    }

    private static final class TestRedisSubscription implements RedisSubscription {
        private final String topic;
        private final RedisEventHandler handler;
        private final Plugin owner;
        private boolean closed;

        private TestRedisSubscription(String topic, RedisEventHandler handler, Plugin owner) {
            this.topic = topic;
            this.handler = handler;
            this.owner = owner;
        }

        @Override
        public String topic() {
            return topic;
        }

        @Override
        public boolean closed() {
            return closed;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private static final class TestServerIdentityService implements ServerIdentityService {
        private final String serverId;
        private final String serverGroup;
        private final String serverDisplayName;
        private final String statusMessage;

        private TestServerIdentityService(String serverId, String serverGroup, String serverDisplayName, String statusMessage) {
            this.serverId = serverId;
            this.serverGroup = serverGroup;
            this.serverDisplayName = serverDisplayName;
            this.statusMessage = statusMessage;
        }

        @Override
        public String serverId() {
            return serverId;
        }

        @Override
        public String serverGroup() {
            return serverGroup;
        }

        @Override
        public String serverDisplayName() {
            return serverDisplayName;
        }

        @Override
        public String statusMessage() {
            return statusMessage;
        }
    }

    private static final class TestPlayerDirectoryService implements PlayerDirectoryService {
        private final String statusMessage;

        private TestPlayerDirectoryService(String statusMessage) {
            this.statusMessage = statusMessage;
        }

        @Override
        public List<cc.mcstory.lmcore.api.PlayerDirectoryEntry> listOnlinePlayers() {
            return Collections.emptyList();
        }

        @Override
        public java.util.Optional<cc.mcstory.lmcore.api.PlayerDirectoryEntry> findOnlinePlayer(UUID playerId) {
            return java.util.Optional.empty();
        }

        @Override
        public String statusMessage() {
            return statusMessage;
        }
    }

    private static final class TestExpressionService implements ExpressionService {
        private final ExpressionResult result;
        private ExpressionContext context;
        private String expression;
        private String lastEvaluateExpression;
        private String lastRenderText;

        private TestExpressionService() {
            this(null);
        }

        private TestExpressionService(ExpressionResult result) {
            this.result = result;
        }

        @Override
        public ExpressionResult evaluate(ExpressionContext context, String expression) {
            this.context = context;
            this.expression = expression;
            this.lastEvaluateExpression = expression;
            if (result != null) {
                return result;
            }
            if ("{formula:100+20}".equals(expression)) {
                return ExpressionResult.success(expression, "120");
            }
            if ("{formula:6*7}".equals(expression)) {
                return ExpressionResult.success(expression, "42");
            }
            if ("{formula:10*2}".equals(expression)) {
                return ExpressionResult.success(expression, "20");
            }
            if ("{formula:selftest_amount}".equals(expression)) {
                return ExpressionResult.success(expression, "1");
            }
            return ExpressionResult.failure(expression, "unexpected expression: " + expression);
        }

        @Override
        public ExpressionResult render(ExpressionContext context, String text) {
            this.context = context;
            this.expression = text;
            this.lastRenderText = text;
            if (result != null) {
                return result;
            }
            if (text == null) {
                return ExpressionResult.success("", "");
            }
            if (text.indexOf("{formula:6*7}") >= 0) {
                return ExpressionResult.success(text, text.replace("{formula:6*7}", "42"));
            }
            if (text.indexOf("{formula:selftest_amount}") >= 0) {
                return ExpressionResult.success(text, text.replace("{formula:selftest_amount}", "1"));
            }
            return ExpressionResult.success(text, text);
        }

        @Override
        public void registerProvider(ValueProvider provider) {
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

    private static final class TestRuleService implements RuleService {
        private RuleRequest request;

        @Override
        public RuleResult evaluate(ExpressionContext context, RuleRequest request) {
            this.request = request;
            return RuleResult.success(request.getOriginalInput(), "true");
        }

        @Override
        public String statusMessage() {
            return "test";
        }
    }

    private static final class TestActionService implements ActionService {
        private ActionRequest request;

        @Override
        public ActionResult validate(ExpressionContext context, ActionRequest request) {
            this.request = request;
            return ActionResult.success(request.originalInput(), successStepResults(request.getSteps().size()));
        }

        @Override
        public ActionResult execute(ExpressionContext context, ActionRequest request) {
            return ActionResult.failure(request == null ? "" : request.originalInput(), "execute should not be called",
                    Collections.<ActionStepResult>emptyList());
        }

        @Override
        public String statusMessage() {
            return "test";
        }
    }

    private static final class TestCostService implements CostService {
        private CostRequest request;

        @Override
        public ActionResult validate(ExpressionContext context, CostRequest request) {
            this.request = request;
            return ActionResult.success(request.originalInput(), successStepResults(request.getSteps().size()));
        }

        @Override
        public ActionResult charge(ExpressionContext context, CostRequest request) {
            return ActionResult.failure(request == null ? "" : request.originalInput(), "charge should not be called",
                    Collections.<ActionStepResult>emptyList());
        }

        @Override
        public String statusMessage() {
            return "test";
        }
    }

    private static final class TestRewardService implements RewardService {
        private RewardRequest request;

        @Override
        public ActionResult validate(ExpressionContext context, RewardRequest request) {
            this.request = request;
            return ActionResult.success(request.originalInput(), successStepResults(request.getSteps().size()));
        }

        @Override
        public ActionResult grant(ExpressionContext context, RewardRequest request) {
            return ActionResult.failure(request == null ? "" : request.originalInput(), "grant should not be called",
                    Collections.<ActionStepResult>emptyList());
        }

        @Override
        public String statusMessage() {
            return "test";
        }
    }

    private static final class TestExecutionService implements ExecutionService {
        private int executeCalls;

        @Override
        public ExecutionResult validate(ExpressionContext context, ExecutionRequest request) {
            if (!request.getSteps().isEmpty() && request.getSteps().get(0).getType() == cc.mcstory.lmcore.api.ExecutionStep.Type.UNSUPPORTED) {
                return ExecutionResult.failure(request.originalInput(), "execution step is disabled: console",
                        Collections.singletonList(ExecutionStepResult.failure("console", "[console] say blocked", "execution step is disabled: console")));
            }
            return ExecutionResult.success(request.originalInput(),
                    Collections.singletonList(ExecutionStepResult.success("message", "MESSAGE", "LmCore runtime selftest 42")));
        }

        @Override
        public ExecutionResult execute(ExpressionContext context, ExecutionRequest request) {
            executeCalls++;
            return validate(context, request);
        }

        @Override
        public String statusMessage() {
            return "test";
        }
    }

    private static List<ActionStepResult> successStepResults(int size) {
        List<ActionStepResult> results = new ArrayList<ActionStepResult>();
        for (int i = 0; i < size; i++) {
            results.add(ActionStepResult.success("step-" + i, "1"));
        }
        return results;
    }
}
