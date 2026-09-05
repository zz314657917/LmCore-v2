package cc.mcstory.lmcore.waterfallbridge;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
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

    static byte[] writePrepareRequest(String requestId,
                                      String playerUuid,
                                      String playerName,
                                      String sourceServerId,
                                      String targetServerId,
                                      int timeoutMillis,
                                      String sharedSecret) throws IOException {
        String normalizedSecret = trimToEmpty(sharedSecret);
        if (normalizedSecret.isEmpty()) {
            throw new IOException("transfer shared secret is empty");
        }
        String transferId = UUID.randomUUID().toString();
        String fencingToken = UUID.randomUUID().toString();
        long requestedAt = System.currentTimeMillis();
        long deadlineAt = requestedAt + Math.max(1, timeoutMillis);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream output = new DataOutputStream(bytes);
        output.writeInt(MAGIC);
        output.writeByte(VERSION);
        output.writeUTF(OP_PREPARE_TRANSFER_INTENT);
        output.writeUTF(nullToEmpty(requestId));
        output.writeUTF(transferId);
        output.writeUTF(fencingToken);
        output.writeUTF(nullToEmpty(playerUuid));
        output.writeUTF(nullToEmpty(playerName));
        output.writeUTF(nullToEmpty(sourceServerId));
        output.writeUTF(nullToEmpty(targetServerId));
        output.writeLong(requestedAt);
        output.writeLong(deadlineAt);
        output.writeInt(timeoutMillis);
        output.writeUTF(prepareIntentAuthToken(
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
        ));
        output.flush();
        return bytes.toByteArray();
    }

    static PrepareTransferResult readPrepareResult(byte[] payload, String sharedSecret) throws IOException {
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
        if (!OP_PREPARE_TRANSFER_RESULT.equals(operation)) {
            throw new IOException("unsupported transfer message operation " + operation);
        }
        String requestId = input.readUTF();
        String playerUuid = input.readUTF();
        boolean success = input.readBoolean();
        String code = input.readUTF();
        String message = input.readUTF();
        long completedAt = input.readLong();
        String signature = input.readUTF();
        String expected = prepareResultAuthToken(
                normalizedSecret,
                requestId,
                playerUuid,
                success,
                code,
                message,
                completedAt
        );
        if (!MessageDigest.isEqual(bytes(signature), bytes(expected))) {
            throw new IOException("invalid transfer result signature");
        }
        return new PrepareTransferResult(requestId, playerUuid, success, code, message, completedAt);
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

    static final class PrepareTransferResult {
        private final String requestId;
        private final String playerUuid;
        private final boolean success;
        private final String code;
        private final String message;
        private final long completedAt;

        private PrepareTransferResult(String requestId,
                                      String playerUuid,
                                      boolean success,
                                      String code,
                                      String message,
                                      long completedAt) {
            this.requestId = requestId;
            this.playerUuid = playerUuid;
            this.success = success;
            this.code = code;
            this.message = message;
            this.completedAt = completedAt;
        }

        String requestId() {
            return requestId;
        }

        String playerUuid() {
            return playerUuid;
        }

        boolean success() {
            return success;
        }

        String code() {
            return code;
        }

        String message() {
            return message;
        }

        long completedAt() {
            return completedAt;
        }
    }
}
