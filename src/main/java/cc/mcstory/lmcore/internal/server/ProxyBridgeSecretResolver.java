package cc.mcstory.lmcore.internal.server;

import org.bukkit.configuration.file.FileConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public final class ProxyBridgeSecretResolver {
    public static final int MIN_SHARED_SECRET_BYTES = 32;

    private ProxyBridgeSecretResolver() {
    }

    public static String resolve(FileConfiguration config) {
        if (config == null) {
            return "";
        }
        String envName = trimToEmpty(config.getString("server.proxy-bridge.shared-secret-env"));
        String fromEnv = readEnv(envName);
        if (!fromEnv.isEmpty()) {
            return fromEnv;
        }

        String filePath = trimToEmpty(config.getString("server.proxy-bridge.shared-secret-file"));
        String fromFile = readFile(filePath);
        if (!fromFile.isEmpty()) {
            return fromFile;
        }

        return trimToEmpty(config.getString("server.proxy-bridge.shared-secret"));
    }

    public static boolean hasMinimumEntropy(String secret) {
        return trimToEmpty(secret).getBytes(StandardCharsets.UTF_8).length >= MIN_SHARED_SECRET_BYTES;
    }

    public static String validationError(String secret) {
        String normalized = trimToEmpty(secret);
        if (normalized.isEmpty()) {
            return "server.proxy-bridge shared secret is empty";
        }
        if (!hasMinimumEntropy(normalized)) {
            return "server.proxy-bridge shared secret is shorter than " + MIN_SHARED_SECRET_BYTES + " UTF-8 bytes";
        }
        return "";
    }

    private static String readEnv(String name) {
        if (name.isEmpty()) {
            return "";
        }
        return trimToEmpty(System.getenv(name));
    }

    private static String readFile(String path) {
        if (path.isEmpty()) {
            return "";
        }
        try {
            byte[] bytes = Files.readAllBytes(new File(path).toPath());
            return trimToEmpty(new String(bytes, StandardCharsets.UTF_8));
        } catch (IOException exception) {
            return "";
        }
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }
}
