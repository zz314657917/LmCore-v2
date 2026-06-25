package cc.mcstory.lmcore.internal.redis;

import cc.mcstory.lmcore.api.RedisEventEnvelope;
import cc.mcstory.lmcore.api.RedisEventHandler;
import cc.mcstory.lmcore.api.SchedulerService;
import cc.mcstory.lmcore.api.ServerIdentityService;
import cc.mcstory.lmcore.internal.json.DefaultJsonService;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.scheduler.BukkitTask;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class DefaultRedisEventServiceTest {
    @Test
    public void dispatchShouldDeliverWildcardSubscription() throws Exception {
        final AtomicInteger exactCalls = new AtomicInteger();
        final AtomicInteger wildcardCalls = new AtomicInteger();
        final AtomicInteger unrelatedCalls = new AtomicInteger();
        DefaultJsonService json = new DefaultJsonService();
        DefaultRedisEventService service = new DefaultRedisEventService(
                null,
                immediateScheduler(),
                json,
                new TestServerIdentity("server-a")
        );
        Plugin owner = fakePlugin("RedisWildcardTest");
        service.subscribe(owner, "player.login", new RedisEventHandler() {
            @Override
            public void handle(RedisEventEnvelope envelope) {
                exactCalls.incrementAndGet();
            }
        });
        service.subscribe(owner, "player.*", new RedisEventHandler() {
            @Override
            public void handle(RedisEventEnvelope envelope) {
                wildcardCalls.incrementAndGet();
            }
        });
        service.subscribe(owner, "quest.*", new RedisEventHandler() {
            @Override
            public void handle(RedisEventEnvelope envelope) {
                unrelatedCalls.incrementAndGet();
            }
        });
        RedisEventEnvelope envelope = new RedisEventEnvelope(
                "event-1",
                "player.login",
                "server-b",
                null,
                null,
                System.currentTimeMillis(),
                "{}"
        );

        Method dispatch = DefaultRedisEventService.class.getDeclaredMethod("dispatch", String.class);
        dispatch.setAccessible(true);
        dispatch.invoke(service, json.toJson(envelope));

        assertEquals(1, exactCalls.get());
        assertEquals(1, wildcardCalls.get());
        assertEquals(0, unrelatedCalls.get());
    }

    @Test
    public void dispatchShouldDropDuplicateEventId() throws Exception {
        final AtomicInteger calls = new AtomicInteger();
        DefaultJsonService json = new DefaultJsonService();
        DefaultRedisEventService service = newService(json);
        Plugin owner = fakePlugin("RedisDuplicateTest");
        service.subscribe(owner, "player.login", new RedisEventHandler() {
            @Override
            public void handle(RedisEventEnvelope envelope) {
                calls.incrementAndGet();
            }
        });
        RedisEventEnvelope envelope = envelope("event-duplicate", "player.login", "{}");

        dispatch(service, json, envelope);
        dispatch(service, json, envelope);

        assertEquals(1, calls.get());
    }

    @Test
    public void dispatchShouldDropOversizedAndStaleEventsBeforeScheduling() throws Exception {
        final AtomicInteger runSyncCalls = new AtomicInteger();
        DefaultJsonService json = new DefaultJsonService();
        DefaultRedisEventService service = new DefaultRedisEventService(
                null,
                countingScheduler(runSyncCalls),
                json,
                new TestServerIdentity("server-a")
        );
        Plugin owner = fakePlugin("RedisValidationTest");
        service.subscribe(owner, "player.login", new RedisEventHandler() {
            @Override
            public void handle(RedisEventEnvelope envelope) {
                throw new AssertionError("invalid envelope should not be delivered");
            }
        });
        RedisEventEnvelope stale = new RedisEventEnvelope(
                "event-stale",
                "player.login",
                "server-b",
                null,
                null,
                System.currentTimeMillis() - 3600000L,
                "{}"
        );
        RedisEventEnvelope oversizedPayload = envelope("event-large-payload", "player.login", repeat('x', 33000));

        dispatch(service, json, stale);
        dispatch(service, json, oversizedPayload);
        dispatchRaw(service, repeat('x', 66000));

        assertEquals(0, runSyncCalls.get());
    }

    @Test
    public void signingSecretShouldRejectUnsignedAndTamperedEvents() throws Exception {
        final AtomicInteger calls = new AtomicInteger();
        DefaultJsonService json = new DefaultJsonService();
        DefaultRedisEventService service = newService(json);
        setSigningConfig(service, "0123456789abcdef0123456789abcdef");
        Plugin owner = fakePlugin("RedisSigningTest");
        service.subscribe(owner, "player.login", new RedisEventHandler() {
            @Override
            public void handle(RedisEventEnvelope envelope) {
                calls.incrementAndGet();
            }
        });

        dispatch(service, json, envelope("event-unsigned", "player.login", "{}"));
        RedisEventEnvelope signed = sign(service, envelope("event-signed", "player.login", "{}"));
        dispatch(service, json, signed);
        RedisEventEnvelope tampered = new RedisEventEnvelope(
                signed.eventId(),
                signed.topic(),
                signed.originServerId(),
                signed.targetServerId(),
                signed.targetPlayerId(),
                signed.occurredAt(),
                "{\"changed\":true}",
                signed.signature()
        );
        dispatch(service, json, tampered);

        assertEquals(1, calls.get());
    }

    @Test
    public void shortSigningSecretDisablesRedisRuntime() {
        DefaultRedisEventService service = newService(new DefaultJsonService());
        YamlConfiguration config = new YamlConfiguration();
        config.set("redis.enabled", true);
        config.set("redis.signing-secret", "short");

        service.reload(config);

        assertFalse(service.enabled());
        assertTrue(service.statusMessage().contains("signing secret is too short"));
    }

    @Test
    public void publishPreparationShouldFillMissingIdAndCurrentTimestamp() throws Exception {
        DefaultRedisEventService service = newService(new DefaultJsonService());
        RedisEventEnvelope prepared = prepareForPublish(service, new RedisEventEnvelope(
                "",
                " Player.Login ",
                "server-b",
                null,
                null,
                1L,
                "{}"
        ));

        assertTrue(prepared.eventId().length() > 0);
        assertEquals("player.login", prepared.topic());
        assertTrue(System.currentTimeMillis() - prepared.occurredAt() < 5000L);
    }

    private SchedulerService immediateScheduler() {
        return countingScheduler(new AtomicInteger());
    }

    private SchedulerService countingScheduler(final AtomicInteger runSyncCalls) {
        return new SchedulerService() {
            @Override
            public BukkitTask runSync(Plugin owner, Runnable task) {
                runSyncCalls.incrementAndGet();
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
        };
    }

    private DefaultRedisEventService newService(DefaultJsonService json) {
        return new DefaultRedisEventService(
                null,
                immediateScheduler(),
                json,
                new TestServerIdentity("server-a")
        );
    }

    private RedisEventEnvelope envelope(String eventId, String topic, String payloadJson) {
        return new RedisEventEnvelope(
                eventId,
                topic,
                "server-b",
                null,
                null,
                System.currentTimeMillis(),
                payloadJson
        );
    }

    private void dispatch(DefaultRedisEventService service, DefaultJsonService json, RedisEventEnvelope envelope) throws Exception {
        dispatchRaw(service, json.toJson(envelope));
    }

    private void dispatchRaw(DefaultRedisEventService service, String raw) throws Exception {
        Method dispatch = DefaultRedisEventService.class.getDeclaredMethod("dispatch", String.class);
        dispatch.setAccessible(true);
        dispatch.invoke(service, raw);
    }

    private RedisEventEnvelope sign(DefaultRedisEventService service, RedisEventEnvelope envelope) throws Exception {
        Method sign = DefaultRedisEventService.class.getDeclaredMethod("signForPublish", RedisEventEnvelope.class);
        sign.setAccessible(true);
        return (RedisEventEnvelope) sign.invoke(service, envelope);
    }

    private RedisEventEnvelope prepareForPublish(DefaultRedisEventService service, RedisEventEnvelope envelope) throws Exception {
        Method prepare = DefaultRedisEventService.class.getDeclaredMethod("prepareForPublish", RedisEventEnvelope.class);
        prepare.setAccessible(true);
        return (RedisEventEnvelope) prepare.invoke(service, envelope);
    }

    private void setSigningConfig(DefaultRedisEventService service, String secret) throws Exception {
        RedisRuntimeConfig config = new RedisRuntimeConfig(
                true,
                "127.0.0.1",
                6379,
                0,
                null,
                null,
                false,
                "lmcore:events",
                3000,
                5000L,
                secret
        );
        Field field = DefaultRedisEventService.class.getDeclaredField("config");
        field.setAccessible(true);
        field.set(service, config);
    }

    private String repeat(char value, int count) {
        StringBuilder builder = new StringBuilder(count);
        for (int i = 0; i < count; i++) {
            builder.append(value);
        }
        return builder.toString();
    }

    private Plugin fakePlugin(final String name) {
        final PluginDescriptionFile description =
                new PluginDescriptionFile(name, "1.0.0", "example.Main");
        InvocationHandler handler = new InvocationHandler() {
            @Override
            public Object invoke(Object proxy, Method method, Object[] args) {
                String methodName = method.getName();
                if ("getDescription".equals(methodName)) {
                    return description;
                }
                if ("getName".equals(methodName)) {
                    return name;
                }
                if ("isEnabled".equals(methodName)) {
                    return true;
                }
                if ("hashCode".equals(methodName)) {
                    return System.identityHashCode(proxy);
                }
                if ("equals".equals(methodName)) {
                    return proxy == args[0];
                }
                if ("toString".equals(methodName)) {
                    return "FakePlugin(" + name + ")";
                }
                Class<?> returnType = method.getReturnType();
                if (returnType.equals(boolean.class)) {
                    return false;
                }
                if (returnType.equals(int.class)) {
                    return 0;
                }
                if (returnType.equals(long.class)) {
                    return 0L;
                }
                return null;
            }
        };
        return (Plugin) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{Plugin.class},
                handler
        );
    }

    private static final class TestServerIdentity implements ServerIdentityService {
        private final String serverId;

        private TestServerIdentity(String serverId) {
            this.serverId = serverId;
        }

        @Override
        public String serverId() {
            return serverId;
        }

        @Override
        public String serverGroup() {
            return "default";
        }

        @Override
        public String serverDisplayName() {
            return serverId;
        }

        @Override
        public String statusMessage() {
            return "test";
        }
    }
}
