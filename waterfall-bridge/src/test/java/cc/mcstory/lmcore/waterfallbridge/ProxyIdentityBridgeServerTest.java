package cc.mcstory.lmcore.waterfallbridge;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

public final class ProxyIdentityBridgeServerTest {
    @Test
    public void requestInputStreamRejectsFramesOverConfiguredByteLimit() throws Exception {
        byte[] data = new byte[]{1, 2, 3, 4};
        ProxyIdentityBridgeServer.RequestInputStream input =
                new ProxyIdentityBridgeServer.RequestInputStream(
                        new ByteArrayInputStream(data),
                        3,
                        System.nanoTime() + TimeUnit.SECONDS.toNanos(1L)
                );

        assertEquals(1, input.read());
        assertEquals(2, input.read());
        assertEquals(3, input.read());
        try {
            input.read();
            fail("expected frame size rejection");
        } catch (IOException expected) {
            assertEquals("request frame is too large", expected.getMessage());
        }
    }

    @Test
    public void requestInputStreamRejectsExpiredDeadline() throws Exception {
        ProxyIdentityBridgeServer.RequestInputStream input =
                new ProxyIdentityBridgeServer.RequestInputStream(
                        new ByteArrayInputStream(new byte[]{1}),
                        8,
                        System.nanoTime() - TimeUnit.MILLISECONDS.toNanos(1L)
                );

        try {
            input.read();
            fail("expected deadline rejection");
        } catch (IOException expected) {
            assertEquals("request deadline exceeded", expected.getMessage());
        }
    }

    @Test
    public void replayNonceCacheRejectsDuplicateWithinTtlAndAllowsExpiredNonce() {
        ProxyIdentityBridgeServer.ReplayNonceCache cache = new ProxyIdentityBridgeServer.ReplayNonceCache();

        assertEquals(true, cache.mark("cell-01", "nonce-1", 1000L, 100L));
        assertEquals(false, cache.mark("cell-01", "nonce-1", 1050L, 100L));
        assertEquals(true, cache.mark("cell-01", "nonce-1", 1101L, 100L));
    }
}
