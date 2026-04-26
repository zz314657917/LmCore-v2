package cc.mcstory.lmcore.internal.logs;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class LogCleanupExecution {
    private final File logsDirectory;
    private final boolean missingDirectory;
    private final boolean unreadableDirectory;
    private final int deletedCount;
    private final long deletedBytes;
    private final int failedCount;
    private final List<String> failedFiles;

    private LogCleanupExecution(File logsDirectory,
                                boolean missingDirectory,
                                boolean unreadableDirectory,
                                int deletedCount,
                                long deletedBytes,
                                int failedCount,
                                List<String> failedFiles) {
        this.logsDirectory = logsDirectory;
        this.missingDirectory = missingDirectory;
        this.unreadableDirectory = unreadableDirectory;
        this.deletedCount = deletedCount;
        this.deletedBytes = deletedBytes;
        this.failedCount = failedCount;
        this.failedFiles = Collections.unmodifiableList(new ArrayList<String>(failedFiles));
    }

    public static LogCleanupExecution missingDirectory(File logsDirectory) {
        return new LogCleanupExecution(logsDirectory, true, false, 0, 0L, 0, Collections.<String>emptyList());
    }

    public static LogCleanupExecution unreadableDirectory(File logsDirectory) {
        return new LogCleanupExecution(logsDirectory, false, true, 0, 0L, 0, Collections.<String>emptyList());
    }

    public static LogCleanupExecution completed(File logsDirectory,
                                                int deletedCount,
                                                long deletedBytes,
                                                int failedCount,
                                                List<String> failedFiles) {
        return new LogCleanupExecution(logsDirectory, false, false, deletedCount, deletedBytes, failedCount, failedFiles);
    }

    public File logsDirectory() {
        return logsDirectory;
    }

    public boolean isMissingDirectory() {
        return missingDirectory;
    }

    public boolean isUnreadableDirectory() {
        return unreadableDirectory;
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

    public List<String> failedFiles() {
        return failedFiles;
    }
}
