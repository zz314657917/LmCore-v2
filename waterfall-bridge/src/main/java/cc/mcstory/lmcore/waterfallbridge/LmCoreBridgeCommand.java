package cc.mcstory.lmcore.waterfallbridge;

import net.md_5.bungee.api.ChatColor;
import net.md_5.bungee.api.config.ServerInfo;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.plugin.Command;
import net.md_5.bungee.api.CommandSender;
import net.md_5.bungee.api.event.ServerConnectEvent;

import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

public final class LmCoreBridgeCommand extends Command {
    static final String NAME = "lmcorebridge";
    static final String ALIAS = "lmcb";
    static final String LIST_PERMISSION = "lmcorebridge.command.list";
    static final String STATUS_PERMISSION = "lmcorebridge.command.status";
    static final String SEND_SELF_PERMISSION = "lmcorebridge.command.send.self";
    static final String SEND_OTHER_PERMISSION = "lmcorebridge.command.send.other";
    static final String ADMIN_PERMISSION = "lmcorebridge.command.admin";
    static final String SERVER_PERMISSION_PREFIX = "lmcorebridge.server.";

    private final LmCoreWaterfallBridgePlugin plugin;

    public LmCoreBridgeCommand(LmCoreWaterfallBridgePlugin plugin) {
        super(NAME, null, ALIAS);
        this.plugin = plugin;
    }

    @Override
    public void execute(CommandSender sender, String[] args) {
        CommandRequest request = parse(args);
        switch (request.action()) {
            case LIST_SERVERS:
                listServers(sender);
                return;
            case STATUS:
                sendStatus(sender);
                return;
            case SEND_SELF:
                sendSelf(sender, request.targetServer());
                return;
            case SEND_PLAYER:
                sendPlayer(sender, request.playerName(), request.targetServer());
                return;
            case HELP:
            default:
                sendHelp(sender);
        }
    }

    static CommandRequest parse(String[] args) {
        if (args == null || args.length == 0) {
            return CommandRequest.help();
        }
        String action = args[0];
        if ("servers".equalsIgnoreCase(action) && args.length == 1) {
            return CommandRequest.listServers();
        }
        if ("status".equalsIgnoreCase(action) && args.length == 1) {
            return CommandRequest.status();
        }
        if ("send".equalsIgnoreCase(action)) {
            if (args.length == 2) {
                return CommandRequest.sendSelf(args[1]);
            }
            if (args.length == 3) {
                return CommandRequest.sendPlayer(args[1], args[2]);
            }
        }
        return CommandRequest.help();
    }

    private void listServers(CommandSender sender) {
        if (!hasCommandPermission(sender, LIST_PERMISSION)) {
            sendMissingPermission(sender, LIST_PERMISSION);
            return;
        }
        Map<String, ServerInfo> servers = plugin.getProxy().getServers();
        if (servers.isEmpty()) {
            send(sender, "&cNo backend servers are registered.");
            return;
        }
        TreeSet<String> visible = new TreeSet<String>();
        for (ServerInfo server : servers.values()) {
            if (canAccessServer(sender, server)) {
                visible.add(server.getName());
            }
        }
        if (visible.isEmpty()) {
            send(sender, "&cNo backend servers are visible.");
            return;
        }
        send(sender, "&aServers: &f" + String.join(", ", visible));
    }

    private void sendStatus(CommandSender sender) {
        if (!hasCommandPermission(sender, STATUS_PERMISSION)) {
            sendMissingPermission(sender, STATUS_PERMISSION);
            return;
        }
        Map<String, ServerInfo> servers = plugin.getProxy().getServers();
        send(sender, "&aLmCoreWaterfallBridge status");
        send(sender, "&7Proxy: &f" + plugin.getProxyRuntimeIdentity().toDiagnosticLine());
        send(sender, "&7Registered servers: &f" + servers.size());
    }

    private void sendSelf(CommandSender sender, String targetServer) {
        if (!(sender instanceof ProxiedPlayer)) {
            send(sender, "&cConsole usage: /lmcorebridge send <player> <server>");
            return;
        }
        if (!hasCommandPermission(sender, SEND_SELF_PERMISSION)) {
            sendMissingPermission(sender, SEND_SELF_PERMISSION);
            return;
        }
        connect(sender, (ProxiedPlayer) sender, targetServer);
    }

    private void sendPlayer(CommandSender sender, String playerName, String targetServer) {
        if (!hasCommandPermission(sender, SEND_OTHER_PERMISSION)) {
            sendMissingPermission(sender, SEND_OTHER_PERMISSION);
            return;
        }
        ProxiedPlayer player = plugin.getProxy().getPlayer(playerName);
        if (player == null || !player.isConnected()) {
            send(sender, "&cPlayer is not online: " + playerName);
            return;
        }
        connect(sender, player, targetServer);
    }

