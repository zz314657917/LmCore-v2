package cc.mcstory.lmcore.internal.scheduler;

import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class DefaultSchedulerServiceTest {
    @Test
    public void immediateOneShotTasksAreRemovedFromTracking() {
        Plugin owner = plugin("owner");
        DefaultSchedulerService service = new DefaultSchedulerService(null, new ImmediateBackend());
        AtomicInteger runs = new AtomicInteger();

        for (int i = 0; i < 10000; i++) {
            service.runAsync(owner, new Runnable() {
                @Override
                public void run() {
                    runs.incrementAndGet();
                }
            });
        }

        assertEquals(10000, runs.get());
        assertEquals(0, service.trackedTaskCount(owner));
    }

    @Test
    public void timerTasksRemainTrackedUntilCancelled() {
        Plugin owner = plugin("owner");
        DefaultSchedulerService service = new DefaultSchedulerService(null, new ImmediateBackend());

        FakeTask task = (FakeTask) service.runTimer(owner, new Runnable() {
            @Override
            public void run() {
            }
        }, 1L, 20L);

        assertEquals(1, service.trackedTaskCount(owner));
        service.cancelTasks(owner);
        assertTrue(task.cancelled);
        assertEquals(0, service.trackedTaskCount(owner));
    }

    @Test
    public void failedSchedulingDoesNotLeaveTrackedToken() {
        Plugin owner = plugin("owner");
        DefaultSchedulerService service = new DefaultSchedulerService(null, new FailingBackend());

        try {
            service.runAsync(owner, new Runnable() {
                @Override
                public void run() {
                }
            });
        } catch (IllegalStateException expected) {
            assertEquals("boom", expected.getMessage());
        }

        assertEquals(0, service.trackedTaskCount(owner));
    }

    private static Plugin plugin(final String name) {
        return (Plugin) Proxy.newProxyInstance(
                DefaultSchedulerServiceTest.class.getClassLoader(),
                new Class<?>[]{Plugin.class},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        if ("getName".equals(method.getName())) {
                            return name;
                        }
                        if ("toString".equals(method.getName())) {
                            return "Plugin{" + name + "}";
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

    private static class ImmediateBackend implements DefaultSchedulerService.SchedulerBackend {
        private final AtomicInteger ids = new AtomicInteger();

        @Override
        public BukkitTask runTask(Plugin owner, Runnable task) {
            task.run();
            return new FakeTask(ids.incrementAndGet(), owner, true);
        }

        @Override
        public BukkitTask runTaskAsynchronously(Plugin owner, Runnable task) {
            task.run();
            return new FakeTask(ids.incrementAndGet(), owner, false);
        }

        @Override
        public BukkitTask runTaskLater(Plugin owner, Runnable task, long delayTicks) {
            task.run();
            return new FakeTask(ids.incrementAndGet(), owner, true);
        }

        @Override
        public BukkitTask runTaskTimer(Plugin owner, Runnable task, long delayTicks, long periodTicks) {
            return new FakeTask(ids.incrementAndGet(), owner, true);
        }

        @Override
        public void cancelTasks(Plugin owner) {
        }
    }

    private static final class FailingBackend extends ImmediateBackend {
        @Override
        public BukkitTask runTaskAsynchronously(Plugin owner, Runnable task) {
            throw new IllegalStateException("boom");
        }
    }

    private static final class FakeTask implements BukkitTask {
        private final int id;
        private final Plugin owner;
        private final boolean sync;
        private boolean cancelled;

        private FakeTask(int id, Plugin owner, boolean sync) {
            this.id = id;
            this.owner = owner;
            this.sync = sync;
        }

        @Override
        public int getTaskId() {
            return id;
        }

        @Override
        public Plugin getOwner() {
            return owner;
        }

        @Override
        public boolean isSync() {
            return sync;
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }

        @Override
        public void cancel() {
            cancelled = true;
        }
    }
}
