package cc.mcstory.lmcore.internal.playerstate;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

final class PlayerStateTransferMessages {
    static final String DEFAULT_CHANNEL = "lmcore:ps";
    static final int MAGIC = 0x4C4D5053;
    static final byte VERSION = 3;
    static final String OP_PREPARE_TRANSFER = "prepare-transfer";
    static final String OP_PREPARE_TRANSFER_INTENT = "prepare-transfer-intent";
    static final String OP_PREPARE_TRANSFER_RESULT = "prepare-transfer-result";

    private PlayerStateTransferMessages() {
    }

    static PrepareTransferRequest readPrepareRequest(byte[] payload, String sharedSecret) throws IOException {
        String normalizedSecret = trimToEmpty(sharedSecret);
        if (normalizedSecret.isEmpty()) {
            throw new IOException("transfer shared secret is empty");
        }
        DataInputStream input = new DataInputStream(new ByteArrayInputStream(payload));
        int magic = input.readInt();
        if (magic != MAGIC) {
            throw new IOException("unexpected transfer message magic");
        }
        byte version = input.readByte();
        if (version != VERSION) {
            throw new IOException("unsupported transfer message version " + version);
        }
        String operation = input.readUTF();
        if (OP_PREPARE_TRANSFER_INTENT.equals(operation)) {
            return readPrepareIntentRequest(input, normalizedSecret);
        }
        if (OP_PREPARE_TRANSFER.equals(operation)) {
            return readLegacyPrepareRequest(input, normalizedSecret);
        }
        throw new IOException("unsupported transfer message operation " + operation);
    }

    private static PrepareTransferRequest readLegacyPrepareRequest(DataInputStream input, String normalizedSecret) throws IOException {
        String requestId = input.readUTF();
        String playerUuid = input.readUTF();
        String playerName = input.readUTF();
        String sourceServerId = input.readUTF();
        String targetServerId = input.readUTF();
        long requestedAt = input.readLong();
        int timeoutMillis = input.readInt();
        long deadlineAt = requestedAt + Math.max(1, timeoutMillis);
        String authToken = input.readUTF();
        String expectedToken = prepareAuthToken(
                normalizedSecret,
                requestId,
                playerUuid,
                playerName,
                sourceServerId,
                targetServerId,
                requestedAt,
                timeoutMillis
        );
        if (!MessageDigest.isEqual(bytes(authToken), bytes(expectedToken))) {
            throw new IOException("invalid transfer auth token");
        }
        return new PrepareTransferRequest(
                requestId,
                requestId,
                requestId,
                playerUuid,
                playerName,
                sourceServerId,
                targetServerId,
                requestedAt,
                deadlineAt,
                timeoutMillis
        );
    }

    private static PrepareTransferRequest readPrepareIntentRequest(DataInputStream input, String normalizedSecret) throws IOException {
        String requestId = input.readUTF();
        String transferId = input.readUTF();
        String fencingToken = input.readUTF();
        String playerUuid = input.readUTF();
        String playerName = input.readUTF();
        String sourceServerId = input.readUTF();
        String targetServerId = input.readUTF();
        long requestedAt = input.readLong();
        long deadlineAt = input.readLong();
        int timeoutMillis = input.readInt();
        String authToken = input.readUTF();
        String expectedToken = prepareIntentAuthToken(
                normalizedSecret,
                requestId,
                transferId,
                fencingToken,
                playerUuid,
                playerName,
                sourceServerId,
                targetServerId,
                requestedAt,
                deadlineAt,
                timeoutMillis
        );
        if (!MessageDigest.isEqual(bytes(authToken), bytes(expectedToken))) {
            throw new IOException("invalid transfer auth token");
        }
        return new PrepareTransferRequest(
                requestId,
                transferId,
                fencingToken,
                playerUuid,
                playerName,
                sourceServerId,
                targetServerId,
                requestedAt,
                deadlineAt,
                timeoutMillis
        );
    }

