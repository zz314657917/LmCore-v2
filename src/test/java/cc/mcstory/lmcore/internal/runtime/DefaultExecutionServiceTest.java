package cc.mcstory.lmcore.internal.runtime;

import cc.mcstory.lmcore.api.CompatService;
import cc.mcstory.lmcore.api.ExecutionRequest;
import cc.mcstory.lmcore.api.ExecutionResult;
import cc.mcstory.lmcore.api.ExecutionService;
import cc.mcstory.lmcore.api.ExecutionStep;
import cc.mcstory.lmcore.api.ExpressionContext;
import cc.mcstory.lmcore.api.MessageService;
import cc.mcstory.lmcore.api.ParsedMaterial;
import cc.mcstory.lmcore.api.PlaceholderService;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class DefaultExecutionServiceTest {
    private static final UUID PLAYER_ID = UUID.fromString("00000000-0000-0000-0000-000000000888");

    @Test
    public void validateRendersMessageWithoutSending() {
        RecordingMessages messages = new RecordingMessages();
        ExecutionService executions = service(messages, new RecordingCompat(), Collections.<Player>emptyList());
        ExpressionContext context = ExpressionContext.builder()
                .player(player())
                .value("name", "Tester")
                .build();
        ExecutionRequest request = ExecutionRequest.of(
                "lmshop",
                "preview",
                "trace-exec-1",
                Collections.singletonList(ExecutionStep.message("&aHello {name}"))
        );

        ExecutionResult result = executions.validate(context, request);

        assertTrue(result.isSuccess());
        assertEquals("&aHello Tester", result.getStepResults().get(0).getValue());
        assertEquals(0, messages.sendCalls);
    }

    @Test
    public void executeRunsSafePlayerVisibleSteps() {
        RecordingMessages messages = new RecordingMessages();
        RecordingCompat compat = new RecordingCompat();
        RecordingPlayerHandler handler = new RecordingPlayerHandler();
        Player player = player(handler);
        ExecutionService executions = service(messages, compat, Collections.<Player>emptyList());
        ExpressionContext context = ExpressionContext.builder()
                .player(player)
                .value("coins", "100")
                .build();
        ExecutionRequest request = ExecutionRequest.of(
                "lmloot",
                "reward",
                "trace-exec-2",
                Arrays.asList(
                        ExecutionStep.message("You got {formula:coins / 2}"),
                        ExecutionStep.actionBar("Reward ready"),
                        ExecutionStep.title("Prize", "Collected", 5, 20, 5),
                        ExecutionStep.sound("ENTITY_PLAYER_LEVELUP", "1.0", "1.0"),
                        ExecutionStep.closeInventory()
                )
        );

        ExecutionResult result = executions.execute(context, request);

        assertTrue(result.isSuccess());
        assertEquals(1, messages.sendCalls);
        assertEquals("You got 50", messages.lastMessage);
        assertEquals(1, compat.actionBarCalls);
        assertEquals("Reward ready", compat.lastActionBar);
        assertEquals(1, compat.titleCalls);
        assertEquals("Prize", compat.lastTitle);
        assertEquals(1, handler.playSoundCalls);
        assertEquals(1, handler.closeInventoryCalls);
    }

    @Test
    public void broadcastSendsToOnlinePlayersWithoutContextPlayer() {
        RecordingMessages messages = new RecordingMessages();
        Player first = player();
        Player second = player();
        ExecutionService executions = service(messages, new RecordingCompat(), Arrays.asList(first, second));
        ExecutionRequest request = ExecutionRequest.of(
                "lmcore",
                "notice",
                "trace-exec-3",
                Collections.singletonList(ExecutionStep.broadcast("Server notice"))
        );

        ExecutionResult result = executions.execute(ExpressionContext.empty(), request);

        assertTrue(result.isSuccess());
        assertEquals(2, messages.sendCalls);
        assertEquals("Server notice", messages.lastMessage);
    }

    @Test
    public void allAudienceAliasesSendToOnlinePlayersWithoutContextPlayer() {
        RecordingMessages messages = new RecordingMessages();
        RecordingCompat compat = new RecordingCompat();
        Player first = player();
        Player second = player();
        ExecutionService executions = service(messages, compat, Arrays.asList(first, second));
        ExpressionContext context = ExpressionContext.builder()
                .value("server", "abyss")
                .build();
        ExecutionRequest request = ExecutionRequest.of(
                "event",
                "global-feedback",
                "trace-exec-all",
                Arrays.asList(
                        ExecutionStep.parse("[msgAll] Server {server} restarting"),
                        ExecutionStep.parse("[actionAll] Prepare"),
                        ExecutionStep.parse("[titleAll] Warning|Restarting|5|40|5")
                )
        );

        ExecutionResult result = executions.execute(context, request);

        assertTrue(result.isSuccess());
        assertEquals(2, messages.sendCalls);
        assertEquals("Server abyss restarting", messages.lastMessage);
        assertEquals(2, compat.actionBarCalls);
        assertEquals("Prepare", compat.lastActionBar);
        assertEquals(2, compat.titleCalls);
        assertEquals("Warning", compat.lastTitle);
    }

    @Test
    public void unsupportedCommandStyleStepFailsValidation() {
        RecordingMessages messages = new RecordingMessages();
        ExecutionService executions = service(messages, new RecordingCompat(), Collections.<Player>emptyList());
        ExecutionRequest request = ExecutionRequest.of(
                "lmcore",
                "danger",
                "trace-exec-4",
                Collections.singletonList(ExecutionStep.parse("[console] say unsafe"))
        );

        ExecutionResult result = executions.validate(ExpressionContext.empty(), request);

        assertFalse(result.isSuccess());
        assertEquals("execution step is disabled: console", result.getMessage());
        assertEquals(0, messages.sendCalls);
    }

    private ExecutionService service(RecordingMessages messages, RecordingCompat compat, List<Player> onlinePlayers) {
        DefaultExpressionService expressions = new DefaultExpressionService(null, new NoopPlaceholders());
        expressions.configure(true, 8, 4096);
        return new DefaultExecutionService(expressions, messages, compat, new FixedAudience(onlinePlayers));
    }

    private Player player() {
        return player(new RecordingPlayerHandler());
    }

    private Player player(final RecordingPlayerHandler handler) {
        return (Player) Proxy.newProxyInstance(
                DefaultExecutionServiceTest.class.getClassLoader(),
                new Class<?>[]{Player.class},
                handler
        );
    }

    private static final class FixedAudience implements DefaultExecutionService.OnlinePlayers {
        private final List<Player> players;

        private FixedAudience(List<Player> players) {
            this.players = players;
        }

        @Override
        public Iterable<Player> onlinePlayers() {
            return players;
        }
    }

    private static final class RecordingPlayerHandler implements InvocationHandler {
        private int playSoundCalls;
        private int closeInventoryCalls;

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            if ("getUniqueId".equals(method.getName())) {
                return PLAYER_ID;
            }
            if ("getName".equals(method.getName())) {
                return "Tester";
            }
            if ("getLocation".equals(method.getName())) {
                return new Location(null, 0.0D, 0.0D, 0.0D);
            }
            if ("playSound".equals(method.getName()) && args != null && args.length >= 2 && args[1] instanceof Sound) {
                playSoundCalls++;
                return null;
            }
            if ("closeInventory".equals(method.getName())) {
                closeInventoryCalls++;
                return null;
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
            if (returnType == float.class) {
                return 0.0F;
            }
            if (returnType == long.class) {
                return 0L;
            }
            return null;
        }
    }

    private static final class RecordingMessages implements MessageService {
        private int sendCalls;
        private String lastMessage;

        @Override
        public String prefix() {
            return "";
        }

        @Override
        public String color(String text) {
            return text == null ? "" : text;
        }

        @Override
        public List<String> colorList(List<String> lines) {
            return lines == null ? Collections.<String>emptyList() : lines;
        }

        @Override
        public void send(CommandSender sender, String message) {
            sendCalls++;
            lastMessage = message;
        }

        @Override
        public void sendPrefixed(CommandSender sender, String message) {
            send(sender, message);
        }

        @Override
        public void sendClickable(Player player, String text, String hoverText, String command, boolean suggestCommand) {
            send(player, text);
        }

        @Override
        public void sendPage(CommandSender sender, String title, List<String> lines, int page, int pageSize, String commandPrefix) {
            send(sender, title);
        }
    }

    private static final class RecordingCompat implements CompatService {
        private int actionBarCalls;
        private int titleCalls;
        private String lastActionBar;
        private String lastTitle;

        @Override
        public String bukkitVersion() {
            return "1.12.2";
        }

        @Override
        public int majorVersion() {
            return 1;
        }

        @Override
        public int minorVersion() {
            return 12;
        }

        @Override
        public boolean isLegacy() {
            return true;
        }

        @Override
        public boolean isModern() {
            return false;
        }

        @Override
        public boolean isAtLeast(int major, int minor) {
            return false;
        }

        @Override
        public Material matchMaterial(String name, Material fallback) {
            return fallback;
        }

        @Override
        public ParsedMaterial parseMaterial(String input, Material fallback) {
            return new ParsedMaterial(fallback, (short) 0, false);
        }

        @Override
        public Material playerHeadMaterial() {
            return Material.SKULL_ITEM;
        }

        @Override
        public short playerHeadData() {
            return 3;
        }

        @Override
        public Material glassPaneMaterial() {
            return Material.THIN_GLASS;
        }

        @Override
        public Material writableBookMaterial() {
            return Material.BOOK_AND_QUILL;
        }

        @Override
        public Material spawnEggMaterial() {
            return Material.MONSTER_EGG;
        }

        @Override
        public ItemStack createPlayerHead(String playerName, String displayName, List<String> lore) {
            return null;
        }

        @Override
        public ItemStack createPlayerHead(UUID uuid, String displayName, List<String> lore) {
            return null;
        }

        @Override
        public void sendActionBar(Player player, String message) {
            actionBarCalls++;
            lastActionBar = message;
        }

        @Override
        public void sendTitle(Player player, String title, String subtitle, int fadeIn, int stay, int fadeOut) {
            titleCalls++;
            lastTitle = title;
        }

        @Override
        public String statusMessage() {
            return "test";
        }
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
}
