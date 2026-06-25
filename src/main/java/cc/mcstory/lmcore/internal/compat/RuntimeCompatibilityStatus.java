package cc.mcstory.lmcore.internal.compat;

import cc.mcstory.lmcore.api.CompatService;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class RuntimeCompatibilityStatus {
    private static final String BYTECODE_TARGET = "Java 8";
    private static final String STRATEGY = "single-jar dual-version";
    private static final String SPLIT_ARTIFACT = "reserved";

    private RuntimeCompatibilityStatus() {
    }

    public static String summary(CompatService compat) {
        return summary(compat, null, null);
    }

    public static String summary(CompatService compat, String serverIdentityStatus, String playerDirectoryStatus) {
        if (compat == null) {
            return runtimeSummary(javaRuntime()) + ", runtime-readiness=" + runtimeReadiness(javaRuntime())
                    + ", bytecode-target=" + BYTECODE_TARGET
                    + ", bytecode-loadable-on-java17=true"
                    + ", strategy=" + STRATEGY + ", split-artifact=" + SPLIT_ARTIFACT
                    + ", compat=unavailable"
                    + bridgeSummary(serverIdentityStatus, playerDirectoryStatus);
        }
        return summary(javaRuntime(), compat.bukkitVersion(), compat.isLegacy(), compat.isModern(),
                serverIdentityStatus, playerDirectoryStatus);
    }

    public static String summary(String bukkitVersion, boolean legacy, boolean modern) {
        return summary(javaRuntime(), bukkitVersion, legacy, modern, null, null);
    }

    static String summary(String javaVersion,
                          String bukkitVersion,
                          boolean legacy,
                          boolean modern,
                          String serverIdentityStatus,
                          String playerDirectoryStatus) {
        return runtimeSummary(javaVersion)
                + ", runtime-readiness=" + runtimeReadiness(javaVersion)
                + ", bytecode-target=" + BYTECODE_TARGET
                + ", bytecode-loadable-on-java17=true"
                + ", strategy=" + STRATEGY
                + ", split-artifact=" + SPLIT_ARTIFACT
                + ", bukkit=" + safe(bukkitVersion)
                + ", bukkit-mode=" + bukkitMode(legacy, modern)
                + ", legacy=" + legacy
                + ", modern=" + modern
                + bridgeSummary(serverIdentityStatus, playerDirectoryStatus);
    }

    public static List<String> lines(CompatService compat) {
        return lines(compat, null, null);
    }

    public static List<String> lines(CompatService compat, String serverIdentityStatus, String playerDirectoryStatus) {
        List<String> lines = new ArrayList<String>();
        lines.add("Java runtime: " + javaRuntime() + " (major=" + javaRuntimeMajorText(javaRuntime())
                + ", readiness=" + runtimeReadiness(javaRuntime()) + ")");
        lines.add("Plugin bytecode target: " + BYTECODE_TARGET + " (loadable on Java 17+ JVM: true)");
        lines.add("Compatibility strategy: " + STRATEGY + ", split-artifact=" + SPLIT_ARTIFACT);
        if (compat == null) {
            lines.add("Bukkit compatibility: unavailable");
        } else {
            lines.add("Bukkit compatibility: bukkit=" + safe(compat.bukkitVersion())
                    + ", mode=" + bukkitMode(compat.isLegacy(), compat.isModern())
                    + " (legacy=" + compat.isLegacy()
                    + ", modern=" + compat.isModern() + ")");
        }
        lines.add("Proxy bridge identity: " + bridgeIdentityStatus(serverIdentityStatus));
        lines.add("Proxy bridge player directory: " + playerDirectoryBridgeStatus(playerDirectoryStatus));
        return lines;
    }

    static int parseJavaMajor(String version) {
        if (version == null) {
            return -1;
        }
        String trimmed = version.trim();
        if (trimmed.length() == 0) {
            return -1;
        }
        if (trimmed.startsWith("1.")) {
            return parseLeadingInt(trimmed.substring(2));
        }
        return parseLeadingInt(trimmed);
    }

    private static String runtimeSummary(String javaVersion) {
        return "java-runtime=" + safe(javaVersion) + " (major=" + javaRuntimeMajorText(javaVersion) + ")";
    }

    private static String javaRuntime() {
        return System.getProperty("java.version", "unknown");
    }

    private static String javaRuntimeMajorText(String javaVersion) {
        int major = parseJavaMajor(javaVersion);
        return major < 0 ? "unknown" : String.valueOf(major);
    }

    private static String runtimeReadiness(String javaVersion) {
        int major = parseJavaMajor(javaVersion);
        if (major < 0) {
            return "unknown";
        }
        if (major >= 17) {
            return "java17-plus";
        }
        if (major >= 8) {
            return "java8-to-16";
        }
        return "unsupported";
    }

    private static String bukkitMode(boolean legacy, boolean modern) {
        if (legacy) {
            return "legacy";
        }
        if (modern) {
            return "modern";
        }
        return "unknown";
    }

    private static String bridgeSummary(String serverIdentityStatus, String playerDirectoryStatus) {
        return ", proxy-identity=" + bridgeIdentityReadiness(serverIdentityStatus)
                + ", proxy-source=" + safe(valueOf(serverIdentityStatus, "source"))
                + ", proxy-server=" + safe(valueOf(serverIdentityStatus, "server-id"))
                + "/" + safe(valueOf(serverIdentityStatus, "server-group"))
                + ", proxy-directory=" + playerDirectoryBridgeReadiness(playerDirectoryStatus);
    }

    private static String bridgeIdentityStatus(String status) {
        return "readiness=" + bridgeIdentityReadiness(status)
                + ", source=" + safe(valueOf(status, "source"))
                + ", server=" + safe(valueOf(status, "server-id"))
                + "/" + safe(valueOf(status, "server-group"))
                + ", last-error=" + safe(valueOf(status, "last-error"));
    }

    private static String bridgeIdentityReadiness(String status) {
        String enabled = valueOf(status, "bridge-enabled");
        String source = valueOf(status, "source");
        String lastError = valueOf(status, "last-error");
        String upperError = lastError.toUpperCase(Locale.ENGLISH);
        if ("false".equalsIgnoreCase(enabled) || "disabled".equalsIgnoreCase(lastError)) {
            return "disabled";
        }
        if ("waterfall-bridge".equalsIgnoreCase(source) && "none".equalsIgnoreCase(lastError)) {
            return "ready";
        }
        if ("pending".equalsIgnoreCase(lastError)) {
            return "pending";
        }
        if (upperError.startsWith("INVALID_CONFIG")) {
            return "misconfigured";
        }
        if ("true".equalsIgnoreCase(enabled)) {
            return "degraded";
        }
        return "unknown";
    }

    private static String playerDirectoryBridgeStatus(String status) {
        return "readiness=" + playerDirectoryBridgeReadiness(status)
                + ", status=" + safeStatus(status);
    }

    private static String playerDirectoryBridgeReadiness(String status) {
        String normalized = safeStatus(status);
        String lower = normalized.toLowerCase(Locale.ENGLISH);
        if ("unavailable".equals(lower)) {
            return "unknown";
        }
        if (lower.startsWith("local-only")) {
            return "disabled";
        }
        if (lower.contains("shared secret is empty")
                || lower.contains("shared secret is shorter")
                || lower.contains("secret is empty")
                || lower.contains("secret is shorter")) {
            return "misconfigured";
        }
        if (lower.startsWith("bridge available")
                || lower.startsWith("bridge cache")
                || lower.startsWith("bridge refresh ok")) {
            return "ready";
        }
        if (lower.startsWith("bridge enabled")) {
            return "pending";
        }
        if (lower.contains("fallback") || lower.contains("failed")) {
            return "degraded";
        }
        return "unknown";
    }

    private static String valueOf(String status, String key) {
        if (status == null || key == null || key.length() == 0) {
            return "";
        }
        String marker = key + "=";
        int start = status.indexOf(marker);
        if (start < 0) {
            return "";
        }
        start += marker.length();
        int end = status.indexOf(',', start);
        if (end < 0) {
            end = status.length();
        }
        return status.substring(start, end).trim();
    }

    private static int parseLeadingInt(String value) {
        int end = 0;
        while (end < value.length() && Character.isDigit(value.charAt(end))) {
            end++;
        }
        if (end == 0) {
            return -1;
        }
        try {
            return Integer.parseInt(value.substring(0, end));
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static String safe(String value) {
        return value == null || value.length() == 0 ? "unknown" : value;
    }

    private static String safeStatus(String value) {
        return value == null || value.trim().length() == 0 ? "unavailable" : value.trim();
    }
}
