package cc.mcstory.lmcore.waterfallbridge;

import org.junit.Test;

import java.util.Collections;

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
        assertFalse(config.isAllowUniquePortFallback());
        assertFalse(config.isResolveHostnames());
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
}
