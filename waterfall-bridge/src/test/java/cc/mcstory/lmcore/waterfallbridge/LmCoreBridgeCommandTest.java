package cc.mcstory.lmcore.waterfallbridge;

import net.md_5.bungee.api.CommandSender;
import net.md_5.bungee.api.config.ServerInfo;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class LmCoreBridgeCommandTest {
    @Test
    public void parsesConsoleSendCommand() {
        LmCoreBridgeCommand.CommandRequest request = LmCoreBridgeCommand.parse(
                new String[]{"send", "Steve", "survival-2"}
        );

        assertEquals(LmCoreBridgeCommand.Action.SEND_PLAYER, request.action());
        assertEquals("Steve", request.playerName());
        assertEquals("survival-2", request.targetServer());
    }

    @Test
    public void parsesSelfSendCommand() {
        LmCoreBridgeCommand.CommandRequest request = LmCoreBridgeCommand.parse(
                new String[]{"send", "survival-2"}
        );

        assertEquals(LmCoreBridgeCommand.Action.SEND_SELF, request.action());
        assertEquals("survival-2", request.targetServer());
    }

    @Test
    public void parsesServersCommand() {
        LmCoreBridgeCommand.CommandRequest request = LmCoreBridgeCommand.parse(new String[]{"servers"});

        assertEquals(LmCoreBridgeCommand.Action.LIST_SERVERS, request.action());
    }

    @Test
    public void parsesStatusCommand() {
        LmCoreBridgeCommand.CommandRequest request = LmCoreBridgeCommand.parse(new String[]{"status"});

        assertEquals(LmCoreBridgeCommand.Action.STATUS, request.action());
    }

    @Test
    public void parsesHelpForInvalidCommand() {
        LmCoreBridgeCommand.CommandRequest request = LmCoreBridgeCommand.parse(new String[]{"send"});

        assertEquals(LmCoreBridgeCommand.Action.HELP, request.action());
    }

    @Test
    public void requiresSelfSendCommandPermission() {
        CommandSender player = player("Steve", LmCoreBridgeCommand.SEND_SELF_PERMISSION);
        CommandSender noPermission = player("Alex");

        assertTrue(LmCoreBridgeCommand.hasCommandPermission(player, LmCoreBridgeCommand.SEND_SELF_PERMISSION));
        assertFalse(LmCoreBridgeCommand.hasCommandPermission(noPermission, LmCoreBridgeCommand.SEND_SELF_PERMISSION));
    }

    @Test
    public void serverAccessRequiresBungeeAccessAndLmCoreServerPermission() {
        CommandSender player = player(
                "Steve",
                LmCoreBridgeCommand.SEND_SELF_PERMISSION,
                LmCoreBridgeCommand.SERVER_PERMISSION_PREFIX + "survival"
        );
        ServerInfo accessible = server("survival", true);
        ServerInfo restricted = server("admin", false);

        assertTrue(LmCoreBridgeCommand.canAccessServer(player, accessible));
        assertFalse(LmCoreBridgeCommand.canAccessServer(player, restricted));
    }

    @Test
    public void serverAccessRejectsWhenLmCoreServerPermissionIsMissing() {
        CommandSender player = player("Steve", LmCoreBridgeCommand.SEND_SELF_PERMISSION);
        ServerInfo accessible = server("survival", true);

        assertFalse(LmCoreBridgeCommand.canAccessServer(player, accessible));
    }

    @Test
    public void adminPermissionBypassesLmCoreServerPermissionButNotCanAccess() {
        CommandSender admin = player("Admin", LmCoreBridgeCommand.ADMIN_PERMISSION);

        assertTrue(LmCoreBridgeCommand.canAccessServer(admin, server("survival", true)));
        assertFalse(LmCoreBridgeCommand.canAccessServer(admin, server("restricted", false)));
    }

    @Test
    public void consoleCanAccessServersForAdministration() {
        CommandSender console = console();

        assertTrue(LmCoreBridgeCommand.hasCommandPermission(console, LmCoreBridgeCommand.SEND_OTHER_PERMISSION));
        assertTrue(LmCoreBridgeCommand.canAccessServer(console, server("admin", false)));
    }

    @Test
    public void connectPlayerRequiresSenderServerPermissionAndPlayerBungeeAccess() {
        CommandSender sender = player(
                "Operator",
                LmCoreBridgeCommand.SEND_OTHER_PERMISSION,
                LmCoreBridgeCommand.SERVER_PERMISSION_PREFIX + "admin"
        );
        ProxiedPlayer targetPlayer = player("Steve");

        assertTrue(LmCoreBridgeCommand.canConnectPlayer(sender, targetPlayer, server("admin", true)));
        assertFalse(LmCoreBridgeCommand.canConnectPlayer(sender, targetPlayer, server("admin", false)));
    }

    @Test
    public void connectPlayerRejectsWhenSenderCannotUseTargetServer() {
        CommandSender sender = player("Operator", LmCoreBridgeCommand.SEND_OTHER_PERMISSION);
        ProxiedPlayer targetPlayer = player("Steve");

        assertFalse(LmCoreBridgeCommand.canConnectPlayer(sender, targetPlayer, server("admin", true)));
    }

    @Test
    public void consoleCanSendOtherOnlyWhenPlayerHasBungeeAccess() {
        CommandSender console = console();
        ProxiedPlayer targetPlayer = player("Steve");

        assertTrue(LmCoreBridgeCommand.canConnectPlayer(console, targetPlayer, server("admin", true)));
        assertFalse(LmCoreBridgeCommand.canConnectPlayer(console, targetPlayer, server("admin", false)));
    }

    private static CommandSender console() {
        return sender(CommandSender.class, "console");
    }

    private static ProxiedPlayer player(String name, String... permissions) {
        final Set<String> granted = new HashSet<String>(Arrays.asList(permissions));
        return sender(ProxiedPlayer.class, name, granted);
    }

    private static ServerInfo server(final String name, final boolean canAccess) {
        return (ServerInfo) Proxy.newProxyInstance(
                ServerInfo.class.getClassLoader(),
                new Class[]{ServerInfo.class},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        String methodName = method.getName();
                        if ("getName".equals(methodName)) {
                            return name;
                        }
                        if ("getAddress".equals(methodName)) {
                            return new InetSocketAddress("127.0.0.1", 25565);
                        }
                        if ("canAccess".equals(methodName)) {
                            return canAccess;
                        }
                        if ("isRestricted".equals(methodName)) {
                            return !canAccess;
                        }
                        return defaultValue(method.getReturnType());
                    }
                }
        );
    }

    private static <T extends CommandSender> T sender(Class<T> type, String name, String... permissions) {
        return sender(type, name, new HashSet<String>(Arrays.asList(permissions)));
    }

    @SuppressWarnings("unchecked")
    private static <T extends CommandSender> T sender(Class<T> type, final String name, final Set<String> permissions) {
        return (T) Proxy.newProxyInstance(
                type.getClassLoader(),
                new Class[]{type},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        String methodName = method.getName();
                        if ("getName".equals(methodName)) {
                            return name;
                        }
                        if ("hasPermission".equals(methodName)) {
                            return permissions.contains(String.valueOf(args[0]));
                        }
                        if ("getPermissions".equals(methodName) || "getGroups".equals(methodName)) {
                            return Collections.emptySet();
                        }
                        if ("isConnected".equals(methodName)) {
                            return true;
                        }
                        return defaultValue(method.getReturnType());
                    }
                }
        );
    }

    private static Object defaultValue(Class<?> returnType) {
        if (returnType == boolean.class) {
            return false;
        }
        if (returnType == int.class) {
            return 0;
        }
        if (returnType == long.class) {
            return 0L;
        }
        if (returnType == byte.class) {
            return (byte) 0;
        }
        if (returnType == void.class) {
            return null;
        }
        if (returnType == String.class) {
            return "";
        }
        return null;
    }
}
