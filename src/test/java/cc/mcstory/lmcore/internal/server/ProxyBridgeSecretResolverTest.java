package cc.mcstory.lmcore.internal.server;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class ProxyBridgeSecretResolverTest {
    private static final String VALID_SECRET = "0123456789abcdef0123456789abcdef";

    @Test
    public void readsSharedSecretFromFileBeforeYamlValue() throws Exception {
        File file = File.createTempFile("lmcore-bridge-secret", ".txt");
        try {
            Files.write(file.toPath(), VALID_SECRET.getBytes(StandardCharsets.UTF_8));
            YamlConfiguration config = new YamlConfiguration();
            config.set("server.proxy-bridge.shared-secret-file", file.getAbsolutePath());
            config.set("server.proxy-bridge.shared-secret", "yaml-secret-that-should-not-win");

            assertEquals(VALID_SECRET, ProxyBridgeSecretResolver.resolve(config));
        } finally {
            if (file.exists()) {
                file.delete();
            }
        }
    }

    @Test
    public void validatesMinimumSecretLength() {
        assertEquals("", ProxyBridgeSecretResolver.validationError(VALID_SECRET));
        assertTrue(ProxyBridgeSecretResolver.validationError("").contains("empty"));
        assertTrue(ProxyBridgeSecretResolver.validationError("short").contains("shorter"));
    }
}
