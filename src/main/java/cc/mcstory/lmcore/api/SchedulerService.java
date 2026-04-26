package cc.mcstory.lmcore.api;

import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

public interface SchedulerService {
    BukkitTask runSync(Plugin owner, Runnable task);

    BukkitTask runAsync(Plugin owner, Runnable task);

    BukkitTask runLater(Plugin owner, Runnable task, long delayTicks);

    BukkitTask runTimer(Plugin owner, Runnable task, long delayTicks, long periodTicks);

    void cancelTasks(Plugin owner);
}
