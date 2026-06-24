package cc.mcstory.lmcore.command;

import cc.mcstory.lmcore.api.PlayerStateSelftestResult;
import org.bukkit.command.CommandSender;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

final class PlayerStateCommand implements LmCoreSubCommand {
    private final LmCoreCommandContext context;

    PlayerStateCommand(LmCoreCommandContext context) {
        this.context = context;
    }

    @Override
    public String name() {
        return "playerstate";
    }

    @Override
    public void execute(final CommandSender sender, String[] args) {
        if (args.length < 2) {
            sendPlayerStateHelp(sender);
            return;
        }
        String action = args[1].toLowerCase(Locale.ENGLISH);
        if ("status".equals(action)) {
            runStatus(sender, args);
            return;
        }
        if ("transfers".equals(action)) {
            runTransfers(sender, args);
            return;
        }
        if ("reaper".equals(action) && args.length >= 3 && "run".equalsIgnoreCase(args[2])) {
            runReaper(sender);
            return;
        }
        if ("schema".equals(action)) {
            runSchema(sender);
            return;
        }
        if ("selftest".equals(action)) {
            runSelftest(sender, args);
            return;
        }
        sendPlayerStateHelp(sender);
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String[] args) {
        if (args.length == 2) {
            return context.filter(Arrays.asList("status", "transfers", "reaper", "schema", "selftest"), args[1]);
        }
        if (args.length == 3 && "reaper".equalsIgnoreCase(args[1])) {
            return context.filter(Collections.singletonList("run"), args[2]);
        }
        if (args.length == 3 && ("status".equalsIgnoreCase(args[1])
                || "transfers".equalsIgnoreCase(args[1])
                || "selftest".equalsIgnoreCase(args[1]))) {
            return context.filter(context.onlinePlayerNames(), args[2]);
        }
        return Collections.emptyList();
    }

    private void runStatus(final CommandSender sender, String[] args) {
        if (args.length < 3) {
            context.messages().sendPrefixed(sender, "&e用法: /lmcore playerstate status <玩家|UUID>");
            return;
        }
        final UUID playerId = context.resolvePlayerId(args[2]);
        if (playerId == null) {
            context.messages().sendPrefixed(sender, "&c找不到在线玩家，或 UUID 格式不正确。");
            return;
        }
        context.messages().sendPrefixed(sender, "&7正在查询玩家状态...");
        context.scheduler().runAsync(context.plugin(), new Runnable() {
            @Override
            public void run() {
                final List<String> lines;
                try {
                    lines = context.playerStates().playerStatusLines(playerId);
                } catch (Exception exception) {
                    sendPlayerStateAsyncError(sender, exception);
                    return;
                }
                sendPlayerStateAsyncLines(sender, "&b玩家状态诊断 &7(" + playerId + ")", lines);
            }
        });
    }

    private void runTransfers(final CommandSender sender, String[] args) {
        if (args.length < 3) {
            context.messages().sendPrefixed(sender, "&e用法: /lmcore playerstate transfers <玩家|UUID> [数量]");
            return;
        }
        final UUID playerId = context.resolvePlayerId(args[2]);
        if (playerId == null) {
            context.messages().sendPrefixed(sender, "&c找不到在线玩家，或 UUID 格式不正确。");
            return;
        }
        final int limit = args.length >= 4 ? context.parsePositiveInt(args[3], 10) : 10;
        context.messages().sendPrefixed(sender, "&7正在查询玩家 transfer intent...");
        context.scheduler().runAsync(context.plugin(), new Runnable() {
            @Override
            public void run() {
                final List<String> lines;
                try {
                    lines = context.playerStates().playerTransferLines(playerId, limit);
                } catch (Exception exception) {
                    sendPlayerStateAsyncError(sender, exception);
                    return;
                }
                sendPlayerStateAsyncLines(sender, "&b玩家 transfer intent &7(" + playerId + ")", lines);
            }
        });
    }

    private void runReaper(final CommandSender sender) {
        context.messages().sendPrefixed(sender, "&7正在执行 player-state transfer reaper...");
        context.scheduler().runAsync(context.plugin(), new Runnable() {
            @Override
            public void run() {
                final int expired;
                try {
                    expired = context.playerStates().runTransferReaper();
                } catch (Exception exception) {
                    sendPlayerStateAsyncError(sender, exception);
                    return;
                }
                context.scheduler().runSync(context.plugin(), new Runnable() {
                    @Override
                    public void run() {
                        context.messages().sendPrefixed(sender, "&a已标记 " + expired + " 个过期 transfer intent。");
                    }
                });
            }
        });
    }

