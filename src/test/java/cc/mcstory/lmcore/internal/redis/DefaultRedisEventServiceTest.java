package cc.mcstory.lmcore.internal.redis;

import cc.mcstory.lmcore.api.RedisEventEnvelope;
import cc.mcstory.lmcore.api.RedisEventHandler;
import cc.mcstory.lmcore.api.SchedulerService;
import cc.mcstory.lmcore.api.ServerIdentityService;
import cc.mcstory.lmcore.internal.json.DefaultJsonService;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.scheduler.BukkitTask;
import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;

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
                1L,
                "{}"
        );

        Method dispatch = DefaultRedisEventService.class.getDeclaredMethod("dispatch", String.class);
        dispatch.setAccessible(true);
        dispatch.invoke(service, json.toJson(envelope));

        assertEquals(1, exactCalls.get());
        assertEquals(1, wildcardCalls.get());
        assertEquals(0, unrelatedCalls.get());
    }

    private SchedulerService immediateScheduler() {
        return new SchedulerService() {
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
        };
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