    static byte[] writePrepareResult(String requestId,
                                     String playerUuid,
                                     boolean success,
                                     String code,
                                     String message,
                                     String sharedSecret) throws IOException {
        String normalizedSecret = trimToEmpty(sharedSecret);
        if (normalizedSecret.isEmpty()) {
            throw new IOException("transfer shared secret is empty");
        }
        long completedAt = System.currentTimeMillis();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream output = new DataOutputStream(bytes);
        output.writeInt(MAGIC);
        output.writeByte(VERSION);
        output.writeUTF(OP_PREPARE_TRANSFER_RESULT);
        output.writeUTF(nullToEmpty(requestId));
        output.writeUTF(nullToEmpty(playerUuid));
        output.writeBoolean(success);
        output.writeUTF(nullToEmpty(code));
        output.writeUTF(nullToEmpty(message));
        output.writeLong(completedAt);
        output.writeUTF(prepareResultAuthToken(
                normalizedSecret,
                requestId,
                playerUuid,
                success,
                code,
                message,
                completedAt
        ));
        output.flush();
        return bytes.toByteArray();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private static String prepareAuthToken(String sharedSecret,
                                           String requestId,
                                           String playerUuid,
                                           String playerName,
                                           String sourceServerId,
                                           String targetServerId,
                                           long requestedAt,
                                           int timeoutMillis) throws IOException {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(bytes(sharedSecret), "HmacSHA256"));
            update(mac, requestId);
            update(mac, playerUuid);
            update(mac, playerName);
            update(mac, sourceServerId);
            update(mac, targetServerId);
            update(mac, String.valueOf(requestedAt));
            update(mac, String.valueOf(timeoutMillis));
            return hex(mac.doFinal());
        } catch (Exception exception) {
            IOException ioException = new IOException("failed to sign transfer request");
            ioException.initCause(exception);
            throw ioException;
        }
    }

    private static String prepareIntentAuthToken(String sharedSecret,
                                                 String requestId,
                                                 String transferId,
                                                 String fencingToken,
                                                 String playerUuid,
                                                 String playerName,
                                                 String sourceServerId,
                                                 String targetServerId,
                                                 long requestedAt,
                                                 long deadlineAt,
                                                 int timeoutMillis) throws IOException {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(bytes(sharedSecret), "HmacSHA256"));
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
            return hex(mac.doFinal());
        } catch (Exception exception) {
            IOException ioException = new IOException("failed to sign transfer intent request");
            ioException.initCause(exception);
            throw ioException;
        }
    }

    static String prepareResultAuthToken(String sharedSecret,
                                         String requestId,
                                         String playerUuid,
                                         boolean success,
                                         String code,
                                         String message,
                                         long completedAt) throws IOException {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(bytes(sharedSecret), "HmacSHA256"));
            update(mac, String.valueOf(VERSION));
            update(mac, OP_PREPARE_TRANSFER_RESULT);
            update(mac, requestId);
            update(mac, playerUuid);
            update(mac, String.valueOf(success));
            update(mac, code);
            update(mac, message);
            update(mac, String.valueOf(completedAt));
            return hex(mac.doFinal());
        } catch (Exception exception) {
            IOException ioException = new IOException("failed to sign transfer result");
            ioException.initCause(exception);
            throw ioException;
        }
    }

    private static void update(Mac mac, String value) {
        mac.update(bytes(value));
        mac.update((byte) 0);
    }

    private static byte[] bytes(String value) {
        return nullToEmpty(value).getBytes(StandardCharsets.UTF_8);
    }

    private static String hex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            builder.append(String.format("%02x", value & 0xff));
        }
        return builder.toString();
    }

    static final class PrepareTransferRequest {
        private final String requestId;
        private final String transferId;
        private final String fencingToken;
        private final String playerUuid;
        private final String playerName;
        private final String sourceServerId;
        private final String targetServerId;
        private final long requestedAt;
        private final long deadlineAt;
        private final int timeoutMillis;

        private PrepareTransferRequest(String requestId,
                                       String transferId,
                                       String fencingToken,
                                       String playerUuid,
                                       String playerName,
                                       String sourceServerId,
                                       String targetServerId,
                                       long requestedAt,
                                       long deadlineAt,
                                       int timeoutMillis) {
            this.requestId = requestId;
            this.transferId = transferId;
            this.fencingToken = fencingToken;
            this.playerUuid = playerUuid;
            this.playerName = playerName;
            this.sourceServerId = sourceServerId;
            this.targetServerId = targetServerId;
            this.requestedAt = requestedAt;
            this.deadlineAt = deadlineAt;
            this.timeoutMillis = timeoutMillis;
        }

        String requestId() {
            return requestId;
        }

        String transferId() {
            return transferId;
        }

        String fencingToken() {
            return fencingToken;
        }

        String playerUuid() {
            return playerUuid;
        }

        String playerName() {
            return playerName;
        }

        String sourceServerId() {
            return sourceServerId;
        }

        String targetServerId() {
            return targetServerId;
        }

        long requestedAt() {
            return requestedAt;
        }

        long deadlineAt() {
            return deadlineAt;
        }

        int timeoutMillis() {
            return timeoutMillis;
        }
    }
}
