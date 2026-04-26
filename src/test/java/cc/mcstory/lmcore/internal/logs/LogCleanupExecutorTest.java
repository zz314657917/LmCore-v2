package cc.mcstory.lmcore.internal.logs;

import org.junit.Test;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public final class LogCleanupExecutorTest {
    @Test
    public void cleanupShouldDeleteOnlyExpiredTopLevelLogFiles() throws Exception {
        Path root = Files.createTempDirectory("lmcore-log-cleanup");
        try {
            Path logsDir = Files.createDirectories(root.resolve("logs"));
            Path nestedDir = Files.createDirectories(logsDir.resolve("nested"));
            Path expiredLog = Files.write(logsDir.resolve("2026-03-01-1.log"), new byte[]{1});
            Path expiredCompressedLog = Files.write(logsDir.resolve("2026-03-01-2.log.gz"), new byte[]{2});
            Path latestLog = Files.write(logsDir.resolve("latest.log"), new byte[]{3});
            Path lockFile = Files.write(logsDir.resolve("latest.log.lck"), new byte[]{4});
            Path textFile = Files.write(logsDir.resolve("readme.txt"), new byte[]{5});
            Path recentLog = Files.write(logsDir.resolve("2026-04-17-1.log"), new byte[]{6});
            Path nestedLog = Files.write(nestedDir.resolve("2026-03-01-3.log"), new byte[]{7});

            long cutoffTimeMillis = System.currentTimeMillis() - 15L * 24L * 60L * 60L * 1000L;
            setLastModified(expiredLog, cutoffTimeMillis - 10_000L);
            setLastModified(expiredCompressedLog, cutoffTimeMillis - 10_000L);
            setLastModified(latestLog, cutoffTimeMillis - 10_000L);
            setLastModified(lockFile, cutoffTimeMillis - 10_000L);
            setLastModified(textFile, cutoffTimeMillis - 10_000L);
            setLastModified(recentLog, cutoffTimeMillis + 10_000L);
            setLastModified(nestedLog, cutoffTimeMillis - 10_000L);

            invokeCleanup(logsDir.toFile(), cutoffTimeMillis);

            assertFalse(Files.exists(expiredLog));
            assertFalse(Files.exists(expiredCompressedLog));
            assertTrue(Files.exists(latestLog));
            assertTrue(Files.exists(lockFile));
            assertTrue(Files.exists(textFile));
            assertTrue(Files.exists(recentLog));
            assertTrue(Files.exists(nestedDir));
            assertTrue(Files.exists(nestedLog));
        } finally {
            deleteRecursively(root);
        }
    }

    @Test
    public void cleanupShouldIgnoreMissingLogsDirectory() throws Exception {
        Path root = Files.createTempDirectory("lmcore-log-cleanup-missing");
        try {
            invokeCleanup(root.resolve("logs").toFile(), System.currentTimeMillis());
        } finally {
            deleteRecursively(root);
        }
    }

    private void invokeCleanup(File logsDir, long cutoffTimeMillis) throws Exception {
        Class<?> executorClass = loadExecutorClass();
        Method cleanup = executorClass.getMethod("cleanup", File.class, long.class);
        cleanup.invoke(null, logsDir, cutoffTimeMillis);
    }

    private Class<?> loadExecutorClass() {
        try {
            return Class.forName("cc.mcstory.lmcore.internal.logs.LogCleanupExecutor");
        } catch (ClassNotFoundException e) {
            fail("缺少日志清理执行器: " + e.getMessage());
            throw new IllegalStateException(e);
        }
    }

    private void setLastModified(Path path, long timeMillis) throws Exception {
        Files.setLastModifiedTime(path, java.nio.file.attribute.FileTime.fromMillis(timeMillis));
    }

    private void deleteRecursively(Path root) throws Exception {
        if (root == null || !Files.exists(root)) {
            return;
        }
        Files.walk(root)
                .sorted(Comparator.reverseOrder())
                .forEach(new java.util.function.Consumer<Path>() {
                    @Override
                    public void accept(Path path) {
                        try {
                            Files.deleteIfExists(path);
                        } catch (Exception ignored) {
                        }
                    }
                });
    }
}
