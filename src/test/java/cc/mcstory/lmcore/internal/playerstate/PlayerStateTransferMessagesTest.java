package cc.mcstory.lmcore.internal.playerstate;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class PlayerStateTransferMessagesTest {
    @Test
    public void prepareTransferRequestIsDecodedFromProxyPayload() throws Exception {
        byte[] payload = writePrepareRequest("secret");

        PlayerStateTransferMessages.PrepareTransferRequest request =
                PlayerStateTransferMessages.readPrepareRequest(payload, "secret");

        assertEquals("request-1", request.requestId());
        assertEquals("request-1", request.transferId());
        assertEquals("request-1", request.fencingToken());
        assertEquals("00000000-0000-0000-0000-000000000123", request.playerUuid());
        assertEquals("Steve", request.playerName());
        assertEquals("survival-1", request.sourceServerId());
        assertEquals("survival-2", request.targetServerId());
        assertEquals(128456L, request.deadlineAt());
        assertEquals(5000, request.timeoutMillis());
    }

    @Test
    public void prepareTransferRequestRejectsInvalidSharedSecret() throws Exception {
        byte[] payload = writePrepareRequest("wrong-secret");

        assertThrows(IOException.class, () -> PlayerStateTransferMessages.readPrepareRequest(payload, "secret"));
    }

    @Test
    public void prepareTransferRequestRejectsMissingSharedSecret() throws Exception {
        byte[] payload = writePrepareRequest("secret");

        assertThrows(IOException.class, () -> PlayerStateTransferMessages.readPrepareRequest(payload, ""));
    }

    @Test
    public void prepareTransferIntentRequestDecodesTransferFieldsAndDeadline() throws Exception {
        byte[] payload = writePrepareIntentRequest("secret");

        PlayerStateTransferMessages.PrepareTransferRequest request =
                PlayerStateTransferMessages.readPrepareRequest(payload, "secret");

        assertEquals("request-2", request.requestId());
        assertEquals("00000000-0000-0000-0000-00000000aa11", request.transferId());
        assertEquals("fence-11", request.fencingToken());
        assertEquals("00000000-0000-0000-0000-000000000123", request.playerUuid());
        assertEquals("survival-1", request.sourceServerId());
        assertEquals("survival-2", request.targetServerId());
        assertEquals(223456L, request.requestedAt());
        assertEquals(228456L, request.deadlineAt());
        assertEquals(5000, request.timeoutMillis());
    }

    @Test
    public void prepareTransferIntentRejectsTokenThatDoesNotSignDeadline() throws Exception {
        byte[] payload = writePrepareIntentRequestWithLegacyToken("secret");

        assertThrows(IOException.class, () -> PlayerStateTransferMessages.readPrepareRequest(payload, "secret"));
    }

    @Test
    public void resultResponseUsesShortBukkit112CompatibleChannel() throws Exception {
        byte[] response = PlayerStateTransferMessages.writePrepareResult(
                "request-1",
                "00000000-0000-0000-0000-000000000123",
                true,
                "OK",
                "released",
                "secret"
        );

        assertTrue(PlayerStateTransferMessages.DEFAULT_CHANNEL.length() <= 20);
        assertTrue(PlayerStateTransferMessages.DEFAULT_CHANNEL.contains(":"));
        assertTrue(response.length > 0);
    }

    @Test
    public void resultSignatureMatchesCrossModuleTestVector() throws Exception {
        assertEquals(
                "109c00612e6f026687cdd7cf37cc10f60de1501e7859d5320d8978694c6379fc",
                PlayerStateTransferMessages.prepareResultAuthToken(
                        "0123456789abcdef0123456789abcdef",
                        "request-1",
                        "00000000-0000-0000-0000-000000000123",
                        true,
                        "OK",
                        "released",
                        123456789L
                )
        );
    }

    private byte[] writePrepareRequest(String signingSecret) throws Exception {
        String requestId = "request-1";
        String playerUuid = "00000000-0000-0000-0000-000000000123";
        String playerName = "Steve";
        String sourceServerId = "survival-1";
        String targetServerId = "survival-2";
        long requestedAt = 123456L;
        int timeoutMillis = 5000;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream output = new DataOutputStream(bytes);
        output.writeInt(PlayerStateTransferMessages.MAGIC);
        output.writeByte(PlayerStateTransferMessages.VERSION);
        output.writeUTF(PlayerStateTransferMessages.OP_PREPARE_TRANSFER);
        output.writeUTF(requestId);
        output.writeUTF(playerUuid);
        output.writeUTF(playerName);
        output.writeUTF(sourceServerId);
        output.writeUTF(targetServerId);
        output.writeLong(requestedAt);
        output.writeInt(timeoutMillis);
        output.writeUTF(token(signingSecret, requestId, playerUuid, playerName, sourceServerId, targetServerId, requestedAt, timeoutMillis));
        output.flush();
        return bytes.toByteArray();
    }

    private byte[] writePrepareIntentRequest(String signingSecret) throws Exception {
        String requestId = "request-2";
        String transferId = "00000000-0000-0000-0000-00000000aa11";
        String fencingToken = "fence-11";
        String playerUuid = "00000000-0000-0000-0000-000000000123";
        String playerName = "Steve";
        String sourceServerId = "survival-1";
        String targetServerId = "survival-2";
        long requestedAt = 223456L;
        long deadlineAt = 228456L;
        int timeoutMillis = 5000;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream output = new DataOutputStream(bytes);
        output.writeInt(PlayerStateTransferMessages.MAGIC);
        output.writeByte(PlayerStateTransferMessages.VERSION);
        output.writeUTF("prepare-transfer-intent");
        output.writeUTF(requestId);
        output.writeUTF(transferId);
        output.writeUTF(fencingToken);
        output.writeUTF(playerUuid);
        output.writeUTF(playerName);
        output.writeUTF(sourceServerId);
        output.writeUTF(targetServerId);
        output.writeLong(requestedAt);
        output.writeLong(deadlineAt);
        output.writeInt(timeoutMillis);
        output.writeUTF(intentToken(signingSecret, requestId, transferId, fencingToken, playerUuid, playerName, sourceServerId, targetServerId, requestedAt, deadlineAt, timeoutMillis));
        output.flush();
        return bytes.toByteArray();
    }

    private byte[] writePrepareIntentRequestWithLegacyToken(String signingSecret) throws Exception {
        String requestId = "request-2";
        String transferId = "00000000-0000-0000-0000-00000000aa11";
        String fencingToken = "fence-11";
        String playerUuid = "00000000-0000-0000-0000-000000000123";
        String playerName = "Steve";
        String sourceServerId = "survival-1";
        String targetServerId = "survival-2";
        long requestedAt = 223456L;
        long deadlineAt = 228456L;
        int timeoutMillis = 5000;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream output = new DataOutputStream(bytes);
        output.writeInt(PlayerStateTransferMessages.MAGIC);
        output.writeByte(PlayerStateTransferMessages.VERSION);
        output.writeUTF("prepare-transfer-intent");
        output.writeUTF(requestId);
        output.writeUTF(transferId);
        output.writeUTF(fencingToken);
        output.writeUTF(playerUuid);
        output.writeUTF(playerName);
        output.writeUTF(sourceServerId);
        output.writeUTF(targetServerId);
        output.writeLong(requestedAt);
        output.writeLong(deadlineAt);
        output.writeInt(timeoutMillis);
        output.writeUTF(token(signingSecret, requestId, playerUuid, playerName, sourceServerId, targetServerId, requestedAt, timeoutMillis));
        output.flush();
        return bytes.toByteArray();
    }

    private String token(String secret,
                         String requestId,
                         String playerUuid,
                         String playerName,
                         String sourceServerId,
                         String targetServerId,
                         long requestedAt,
                         int timeoutMillis) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(expectedBytes(secret), "HmacSHA256"));
        update(mac, requestId);
        update(mac, playerUuid);
        update(mac, playerName);
        update(mac, sourceServerId);
        update(mac, targetServerId);
        update(mac, String.valueOf(requestedAt));
        update(mac, String.valueOf(timeoutMillis));
        byte[] hash = mac.doFinal();
        StringBuilder builder = new StringBuilder(hash.length * 2);
        for (byte value : hash) {
            builder.append(String.format("%02x", value & 0xff));
        }
        return builder.toString();
    }

    private String intentToken(String secret,
                               String requestId,
                               String transferId,
                               String fencingToken,
                               String playerUuid,
                               String playerName,
                               String sourceServerId,
                               String targetServerId,
                               long requestedAt,
                               long deadlineAt,
                               int timeoutMillis) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(expectedBytes(secret), "HmacSHA256"));
        update(mac, requestId);
        update(mac, transferId);
        update(mac, fencingToken);
        update(mac, playerUuid);
        update(mac, playerName);
        update(mac, sourceServerId);
        update(mac, targetServerId);
        update(mac, String.valueOf(requestedAt));
        update(mac, String.valueOf(deadlineAt));
        update(mac, String.valueOf(timeoutMillis));
        byte[] hash = mac.doFinal();
        StringBuilder builder = new StringBuilder(hash.length * 2);
        for (byte value : hash) {
            builder.append(String.format("%02x", value & 0xff));
        }
        return builder.toString();
    }

    private void update(Mac mac, String value) {
        mac.update(expectedBytes(value));
        mac.update((byte) 0);
    }

    private byte[] expectedBytes(String value) {
        return (value == null ? "" : value).getBytes(StandardCharsets.UTF_8);
    }
}
