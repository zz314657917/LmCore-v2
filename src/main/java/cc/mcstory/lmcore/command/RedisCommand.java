package cc.mcstory.lmcore.command;

import cc.mcstory.lmcore.api.RedisEventEnvelope;
import cc.mcstory.lmcore.api.RedisEventHandler;
import cc.mcstory.lmcore.api.RedisSubscription;
import org.bukkit.command.CommandSender;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

final class RedisCommand implements LmCoreSubCommand {
    private static final long SELFTEST_TIMEOUT_TICKS = 160L;

    private final LmCoreCommandContext context;

    RedisCommand(LmCoreCommandContext context) {
        this.context = context;
    }

    @Override
    public String name() {
        return "redis";
    }

    @Override
    public void execute(CommandSender sender, String[] args) {
        if (args.length < 2 || !"selftest".equalsIgnoreCase(args[1])) {
            sendRedisHelp(sender);
            return;
        }
        String eventId = "lmcore-selftest-" + UUID.randomUUID().toString();
        String topic = args.length >= 3 ? args[2].trim() : "lmcore.selftest." + eventId;
        if (topic.length() == 0) {
            context.messages().sendPrefixed(sender, "&e用法: /lmcore redis selftest [topic]");
            return;
        }
        if (topic.indexOf('*') >= 0) {
            context.messages().sendPrefixed(sender, "&cRedis selftest topic 不能包含通配符 *。");
            return;
        }
        if (!context.redis().enabled()) {
            context.messages().sendPrefixed(sender, "&cRedis selftest FAIL: redis disabled。");
            context.messages().send(sender, "&7- &fstatus=" + context.redis().statusMessage());
            return;
        }

        runSelfTest(sender, topic, eventId);
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String[] args) {
        if (args.length == 2) {
            return context.filter(Collections.singletonList("selftest"), args[1]);
        }
        if (args.length == 3 && "selftest".equalsIgnoreCase(args[1])) {
            return context.filter(Arrays.asList("lmcore.selftest", "player.selftest"), args[2]);
        }
        return Collections.emptyList();
    }

    private void runSelfTest(final CommandSender sender, final String topic, final String eventId) {
        final long startedAt = System.currentTimeMillis();
        final String serverId = currentServerId();
        final AtomicBoolean completed = new AtomicBoolean(false);
        final AtomicReference<RedisSubscription> subscriptionRef = new AtomicReference<RedisSubscription>();

        try {
            RedisSubscription subscription = context.redis().subscribe(context.plugin(), topic, new RedisEventHandler() {
                @Override
                public void handle(RedisEventEnvelope envelope) {
                    if (envelope == null || !eventId.equals(envelope.eventId())) {
                        return;
                    }
                    if (!completed.compareAndSet(false, true)) {
                        return;
                    }
                    closeQuietly(subscriptionRef.get());
                    context.messages().sendPrefixed(sender, "&aRedis selftest PASS。");
                    context.messages().send(sender, "&7- &ftopic=" + topic);
                    context.messages().send(sender, "&7- &feventId=" + eventId);
                    context.messages().send(sender, "&7- &fserver=" + serverId);
                    context.messages().send(sender, "&7- &freceived=true, elapsed-ms=" + (System.currentTimeMillis() - startedAt));
                }
            });
            subscriptionRef.set(subscription);
        } catch (RuntimeException exception) {
            context.messages().sendPrefixed(sender, "&cRedis selftest FAIL: subscribe failed。");
            context.messages().send(sender, "&7- &ferror=" + context.rootMessage(exception));
            return;
        }

        context.messages().sendPrefixed(sender, "&eRedis selftest started。");
        context.messages().send(sender, "&7- &ftopic=" + topic);
        context.messages().send(sender, "&7- &feventId=" + eventId);

        try {
            context.redis().publish(context.plugin(), new RedisEventEnvelope(
                    eventId,
                    topic,
                    serverId,
                    serverId,
                    null,
                    System.currentTimeMillis(),
                    "{\"type\":\"lmcore-redis-selftest\"}"
            ));
        } catch (RuntimeException exception) {
            if (completed.compareAndSet(false, true)) {
                closeQuietly(subscriptionRef.get());
                context.messages().sendPrefixed(sender, "&cRedis selftest FAIL: publish failed。");
                context.messages().send(sender, "&7- &ferror=" + context.rootMessage(exception));
            }
            return;
        }

        try {
            context.scheduler().runLater(context.plugin(), new Runnable() {
                @Override
                public void run() {
                    if (!completed.compareAndSet(false, true)) {
                        return;
                    }
                    closeQuietly(subscriptionRef.get());
                    context.messages().sendPrefixed(sender, "&cRedis selftest FAIL: timeout。");
                    context.messages().send(sender, "&7- &ftopic=" + topic);
                    context.messages().send(sender, "&7- &feventId=" + eventId);
                    context.messages().send(sender, "&7- &fstatus=" + context.redis().statusMessage());
                }
            }, SELFTEST_TIMEOUT_TICKS);
        } catch (RuntimeException exception) {
            if (completed.compareAndSet(false, true)) {
                closeQuietly(subscriptionRef.get());
                context.messages().sendPrefixed(sender, "&cRedis selftest FAIL: scheduler failed。");
                context.messages().send(sender, "&7- &ferror=" + context.rootMessage(exception));
            }
        }
    }

    private String currentServerId() {
        String serverId = context.serverIdentity().serverId();
        if (serverId == null || serverId.trim().isEmpty()) {
            return "unknown";
        }
        return serverId.trim();
    }

    private void closeQuietly(RedisSubscription subscription) {
        if (subscription == null) {
            return;
        }
        try {
            subscription.close();
        } catch (RuntimeException ignored) {
        }
    }

    private void sendRedisHelp(CommandSender sender) {
        context.messages().send(sender, "&bLmCore Redis 命令:");
        context.messages().send(sender, "&7/lmcore redis selftest [topic] &f- 发布并接收一次 Redis 事件自检");
        context.messages().send(sender, "&8该命令只验证 LmCore RedisEventService 的发布/订阅链路，不承载业务 payload。");
    }
}