    private void connect(CommandSender sender, ProxiedPlayer player, String targetServer) {
        ServerInfo target = plugin.getProxy().getServerInfo(targetServer);
        if (target == null) {
            send(sender, "&cUnknown server: " + targetServer);
            return;
        }
        if (!canConnectPlayer(sender, player, target)) {
            send(sender, "&cPlayer does not have access to this server.");
            return;
        }
        if (player.getServer() != null
                && player.getServer().getInfo() != null
                && target.getName().equalsIgnoreCase(player.getServer().getInfo().getName())) {
            send(sender, "&ePlayer is already on " + target.getName() + ".");
            return;
        }
        player.connect(target, ServerConnectEvent.Reason.COMMAND);
        send(sender, "&aTransfer requested: " + player.getName() + " -> " + target.getName());
    }

    private void sendHelp(CommandSender sender) {
        if (hasCommandPermission(sender, LIST_PERMISSION)) {
            send(sender, "&e/lmcorebridge servers");
        }
        if (hasCommandPermission(sender, STATUS_PERMISSION)) {
            send(sender, "&e/lmcorebridge status");
        }
        if (hasCommandPermission(sender, SEND_SELF_PERMISSION)) {
            send(sender, "&e/lmcorebridge send <server>");
        }
        if (hasCommandPermission(sender, SEND_OTHER_PERMISSION)) {
            send(sender, "&e/lmcorebridge send <player> <server>");
        }
    }

    static boolean hasCommandPermission(CommandSender sender, String permission) {
        if (sender == null) {
            return false;
        }
        return !(sender instanceof ProxiedPlayer)
                || sender.hasPermission(permission)
                || sender.hasPermission(ADMIN_PERMISSION);
    }

    static boolean canConnectPlayer(CommandSender sender, ProxiedPlayer player, ServerInfo target) {
        if (sender == null || player == null || target == null) {
            return false;
        }
        if (!target.canAccess(player)) {
            return false;
        }
        return isConsoleSender(sender)
                || sender.hasPermission(ADMIN_PERMISSION)
                || hasServerPermission(sender, target);
    }

    static boolean canAccessServer(CommandSender sender, ServerInfo target) {
        if (sender == null || target == null) {
            return false;
        }
        if (!isConsoleSender(sender) && !target.canAccess(sender)) {
            return false;
        }
        return hasServerPermission(sender, target);
    }

    private static boolean hasServerPermission(CommandSender sender, ServerInfo target) {
        if (sender == null || target == null) {
            return false;
        }
        return isConsoleSender(sender)
                || sender.hasPermission(ADMIN_PERMISSION)
                || hasExactOrLowercasePermission(sender, SERVER_PERMISSION_PREFIX + target.getName());
    }

    private static boolean hasExactOrLowercasePermission(CommandSender sender, String permission) {
        if (sender.hasPermission(permission)) {
            return true;
        }
        String lower = permission.toLowerCase(Locale.ROOT);
        return !lower.equals(permission) && sender.hasPermission(lower);
    }

    private static boolean isConsoleSender(CommandSender sender) {
        return !(sender instanceof ProxiedPlayer);
    }

    private void sendMissingPermission(CommandSender sender, String permission) {
        send(sender, "&cMissing permission: " + permission);
    }

    private void send(CommandSender sender, String message) {
        if (sender != null) {
            sender.sendMessage(ChatColor.translateAlternateColorCodes('&', message));
        }
    }

    enum Action {
        HELP,
        LIST_SERVERS,
        STATUS,
        SEND_SELF,
        SEND_PLAYER
    }

    static final class CommandRequest {
        private final Action action;
        private final String playerName;
        private final String targetServer;

        private CommandRequest(Action action, String playerName, String targetServer) {
            this.action = action;
            this.playerName = playerName;
            this.targetServer = targetServer;
        }

        static CommandRequest help() {
            return new CommandRequest(Action.HELP, null, null);
        }

        static CommandRequest listServers() {
            return new CommandRequest(Action.LIST_SERVERS, null, null);
        }

        static CommandRequest status() {
            return new CommandRequest(Action.STATUS, null, null);
        }

        static CommandRequest sendSelf(String targetServer) {
            return new CommandRequest(Action.SEND_SELF, null, targetServer);
        }

        static CommandRequest sendPlayer(String playerName, String targetServer) {
            return new CommandRequest(Action.SEND_PLAYER, playerName, targetServer);
        }

        Action action() {
            return action;
        }

        String playerName() {
            return playerName;
        }

        String targetServer() {
            return targetServer;
        }
    }
}
