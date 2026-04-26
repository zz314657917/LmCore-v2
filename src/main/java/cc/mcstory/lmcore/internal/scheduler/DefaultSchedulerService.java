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
import java.util.concurrent.atomic.AtomicReference;

public final class DefaultSchedulerService implements SchedulerService {
    private final JavaPlugin corePlugin;
    private final ConcurrentMap<Plugin, Set<BukkitTask>> tasks = new ConcurrentHashMap<Plugin, Set<BukkitTask>>();

    public DefaultSchedulerService(JavaPlugin corePlugin) {
        this.corePlugin = corePlugin;
    }

    @Override
    public BukkitTask runSync(Plugin owner, Runnable task) {
        final Plugin actualOwner = owner(owner);
        final AtomicReference<BukkitTask> reference = new AtomicReference<BukkitTask>();
        BukkitTask scheduled = Bukkit.getScheduler().runTask(actualOwner, wrapOnce(actualOwner, task, reference));
        reference.set(scheduled);
        track(actualOwner, scheduled);
        return scheduled;
    }

    @Override
    public BukkitTask runAsync(Plugin owner, Runnable task) {
        final Plugin actualOwner = owner(owner);
        final AtomicReference<BukkitTask> reference = new AtomicReference<BukkitTask>();
        BukkitTask scheduled = Bukkit.getScheduler().runTaskAsynchronously(actualOwner, wrapOnce(actualOwner, task, reference));
        reference.set(scheduled);
        track(actualOwner, scheduled);
        return scheduled;
    }

    @Override
    public BukkitTask runLater(Plugin owner, Runnable task, long delayTicks) {
        final Plugin actualOwner = owner(owner);
        final AtomicReference<BukkitTask> reference = new AtomicReference<BukkitTask>();
        BukkitTask scheduled = Bukkit.getScheduler().runTaskLater(actualOwner, wrapOnce(actualOwner, task, reference), delayTicks);
        reference.set(scheduled);
        track(actualOwner, scheduled);
        return scheduled;
    }

    @Override
    public BukkitTask runTimer(Plugin owner, Runnable task, long delayTicks, long periodTicks) {
        Plugin actualOwner = owner(owner);
        BukkitTask scheduled = Bukkit.getScheduler().runTaskTimer(actualOwner, task, delayTicks, periodTicks);
        track(actualOwner, scheduled);
        return scheduled;
    }

    @Override
    public void cancelTasks(Plugin owner) {
        Plugin actualOwner = owner(owner);
        Set<BukkitTask> ownedTasks = tasks.remove(actualOwner);
        if (ownedTasks == null) {
            return;
        }
        for (BukkitTask task : ownedTasks) {
            task.cancel();
        }
    }

    public void shutdown() {
        for (Plugin owner : tasks.keySet()) {
            cancelTasks(owner);
        }
        Bukkit.getScheduler().cancelTasks(corePlugin);
    }

    private Runnable wrapOnce(final Plugin owner, final Runnable task, final AtomicReference<BukkitTask> reference) {
        return new Runnable() {
            @Override
            public void run() {
                try {
                    task.run();
                } finally {
                    BukkitTask scheduled = reference.get();
                    if (scheduled != null) {
                        Set<BukkitTask> ownedTasks = tasks.get(owner);
                        if (ownedTasks != null) {
                            ownedTasks.remove(scheduled);
                        }
                    }
                }
            }
        };
    }

    private void track(Plugin owner, BukkitTask task) {
        Set<BukkitTask> ownedTasks = tasks.get(owner);
        if (ownedTasks == null) {
            Set<BukkitTask> created = Collections.newSetFromMap(new ConcurrentHashMap<BukkitTask, Boolean>());
            Set<BukkitTask> previous = tasks.putIfAbsent(owner, created);
            ownedTasks = previous == null ? created : previous;
        }
        ownedTasks.add(task);
    }

    private Plugin owner(Plugin owner) {
        return owner == null ? corePlugin : owner;
    }
}
