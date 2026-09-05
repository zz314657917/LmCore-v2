package cc.mcstory.lmcore.waterfallbridge;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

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

    @Test
    public void bridgeResponseSignatureMatchesBukkitTestVector() throws Exception {
        assertEquals(
                "45dacb82a7ef9aa5487e050d56a6e5b1e56e6eed6401330ce78efd5ea7725fbb",
                ProxyBridgeProtocol.signResponse(
                        "0123456789abcdef0123456789abcdef",
                        ProxyBridgeProtocol.OP_LIST_PLAYERS,
                        "cell-01",
                        123456789L,
                        "nonce-1",
                        true,
                        "OK",
                        "success",
                        Arrays.asList(
                                "00000000-0000-0000-0000-000000000001",
                                "player-one",
                                "survival"
                        )
                )
        );
    }

    @Test
    public void transferPlayerSignatureBindsPlayerAndTarget() throws Exception {
        String signature = ProxyBridgeProtocol.signTransferPlayer(
                "0123456789abcdef0123456789abcdef",
                "cell-01",
                123456789L,
                "nonce-1",
                "00000000-0000-0000-0000-000000000123",
                "cell-02"
        );

        assertTrue(ProxyBridgeProtocol.verifyTransferPlayer(
                "0123456789abcdef0123456789abcdef",
                "cell-01",
                123456789L,
                "nonce-1",
                "00000000-0000-0000-0000-000000000123",
                "cell-02",
                signature
        ));
        assertFalse(ProxyBridgeProtocol.verifyTransferPlayer(
                "0123456789abcdef0123456789abcdef",
                "cell-01",
                123456789L,
                "nonce-1",
                "00000000-0000-0000-0000-000000000123",
                "cell-03",
                signature
        ));
    }
}
