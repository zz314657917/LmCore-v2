package cc.mcstory.lmcore.command;

import cc.mcstory.lmcore.api.AiService;
import cc.mcstory.lmcore.api.ChatService;
import cc.mcstory.lmcore.api.CompatService;
import cc.mcstory.lmcore.api.DatabaseRegistryService;
import cc.mcstory.lmcore.api.DatabaseService;
import cc.mcstory.lmcore.api.DiagnosticsService;
import cc.mcstory.lmcore.api.EconomyService;
import cc.mcstory.lmcore.api.MessageService;
import cc.mcstory.lmcore.api.PlaceholderService;
import cc.mcstory.lmcore.api.PlayerCurrencyService;
import cc.mcstory.lmcore.api.PlayerDirectoryService;
import cc.mcstory.lmcore.api.PlayerStateHandle;
import cc.mcstory.lmcore.api.PlayerStateStore;
import cc.mcstory.lmcore.api.PlayerStateSyncOptions;
import cc.mcstory.lmcore.api.PlayerStateSyncService;
import cc.mcstory.lmcore.api.RedisEventService;
import cc.mcstory.lmcore.api.SchedulerService;
import cc.mcstory.lmcore.api.ServerIdentityService;
import cc.mcstory.lmcore.internal.CoreLifecycle;
import cc.mcstory.lmcore.internal.playerstate.PlayerStateTransferBarrierStatus;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertTrue;

public final class LmCoreCommandTest {
    private static final UUID PLAYER_ID = UUID.fromString("00000000-0000-0000-0000-000000000123");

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
                        "详细状态: disabled, shared secret is empty",
                        "风险提示: PROXY_BARRIER_SECRET_EMPTY"
                ))
        );

        command.onCommand(sender(true), null, "lmcore", new String[]{"status"});

        String output = messages.lines.toString();
        assertTrue(output.contains("玩家状态转服屏障"));
        assertTrue(output.contains("PROXY_BARRIER_SECRET_EMPTY"));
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
    }

    private LmCoreCommand command(MessageService messages, PlayerStateSyncService playerStates) {
        return command(messages, playerStates, null);
    }

    private LmCoreCommand command(MessageService messages,
                                  PlayerStateSyncService playerStates,
                                  PlayerStateTransferBarrierStatus barrierStatus) {
        return new LmCoreCommand(
                null,
                stub(CoreLifecycle.class),
                stub(ServerIdentityService.class),
                stub(PlayerDirectoryService.class),
                stub(DatabaseRegistryService.class),
                playerStates,
                barrierStatus,
                stub(RedisEventService.class),
                stub(AiService.class),
                stub(ChatService.class),
                stub(PlayerCurrencyService.class),
                stub(EconomyService.class),
                stub(PlaceholderService.class),
                stub(CompatService.class),
                messages,
                new ImmediateScheduler(),
                stub(DiagnosticsService.class),
                null
        );
    }

    private static CommandSender sender(final boolean allowed) {
        return (CommandSender) Proxy.newProxyInstance(
                LmCoreCommandTest.class.getClassLoader(),
                new Class<?>[]{CommandSender.class},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        if ("hasPermission".equals(method.getName())) {
                            return allowed;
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
                        return null;
                    }
                }
        );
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

        private TestPlayerStates(List<String> statusLines, List<String> transferLines, int expired) {
            this(statusLines, transferLines, Collections.<String>emptyList(), expired);
        }

        private TestPlayerStates(List<String> statusLines, List<String> transferLines, List<String> schemaLines, int expired) {
            this.statusLines = statusLines;
            this.transferLines = transferLines;
            this.schemaLines = schemaLines;
            this.expired = expired;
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
}
