package cc.mcstory.lmcore.waterfallbridge;

import org.junit.Test;

import net.md_5.bungee.config.Configuration;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public final class ProxyBridgeConfigTest {
    private static final String VALID_SECRET = "0123456789abcdef0123456789abcdef";

    @Test(expected = IllegalStateException.class)
    public void rejectsEmptySharedSecretBeforeBindingBridgePort() {
        config("");
    }

    @Test(expected = IllegalStateException.class)
    public void rejectsShortSharedSecretBeforeBindingBridgePort() {
        config("short-secret");
    }

    @Test
    public void acceptsSharedSecretWithAtLeastThirtyTwoBytes() {
        ProxyBridgeConfig config = config(VALID_SECRET);

        assertEquals(VALID_SECRET, config.getSharedSecret());
    }

    @Test
    public void normalizesListenerRequestLimits() {
        ProxyBridgeConfig config = new ProxyBridgeConfig(
                "127.0.0.1",
                19132,
                VALID_SECRET,
                -1,
                0,
                -1,
                0,
                -1,
                0,
                -1,
                0,
                -1,
                false,
                Collections.<String, String>emptyMap(),
                false,
                false,
                "",
                Collections.<String, String>emptyMap(),
                true,
                5000,
                PlayerStateTransferMessages.DEFAULT_CHANNEL,
                "fail"
        );

        assertEquals(ProxyBridgeConfig.DEFAULT_REQUEST_DEADLINE_MS, config.getSocketTimeoutMs());
        assertEquals(ProxyBridgeConfig.DEFAULT_WORKER_THREADS, config.getWorkerThreads());
        assertEquals(ProxyBridgeConfig.DEFAULT_WORKER_QUEUE_SIZE, config.getWorkerQueueSize());
        assertEquals(ProxyBridgeConfig.DEFAULT_REQUEST_DEADLINE_MS, config.getRequestDeadlineMs());
        assertEquals(ProxyBridgeConfig.DEFAULT_MAX_REQUEST_BYTES, config.getMaxRequestBytes());
        assertEquals(ProxyBridgeConfig.DEFAULT_MAX_STRING_LENGTH, config.getMaxStringLength());
        assertEquals(ProxyBridgeConfig.DEFAULT_MAX_ADDRESS_CANDIDATES, config.getMaxAddressCandidates());
        assertEquals(ProxyBridgeConfig.DEFAULT_AUTH_TIMESTAMP_SKEW_MS, config.getAuthTimestampSkewMs());
        assertEquals(ProxyBridgeConfig.DEFAULT_AUTH_NONCE_TTL_MS, config.getAuthNonceTtlMs());
        assertFalse(config.isAllowUniquePortFallback());
        assertFalse(config.isResolveHostnames());
    }

    @Test
    public void resolvesPerServerSecretBeforeOptionalGlobalFallback() {
        Map<String, String> serverSecrets = new LinkedHashMap<String, String>();
        serverSecrets.put("cell-01", "cell01-secret-0123456789abcdef0123");
        ProxyBridgeConfig config = new ProxyBridgeConfig(
                "127.0.0.1",
                19132,
                VALID_SECRET,
                3000,
                ProxyBridgeConfig.DEFAULT_WORKER_THREADS,
                ProxyBridgeConfig.DEFAULT_WORKER_QUEUE_SIZE,
                ProxyBridgeConfig.DEFAULT_REQUEST_DEADLINE_MS,
                ProxyBridgeConfig.DEFAULT_MAX_REQUEST_BYTES,
                ProxyBridgeConfig.DEFAULT_MAX_STRING_LENGTH,
                ProxyBridgeConfig.DEFAULT_MAX_ADDRESS_CANDIDATES,
                ProxyBridgeConfig.DEFAULT_AUTH_TIMESTAMP_SKEW_MS,
                ProxyBridgeConfig.DEFAULT_AUTH_NONCE_TTL_MS,
                false,
                serverSecrets,
                false,
                false,
                "",
                Collections.<String, String>emptyMap(),
                true,
                5000,
                PlayerStateTransferMessages.DEFAULT_CHANNEL,
                "fail"
        );

        assertEquals("cell01-secret-0123456789abcdef0123", config.resolveSecretForServer("cell-01"));
        assertEquals("", config.resolveSecretForServer("cell-02"));
    }

    @Test
    public void optionalGlobalSecretFallbackIsExplicit() {
        ProxyBridgeConfig config = new ProxyBridgeConfig(
                "127.0.0.1",
                19132,
                VALID_SECRET,
                3000,
                ProxyBridgeConfig.DEFAULT_WORKER_THREADS,
                ProxyBridgeConfig.DEFAULT_WORKER_QUEUE_SIZE,
                ProxyBridgeConfig.DEFAULT_REQUEST_DEADLINE_MS,
                ProxyBridgeConfig.DEFAULT_MAX_REQUEST_BYTES,
                ProxyBridgeConfig.DEFAULT_MAX_STRING_LENGTH,
                ProxyBridgeConfig.DEFAULT_MAX_ADDRESS_CANDIDATES,
                ProxyBridgeConfig.DEFAULT_AUTH_TIMESTAMP_SKEW_MS,
                ProxyBridgeConfig.DEFAULT_AUTH_NONCE_TTL_MS,
                true,
                Collections.<String, String>emptyMap(),
                false,
                false,
                "",
                Collections.<String, String>emptyMap(),
                true,
                5000,
                PlayerStateTransferMessages.DEFAULT_CHANNEL,
                "fail"
        );

        assertEquals(VALID_SECRET, config.resolveSecretForServer("cell-02"));
    }

    @Test
    public void perServerSecretFileOverridesPlainYamlSecret() throws Exception {
        File file = File.createTempFile("lmcore-bridge-server-secret", ".txt");
        try {
            Files.write(file.toPath(), "file-secret-0123456789abcdef0123".getBytes(StandardCharsets.UTF_8));
            Configuration root = new Configuration();
            root.set("server-auth.secrets.cell-01", "plain-secret-0123456789abcdef012");
            root.set("server-auth.secret-files.cell-01", file.getAbsolutePath());

            ProxyBridgeConfig config = new ProxyBridgeConfig(
                    "127.0.0.1",
                    19132,
                    VALID_SECRET,
                    3000,
                    ProxyBridgeConfig.DEFAULT_WORKER_THREADS,
                    ProxyBridgeConfig.DEFAULT_WORKER_QUEUE_SIZE,
                    ProxyBridgeConfig.DEFAULT_REQUEST_DEADLINE_MS,
                    ProxyBridgeConfig.DEFAULT_MAX_REQUEST_BYTES,
                    ProxyBridgeConfig.DEFAULT_MAX_STRING_LENGTH,
                    ProxyBridgeConfig.DEFAULT_MAX_ADDRESS_CANDIDATES,
                    ProxyBridgeConfig.DEFAULT_AUTH_TIMESTAMP_SKEW_MS,
                    ProxyBridgeConfig.DEFAULT_AUTH_NONCE_TTL_MS,
                    false,
                    invokeLoadServerSecrets(root),
                    false,
                    false,
                    "",
                    Collections.<String, String>emptyMap(),
                    true,
                    5000,
                    PlayerStateTransferMessages.DEFAULT_CHANNEL,
                    "fail"
            );

            assertEquals("file-secret-0123456789abcdef0123", config.resolveSecretForServer("cell-01"));
        } finally {
            if (file.exists()) {
                file.delete();
            }
        }
    }

    private ProxyBridgeConfig config(String sharedSecret) {
        return new ProxyBridgeConfig(
                "127.0.0.1",
                19132,
                sharedSecret,
                3000,
                true,
                true,
                "",
                Collections.<String, String>emptyMap(),
                true,
                5000,
                PlayerStateTransferMessages.DEFAULT_CHANNEL,
                "fail"
        );
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> invokeLoadServerSecrets(Configuration root) throws Exception {
        java.lang.reflect.Method method = ProxyBridgeConfig.class.getDeclaredMethod("loadServerSecrets", Configuration.class);
        method.setAccessible(true);
        return (Map<String, String>) method.invoke(null, root);
    }
}