    private void runSchema(final CommandSender sender) {
        context.messages().sendPrefixed(sender, "&7正在检查 player-state schema...");
        context.scheduler().runAsync(context.plugin(), new Runnable() {
            @Override
            public void run() {
                final List<String> lines;
                try {
                    lines = context.playerStates().schemaLines();
                } catch (Exception exception) {
                    sendPlayerStateAsyncError(sender, exception);
                    return;
                }
                sendPlayerStateAsyncLines(sender, "&b玩家状态 schema", lines);
            }
        });
    }

    private void runSelftest(final CommandSender sender, String[] args) {
        if (args.length < 3) {
            context.messages().sendPrefixed(sender, "&e用法: /lmcore playerstate selftest <玩家|UUID> [timeoutMillis]");
            return;
        }
        final UUID playerId = context.resolvePlayerId(args[2]);
        if (playerId == null) {
            context.messages().sendPrefixed(sender, "&c找不到在线玩家，或 UUID 格式不正确。");
            return;
        }
        final long timeoutMillis = args.length >= 4 ? context.parsePositiveInt(args[3], 5000) : 5000L;
        context.messages().sendPrefixed(sender, "&7正在执行 player-state selftest...");
        context.scheduler().runAsync(context.plugin(), new Runnable() {
            @Override
            public void run() {
                final PlayerStateSelftestResult result;
                try {
                    result = context.playerStates().selftest(playerId, timeoutMillis);
                } catch (Exception exception) {
                    sendPlayerStateAsyncError(sender, exception);
                    return;
                }
                context.scheduler().runSync(context.plugin(), new Runnable() {
                    @Override
                    public void run() {
                        context.messages().sendPrefixed(sender,
                                result.isSuccess() ? "&aPlayerState selftest PASS" : "&cPlayerState selftest FAIL");
                        context.messages().send(sender, "&7- &fplugin=" + result.getPluginKey()
                                + ", state-key=" + result.getStateKey()
                                + ", player=" + playerId);
                        context.messages().send(sender, "&7- &fensure=" + valueOrNone(result.getEnsureState())
                                + ", save=" + valueOrNone(result.getSaveResult())
                                + ", flush=" + result.isFlushSucceeded()
                                + ", release=" + result.isReleaseSucceeded());
                        context.messages().send(sender, "&7- &fpersisted=" + result.isPersisted()
                                + ", cleanup=" + result.isCleanupSucceeded()
                                + ", marker=" + result.getMarker()
                                + ", value=" + result.getValue());
                        if (!result.isSuccess()) {
                            context.messages().send(sender, "&7- &ferror=" + valueOrNone(result.getError()));
                        }
                    }
                });
            }
        });
    }

    private void sendPlayerStateHelp(CommandSender sender) {
        context.messages().send(sender, "&bLmCore 玩家状态命令:");
        context.messages().send(sender, "&7/lmcore playerstate status <玩家|UUID> &f- 查看本地与数据库 session");
        context.messages().send(sender, "&7/lmcore playerstate transfers <玩家|UUID> [数量] &f- 查看最近 transfer intent");
        context.messages().send(sender, "&7/lmcore playerstate reaper run &f- 手动标记过期 transfer intent");
        context.messages().send(sender, "&7/lmcore playerstate schema &f- 只读检查玩家状态协调表 schema");
        context.messages().send(sender, "&7/lmcore playerstate selftest <玩家|UUID> [timeoutMillis] &f- 运行 save/flush/release 自测");
    }

    private void sendPlayerStateAsyncLines(final CommandSender sender, final String title, final List<String> lines) {
        context.scheduler().runSync(context.plugin(), new Runnable() {
            @Override
            public void run() {
                context.messages().send(sender, title);
                for (String line : lines) {
                    context.messages().send(sender, "&7- &f" + line);
                }
            }
        });
    }

    private void sendPlayerStateAsyncError(final CommandSender sender, final Exception exception) {
        context.scheduler().runSync(context.plugin(), new Runnable() {
            @Override
            public void run() {
                context.messages().sendPrefixed(sender, "&c玩家状态诊断失败: " + context.rootMessage(exception));
            }
        });
    }

    private String valueOrNone(Object value) {
        return value == null ? "none" : String.valueOf(value);
    }
}
