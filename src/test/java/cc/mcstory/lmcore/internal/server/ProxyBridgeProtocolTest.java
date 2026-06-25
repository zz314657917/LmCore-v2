package cc.mcstory.lmcore.internal.server;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;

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
}
