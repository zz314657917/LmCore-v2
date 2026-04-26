package cc.mcstory.lmcore.internal.logs;

public final class LogCleanupRunResult {
    private final String trigger;
    private final boolean success;
    private final boolean skipped;
    private final boolean neverRun;
    private final long completedAtMillis;
    private final int deletedCount;
    private final long deletedBytes;
    private final int failedCount;
    private final String detail;

    private LogCleanupRunResult(String trigger,
                                boolean success,
                                boolean skipped,
                                boolean neverRun,
                                long completedAtMillis,
                                int deletedCount,
                                long deletedBytes,
                                int failedCount,
                                String detail) {
        this.trigger = trigger == null ? "" : trigger;
        this.success = success;
        this.skipped = skipped;
        this.neverRun = neverRun;
        this.completedAtMillis = completedAtMillis;
        this.deletedCount = deletedCount;
        this.deletedBytes = deletedBytes;
        this.failedCount = failedCount;
        this.detail = detail == null ? "" : detail;
    }

    public static LogCleanupRunResult neverRun() {
        return new LogCleanupRunResult("none", true, true, true, 0L, 0, 0L, 0, "尚未执行");
    }

    public static LogCleanupRunResult success(String trigger,
                                              int deletedCount,
                                              long deletedBytes,
                                              int failedCount,
                                              String detail) {
        return new LogCleanupRunResult(trigger, true, false, false,
                System.currentTimeMillis(), deletedCount, deletedBytes, failedCount, detail);
    }

    public static LogCleanupRunResult skipped(String trigger, String detail) {
        return new LogCleanupRunResult(trigger, true, true, false,
                System.currentTimeMillis(), 0, 0L, 0, detail);
    }

    public static LogCleanupRunResult failure(String trigger, String detail) {
        return new LogCleanupRunResult(trigger, false, false, false,
                System.currentTimeMillis(), 0, 0L, 0, detail);
    }

    public String trigger() {
        return trigger;
    }

    public boolean isSuccess() {
        return success;
    }

    public boolean isSkipped() {
        return skipped;
    }

    public boolean isNeverRun() {
        return neverRun;
    }

    public long completedAtMillis() {
        return completedAtMillis;
    }

    public int deletedCount() {
        return deletedCount;
    }

    public long deletedBytes() {
        return deletedBytes;
    }

    public int failedCount() {
        return failedCount;
    }

    public String detail() {
        return detail;
    }

    public String summary() {
        if (neverRun) {
            return detail;
        }
        if (skipped) {
            return "trigger=" + trigger + ", skipped, " + detail;
        }
        if (!success) {
            return "trigger=" + trigger + ", failed, " + detail;
        }
        StringBuilder builder = new StringBuilder();
        builder.append("trigger=").append(trigger)
                .append(", deleted=").append(deletedCount)
                .append(", freed-bytes=").append(deletedBytes);
        if (failedCount > 0) {
            builder.append(", failed=").append(failedCount);
        }
        if (detail.length() > 0) {
            builder.append(", ").append(detail);
        }
        return builder.toString();
    }
}
