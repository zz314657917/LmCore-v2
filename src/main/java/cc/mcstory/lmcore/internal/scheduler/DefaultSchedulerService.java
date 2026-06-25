package cc.mcstory.lmcore.internal.scheduler;

import cc.mcstory.lmcore.api.SchedulerService;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public final class DefaultSchedulerService implements SchedulerService {
    private final JavaPlugin corePlugin;
    private final SchedulerBackend backend;
    private final ConcurrentMap<Plugin, Set<TaskToken>> tasks = new ConcurrentHashMap<Plugin, Set<TaskToken>>();

    public DefaultSchedulerService(JavaPlugin corePlugin) {
        this(corePlugin, new BukkitSchedulerBackend());
    }

    DefaultSchedulerService(JavaPlugin corePlugin, SchedulerBackend backend) {
        this.corePlugin = corePlugin;
        this.backend = backend == null ? new BukkitSchedulerBackend() : backend;
    }

    @Override
    public BukkitTask runSync(Plugin owner, Runnable task) {
        final Plugin actualOwner = owner(owner);
        TaskToken token = track(actualOwner);
        BukkitTask scheduled;
        try {
            scheduled = backend.runTask(actualOwner, wrapOnce(actualOwner, task, token));
        } catch (RuntimeException exception) {
            untrack(actualOwner, token);
            throw exception;
        } catch (Error error) {
            untrack(actualOwner, token);
            throw error;
        }
        token.setTask(scheduled);
        return scheduled;
    }

    @Override
    public BukkitTask runAsync(Plugin owner, Runnable task) {
        final Plugin actualOwner = owner(owner);
        TaskToken token = track(actualOwner);
        BukkitTask scheduled;
        try {
            scheduled = backend.runTaskAsynchronously(actualOwner, wrapOnce(actualOwner, task, token));
        } catch (RuntimeException exception) {
            untrack(actualOwner, token);
            throw exception;
        } catch (Error error) {
            untrack(actualOwner, token);
            throw error;
        }
        token.setTask(scheduled);
        return scheduled;
    }

    @Override
    public BukkitTask runLater(Plugin owner, Runnable task, long delayTicks) {
        final Plugin actualOwner = owner(owner);
        TaskToken token = track(actualOwner);
        BukkitTask scheduled;
        try {
            scheduled = backend.runTaskLater(actualOwner, wrapOnce(actualOwner, task, token), delayTicks);
        } catch (RuntimeException exception) {
            untrack(actualOwner, token);
            throw exception;
        } catch (Error error) {
            untrack(actualOwner, token);
            throw error;
        }
        token.setTask(scheduled);
        return scheduled;
    }

    @Override
    public BukkitTask runTimer(Plugin owner, Runnable task, long delayTicks, long periodTicks) {
        Plugin actualOwner = owner(owner);
        TaskToken token = track(actualOwner);
        BukkitTask scheduled;
        try {
            scheduled = backend.runTaskTimer(actualOwner, task, delayTicks, periodTicks);
        } catch (RuntimeException exception) {
            untrack(actualOwner, token);
            throw exception;
        } catch (Error error) {
            untrack(actualOwner, token);
            throw error;
        }
        token.setTask(scheduled);
        return scheduled;
    }

    @Override
    public void cancelTasks(Plugin owner) {
        Plugin actualOwner = owner(owner);
        Set<TaskToken> ownedTasks = tasks.remove(actualOwner);
        if (ownedTasks == null) {
            return;
        }
        for (TaskToken token : ownedTasks) {
            token.cancel();
        }
    }

    public void shutdown() {
        for (Plugin owner : tasks.keySet()) {
            cancelTasks(owner);
        }
        backend.cancelTasks(corePlugin);
    }

    int trackedTaskCount(Plugin owner) {
        Set<TaskToken> ownedTasks = tasks.get(owner(owner));
        return ownedTasks == null ? 0 : ownedTasks.size();
    }

    private Runnable wrapOnce(final Plugin owner, final Runnable task, final TaskToken token) {
        return new Runnable() {
            @Override
            public void run() {
                try {
                    task.run();
                } finally {
                    untrack(owner, token);
                }
            }
        };
    }

    private TaskToken track(Plugin owner) {
        TaskToken token = new TaskToken();
        Set<TaskToken> ownedTasks = tasks.get(owner);
        if (ownedTasks == null) {
            Set<TaskToken> created = Collections.newSetFromMap(new ConcurrentHashMap<TaskToken, Boolean>());
            Set<TaskToken> previous = tasks.putIfAbsent(owner, created);
            ownedTasks = previous == null ? created : previous;
        }
        ownedTasks.add(token);
        return token;
    }

    private void untrack(Plugin owner, TaskToken token) {
        Set<TaskToken> ownedTasks = tasks.get(owner);
        if (ownedTasks == null) {
            return;
        }
        ownedTasks.remove(token);
    }

    private Plugin owner(Plugin owner) {
        return owner == null ? corePlugin : owner;
    }

    interface SchedulerBackend {
        BukkitTask runTask(Plugin owner, Runnable task);

        BukkitTask runTaskAsynchronously(Plugin owner, Runnable task);

        BukkitTask runTaskLater(Plugin owner, Runnable task, long delayTicks);

        BukkitTask runTaskTimer(Plugin owner, Runnable task, long delayTicks, long periodTicks);

        void cancelTasks(Plugin owner);
    }

    private static final class BukkitSchedulerBackend implements SchedulerBackend {
        @Override
        public BukkitTask runTask(Plugin owner, Runnable task) {
            return Bukkit.getScheduler().runTask(owner, task);
        }

        @Override
        public BukkitTask runTaskAsynchronously(Plugin owner, Runnable task) {
            return Bukkit.getScheduler().runTaskAsynchronously(owner, task);
        }

        @Override
        public BukkitTask runTaskLater(Plugin owner, Runnable task, long delayTicks) {
            return Bukkit.getScheduler().runTaskLater(owner, task, delayTicks);
        }

        @Override
        public BukkitTask runTaskTimer(Plugin owner, Runnable task, long delayTicks, long periodTicks) {
            return Bukkit.getScheduler().runTaskTimer(owner, task, delayTicks, periodTicks);
        }

        @Override
        public void cancelTasks(Plugin owner) {
            Bukkit.getScheduler().cancelTasks(owner);
        }
    }

    private static final class TaskToken {
        private volatile BukkitTask task;

        private void setTask(BukkitTask task) {
            this.task = task;
        }

        private void cancel() {
            BukkitTask scheduled = task;
            if (scheduled != null) {
                scheduled.cancel();
            }
        }
    }
}
