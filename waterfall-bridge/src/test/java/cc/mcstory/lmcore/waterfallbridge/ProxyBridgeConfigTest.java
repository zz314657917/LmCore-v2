package cc.mcstory.lmcore.waterfallbridge;

import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;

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
