package cc.mcstory.lmcore.internal.logs;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class LogCleanupExecutor {
    private LogCleanupExecutor() {
    }

    public static LogCleanupExecution cleanup(File logsDirectory, long cutoffTimeMillis) {
        if (logsDirectory == null || !logsDirectory.exists() || !logsDirectory.isDirectory()) {
            return LogCleanupExecution.missingDirectory(logsDirectory);
        }

        File[] children = logsDirectory.listFiles();
        if (children == null) {
            return LogCleanupExecution.unreadableDirectory(logsDirectory);
        }

        int deletedCount = 0;
        long deletedBytes = 0L;
        int failedCount = 0;
        List<String> failedFiles = new ArrayList<String>();
        for (File child : children) {
            if (child == null || !child.isFile()) {
                continue;
            }
            if (!isCleanupCandidate(child.getName())) {
                continue;
            }
            if (child.lastModified() >= cutoffTimeMillis) {
                continue;
            }

            long size = child.length();
            if (child.delete()) {
                deletedCount++;
                deletedBytes += size;
            } else {
                failedCount++;
                failedFiles.add(child.getAbsolutePath());
            }
        }
        return LogCleanupExecution.completed(logsDirectory, deletedCount, deletedBytes, failedCount, failedFiles);
    }

    static boolean isCleanupCandidate(String fileName) {
        if (fileName == null) {
            return false;
        }
        String lowerName = fileName.toLowerCase(Locale.ENGLISH);
        if ("latest.log".equals(lowerName)) {
            return false;
        }
        if (lowerName.endsWith(".lck")) {
            return false;
        }
        return lowerName.endsWith(".log") || lowerName.endsWith(".log.gz");
    }
}
