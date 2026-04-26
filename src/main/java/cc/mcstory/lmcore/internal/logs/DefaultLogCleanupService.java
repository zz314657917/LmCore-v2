package cc.mcstory.lmcore.internal.logs;

import cc.mcstory.lmcore.api.SchedulerService;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.logging.Level;

public final class DefaultLogCleanupService {
    private static final int DEFAULT_RETENTION_DAYS = 15;
    private static final int DEFAULT_INTERVAL_HOURS = 24;

    private final JavaPlugin plugin;
    private final SchedulerService scheduler;
    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile boolean enabled = true;
    private volatile int retentionDays = DEFAULT_RETENTION_DAYS;
    private volatile int intervalHours = DEFAULT_INTERVAL_HOURS;
    private volatile BukkitTask repeatingTask;
    private volatile LogCleanupRunResult lastResult = LogCleanupRunResult.neverRun();
    private volatile boolean initialized;

    public DefaultLogCleanupService(JavaPlugin plugin, SchedulerService scheduler) {
        this.plugin = plugin;
        this.scheduler = scheduler;
    }

    public synchronized void reload(FileConfiguration config) {
        enabled = config.getBoolean("log-cleanup.enabled", true);
        retentionDays = positive(config.getInt("log-cleanup.retention-days", DEFAULT_RETENTION_DAYS), DEFAULT_RETENTION_DAYS);
        intervalHours = positive(config.getInt("log-cleanup.interval-hours", DEFAULT_INTERVAL_HOURS), DEFAULT_INTERVAL_HOURS);

        cancelRepeatingTask();

        String trigger = initialized ? "reload" : "startup";
        initialized = true;
        if (!enabled) {
            lastResult = LogCleanupRunResult.skipped(trigger, "disabled by config");
            return;
        }

        final long periodTicks = intervalHours * 60L * 60L * 20L;
        repeatingTask = scheduler.runTimer(plugin, new Runnable() {
            @Override
            public void run() {
                startCleanup("scheduled", null);
            }
        }, periodTicks, periodTicks);
        startCleanup(trigger, null);
    }

    public TriggerResult runManualCleanup(Consumer<LogCleanupRunResult> completion) {
        if (!enabled) {
            return TriggerResult.DISABLED;
        }
        return startCleanup("manual", completion);
    }

    public synchronized void shutdown() {
        cancelRepeatingTask();
    }

    public boolean isEnabled() {
        return enabled;
    }

    public String statusMessage() {
        StringBuilder builder = new StringBuilder();
        builder.append(enabled ? "enabled" : "disabled");
        builder.append(", retention-days=").append(retentionDays);
        builder.append(", interval-hours=").append(intervalHours);
        builder.append(", dir=").append(logsDirectory().getAbsolutePath());
        builder.append(", running=").append(running.get());
        builder.append(", last=").append(lastResult.summary());
        return builder.toString();
    }

    public List<String> statusLines() {
        List<String> lines = new ArrayList<String>();
        lines.add("启用: " + enabled);
        lines.add("保留天数: " + retentionDays);
        lines.add("执行间隔小时: " + intervalHours);
        lines.add("目标目录: " + logsDirectory().getAbsolutePath());
        lines.add("运行中: " + running.get());
        lines.add("最近结果: " + describeLastResult());
        return lines;
    }

    private TriggerResult startCleanup(final String trigger, final Consumer<LogCleanupRunResult> completion) {
        if (!running.compareAndSet(false, true)) {
            return TriggerResult.BUSY;
        }

        final Settings settings = snapshotSettings();
        scheduler.runAsync(plugin, new Runnable() {
            @Override
            public void run() {
                LogCleanupRunResult result;
                try {
                    LogCleanupExecution execution = LogCleanupExecutor.cleanup(settings.logsDirectory, settings.cutoffTimeMillis());
                    result = buildResult(trigger, settings, execution);
                    lastResult = result;
                    logResult(result, execution);
                } catch (Throwable throwable) {
                    plugin.getLogger().log(Level.WARNING, "[log-cleanup] trigger=" + trigger + " failed", throwable);
                    result = LogCleanupRunResult.failure(trigger, rootMessage(throwable));
                    lastResult = result;
                } finally {
                    running.set(false);
                }
                if (completion != null) {
                    completion.accept(result);
                }
            }
        });
        return TriggerResult.STARTED;
    }

    private LogCleanupRunResult buildResult(String trigger, Settings settings, LogCleanupExecution execution) {
        if (execution.isMissingDirectory()) {
            return LogCleanupRunResult.skipped(trigger, "logs directory missing: " + settings.logsDirectory.getAbsolutePath());
        }
        if (execution.isUnreadableDirectory()) {
            return LogCleanupRunResult.failure(trigger, "logs directory unreadable: " + settings.logsDirectory.getAbsolutePath());
        }
        StringBuilder detail = new StringBuilder();
        detail.append("dir=").append(settings.logsDirectory.getAbsolutePath());
        if (execution.failedCount() > 0) {
            detail.append(", failed-files=").append(execution.failedCount());
        }
        return LogCleanupRunResult.success(
                trigger,
                execution.deletedCount(),
                execution.deletedBytes(),
                execution.failedCount(),
                detail.toString()
        );
    }

    private void logResult(LogCleanupRunResult result, LogCleanupExecution execution) {
        if (result.isSkipped()) {
            plugin.getLogger().info("[log-cleanup] " + result.summary());
            return;
        }
        if (result.isSuccess()) {
            plugin.getLogger().info("[log-cleanup] " + result.summary());
        } else {
            plugin.getLogger().warning("[log-cleanup] " + result.summary());
        }
        for (String failedFile : execution.failedFiles()) {
            plugin.getLogger().warning("[log-cleanup] failed to delete " + failedFile);
        }
    }

    private String describeLastResult() {
        LogCleanupRunResult result = lastResult;
        if (result == null || result.isNeverRun()) {
            return "尚未执行";
        }
        return formatTime(result.completedAtMillis()) + " / " + result.summary();
    }

    private Settings snapshotSettings() {
        return new Settings(logsDirectory(), retentionDays, intervalHours);
    }

    private File logsDirectory() {
        File dataFolder = plugin.getDataFolder();
        File pluginsDirectory = dataFolder == null ? null : dataFolder.getParentFile();
        if (pluginsDirectory != null
                && "plugins".equalsIgnoreCase(pluginsDirectory.getName())
                && pluginsDirectory.getParentFile() != null) {
            // Bukkit 插件数据目录通常位于 <server>/plugins/<PluginName>，这里回到服务端根目录。
            return new File(pluginsDirectory.getParentFile(), "logs");
        }
        return new File("logs");
    }

    private void cancelRepeatingTask() {
        BukkitTask task = repeatingTask;
        if (task != null) {
            task.cancel();
            repeatingTask = null;
        }
    }

    private int positive(int configured, int fallback) {
        return configured <= 0 ? fallback : configured;
    }

    private String formatTime(long timeMillis) {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ENGLISH);
        format.setTimeZone(TimeZone.getDefault());
        return format.format(new Date(timeMillis));
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }

    public enum TriggerResult {
        STARTED,
        DISABLED,
        BUSY
    }

    private static final class Settings {
        private final File logsDirectory;
        private final int retentionDays;
        private final int intervalHours;

        private Settings(File logsDirectory, int retentionDays, int intervalHours) {
            this.logsDirectory = logsDirectory;
            this.retentionDays = retentionDays;
            this.intervalHours = intervalHours;
        }

        private long cutoffTimeMillis() {
            return System.currentTimeMillis() - retentionDays * 24L * 60L * 60L * 1000L;
        }
    }
}
