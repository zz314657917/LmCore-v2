package cc.mcstory.lmcore.internal.server;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class ProxyBridgeProtocolTest {
    private static final String SECRET = "0123456789abcdef0123456789abcdef";

    @Test
    public void resolveRequestCarriesSignedServerIdentityAndPayload() throws Exception {
        List<String> candidates = Arrays.asList("127.0.0.1", "localhost");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        ProxyBridgeProtocol.writeResolveRequest(
                new DataOutputStream(bytes),
                "cell-01",
                SECRET,
                25565,
                "127.0.0.1",
                candidates
        );

        DataInputStream input = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
        assertEquals(ProxyBridgeProtocol.MAGIC, input.readInt());
        assertEquals(ProxyBridgeProtocol.VERSION, input.readByte());
        assertEquals(ProxyBridgeProtocol.OP_RESOLVE_SERVER, input.readByte());
        String serverId = input.readUTF();
        long timestamp = input.readLong();
        String nonce = input.readUTF();
        int listenPort = input.readInt();
        String explicitHost = input.readUTF();
        int size = input.readInt();
        assertEquals(2, size);
        assertEquals("127.0.0.1", input.readUTF());
        assertEquals("localhost", input.readUTF());
        String signature = input.readUTF();

        assertEquals("cell-01", serverId);
        assertEquals(25565, listenPort);
        assertEquals("127.0.0.1", explicitHost);
        assertEquals(ProxyBridgeProtocol.signResolve(SECRET, serverId, timestamp, nonce, listenPort, explicitHost, candidates), signature);
    }

    @Test
    public void listPlayersRequestCarriesSignedServerIdentity() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        ProxyBridgeProtocol.writeListPlayersRequest(new DataOutputStream(bytes), "cell-01", SECRET);

        DataInputStream input = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
        assertEquals(ProxyBridgeProtocol.MAGIC, input.readInt());
        assertEquals(ProxyBridgeProtocol.VERSION, input.readByte());
        assertEquals(ProxyBridgeProtocol.OP_LIST_PLAYERS, input.readByte());
        String serverId = input.readUTF();
        long timestamp = input.readLong();
        String nonce = input.readUTF();
        String signature = input.readUTF();

        assertEquals("cell-01", serverId);
        assertEquals(ProxyBridgeProtocol.signListPlayers(SECRET, serverId, timestamp, nonce), signature);
    }

    @Test
    public void transferPlayerRequestCarriesSignedRoute() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ProxyBridgeProtocol.RequestContext request = ProxyBridgeProtocol.writeTransferPlayerRequestWithContext(
                new DataOutputStream(bytes),
                "cell-01",
                SECRET,
                "00000000-0000-0000-0000-000000000123",
                "cell-02"
        );

        DataInputStream input = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
        assertEquals(ProxyBridgeProtocol.MAGIC, input.readInt());
        assertEquals(ProxyBridgeProtocol.VERSION, input.readByte());
        assertEquals(ProxyBridgeProtocol.OP_TRANSFER_PLAYER, input.readByte());
        assertEquals("cell-01", input.readUTF());
        long timestamp = input.readLong();
        String nonce = input.readUTF();
        assertEquals("00000000-0000-0000-0000-000000000123", input.readUTF());
        assertEquals("cell-02", input.readUTF());
        assertEquals(
                ProxyBridgeProtocol.signTransferPlayer(
                        SECRET,
                        "cell-01",
                        timestamp,
                        nonce,
                        "00000000-0000-0000-0000-000000000123",
                        "cell-02"
                ),
                input.readUTF()
        );
        assertEquals(ProxyBridgeProtocol.OP_TRANSFER_PLAYER, request.operation());
        assertEquals(nonce, request.nonce());
    }

    @Test
    public void responseSignatureIsBoundToRequestOperationNonceAndPayload() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ProxyBridgeProtocol.RequestContext request = ProxyBridgeProtocol.writeListPlayersRequestWithContext(
                new DataOutputStream(bytes),
                "cell-01",
                SECRET
        );
        List<String> values = Arrays.asList(
                "00000000-0000-0000-0000-000000000001",
                "player-one",
                "survival"
        );
        String signature = ProxyBridgeProtocol.signResponse(
                SECRET,
                request.operation(),
                request.serverId(),
                request.timestamp(),
                request.nonce(),
                true,
                "OK",
                "success",
                values
        );

        assertEquals("45dacb82a7ef9aa5487e050d56a6e5b1e56e6eed6401330ce78efd5ea7725fbb",
                ProxyBridgeProtocol.signResponse(
                        SECRET,
                        ProxyBridgeProtocol.OP_LIST_PLAYERS,
                        "cell-01",
                        123456789L,
                        "nonce-1",
                        true,
                        "OK",
                        "success",
                        values
                ));
        assertTrue(ProxyBridgeProtocol.verifyResponse(SECRET, request, true, "OK", "success", values, signature));
        assertFalse(ProxyBridgeProtocol.verifyResponse(SECRET, request, true, "OK", "success",
                Arrays.asList(values.get(0), "tampered", values.get(2)), signature));

        ProxyBridgeProtocol.RequestContext otherRequest = ProxyBridgeProtocol.writeListPlayersRequestWithContext(
                new DataOutputStream(new ByteArrayOutputStream()),
                "cell-01",
                SECRET
        );
        assertFalse(ProxyBridgeProtocol.verifyResponse(SECRET, otherRequest, true, "OK", "success", values, signature));
    }
}
