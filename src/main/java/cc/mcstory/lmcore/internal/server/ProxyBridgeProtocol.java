package cc.mcstory.lmcore.internal.server;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collection;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class ProxyBridgeProtocol {
    public static final int MAGIC = 0x4C4D4342;
    public static final byte VERSION = 4;
    public static final byte OP_RESOLVE_SERVER = 1;
    public static final byte OP_LIST_PLAYERS = 2;
    public static final byte OP_TRANSFER_PLAYER = 3;

    private ProxyBridgeProtocol() {
    }

    public static void writeResolveRequest(DataOutputStream out,
                                           String serverId,
                                           String sharedSecret,
                                           int listenPort,
                                           String explicitHost,
                                           Collection<String> candidates) throws IOException {
        writeResolveRequestWithContext(out, serverId, sharedSecret, listenPort, explicitHost, candidates);
    }

    public static RequestContext writeResolveRequestWithContext(DataOutputStream out,
                                                                 String serverId,
                                                                 String sharedSecret,
                                                                 int listenPort,
                                                                 String explicitHost,
                                                                 Collection<String> candidates) throws IOException {
        long timestamp = System.currentTimeMillis();
        String nonce = UUID.randomUUID().toString();
        out.writeInt(MAGIC);
        out.writeByte(VERSION);
        out.writeByte(OP_RESOLVE_SERVER);
        out.writeUTF(nullToEmpty(serverId));
        out.writeLong(timestamp);
        out.writeUTF(nonce);
        out.writeInt(listenPort);
        out.writeUTF(nullToEmpty(explicitHost));
        int size = candidates == null ? 0 : candidates.size();
        out.writeInt(size);
        if (candidates != null) {
            for (String candidate : candidates) {
                out.writeUTF(nullToEmpty(candidate));
            }
        }
        out.writeUTF(signResolve(sharedSecret, serverId, timestamp, nonce, listenPort, explicitHost, candidates));
        return new RequestContext(OP_RESOLVE_SERVER, serverId, timestamp, nonce);
    }

    public static void writeListPlayersRequest(DataOutputStream out,
                                               String serverId,
                                               String sharedSecret) throws IOException {
        writeListPlayersRequestWithContext(out, serverId, sharedSecret);
    }

    public static RequestContext writeListPlayersRequestWithContext(DataOutputStream out,
                                                                     String serverId,
                                                                     String sharedSecret) throws IOException {
        long timestamp = System.currentTimeMillis();
        String nonce = UUID.randomUUID().toString();
        out.writeInt(MAGIC);
        out.writeByte(VERSION);
        out.writeByte(OP_LIST_PLAYERS);
        out.writeUTF(nullToEmpty(serverId));
        out.writeLong(timestamp);
        out.writeUTF(nonce);
        out.writeUTF(signListPlayers(sharedSecret, serverId, timestamp, nonce));
        return new RequestContext(OP_LIST_PLAYERS, serverId, timestamp, nonce);
    }

    public static RequestContext writeTransferPlayerRequestWithContext(DataOutputStream out,
                                                                        String serverId,
                                                                        String sharedSecret,
                                                                        String playerUuid,
                                                                        String targetServerId) throws IOException {
        long timestamp = System.currentTimeMillis();
        String nonce = UUID.randomUUID().toString();
        out.writeInt(MAGIC);
        out.writeByte(VERSION);
        out.writeByte(OP_TRANSFER_PLAYER);
        out.writeUTF(nullToEmpty(serverId));
        out.writeLong(timestamp);
        out.writeUTF(nonce);
        out.writeUTF(nullToEmpty(playerUuid));
        out.writeUTF(nullToEmpty(targetServerId));
        out.writeUTF(signTransferPlayer(sharedSecret, serverId, timestamp, nonce, playerUuid, targetServerId));
        return new RequestContext(OP_TRANSFER_PLAYER, serverId, timestamp, nonce);
    }

    public static boolean verifyResponse(String sharedSecret,
                                         RequestContext request,
                                         boolean success,
                                         String code,
                                         String message,
                                         Collection<String> values,
                                         String signature) throws IOException {
        if (request == null || signature == null || signature.isEmpty()) {
            return false;
        }
        return MessageDigest.isEqual(
                bytes(signResponse(sharedSecret, request.operation(), request.serverId(), request.timestamp(),
                        request.nonce(), success, code, message, values)),
                bytes(signature)
        );
    }

    static String signResponse(String sharedSecret,
                               byte operation,
                               String serverId,
                               long timestamp,
                               String nonce,
                               boolean success,
                               String code,
                               String message,
                               Collection<String> values) throws IOException {
        Mac mac = newMac(sharedSecret);
        update(mac, String.valueOf(VERSION));
        update(mac, String.valueOf(operation));
        update(mac, serverId);
        update(mac, String.valueOf(timestamp));
        update(mac, nonce);
        update(mac, String.valueOf(success));
        update(mac, code);
        update(mac, message);
        int size = values == null ? 0 : values.size();
        update(mac, String.valueOf(size));
        if (values != null) {
            for (String value : values) {
                update(mac, value);
            }
        }
        return hex(mac.doFinal());
    }

    static String signResolve(String sharedSecret,
                              String serverId,
                              long timestamp,
                              String nonce,
                              int listenPort,
                              String explicitHost,
                              Collection<String> candidates) throws IOException {
        Mac mac = newMac(sharedSecret);
        update(mac, String.valueOf(VERSION));
        update(mac, String.valueOf(OP_RESOLVE_SERVER));
        update(mac, serverId);
        update(mac, String.valueOf(timestamp));
        update(mac, nonce);
        update(mac, String.valueOf(listenPort));
        update(mac, explicitHost);
        int size = candidates == null ? 0 : candidates.size();
        update(mac, String.valueOf(size));
        if (candidates != null) {
            for (String candidate : candidates) {
                update(mac, candidate);
            }
        }
        return hex(mac.doFinal());
    }

    static String signListPlayers(String sharedSecret,
                                  String serverId,
                                  long timestamp,
                                  String nonce) throws IOException {
        Mac mac = newMac(sharedSecret);
        update(mac, String.valueOf(VERSION));
        update(mac, String.valueOf(OP_LIST_PLAYERS));
        update(mac, serverId);
        update(mac, String.valueOf(timestamp));
        update(mac, nonce);
        return hex(mac.doFinal());
    }

    static String signTransferPlayer(String sharedSecret,
                                     String serverId,
                                     long timestamp,
                                     String nonce,
                                     String playerUuid,
                                     String targetServerId) throws IOException {
        Mac mac = newMac(sharedSecret);
        update(mac, String.valueOf(VERSION));
        update(mac, String.valueOf(OP_TRANSFER_PLAYER));
        update(mac, serverId);
        update(mac, String.valueOf(timestamp));
        update(mac, nonce);
        update(mac, playerUuid);
        update(mac, targetServerId);
        return hex(mac.doFinal());
    }

    private static Mac newMac(String sharedSecret) throws IOException {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(bytes(sharedSecret), "HmacSHA256"));
            return mac;
        } catch (Exception exception) {
            IOException ioException = new IOException("failed to sign bridge request");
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

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String hex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            builder.append(String.format("%02x", value & 0xff));
        }
        return builder.toString();
    }

    public static final class RequestContext {
        private final byte operation;
        private final String serverId;
        private final long timestamp;
        private final String nonce;

        private RequestContext(byte operation, String serverId, long timestamp, String nonce) {
            this.operation = operation;
            this.serverId = nullToEmpty(serverId);
            this.timestamp = timestamp;
            this.nonce = nullToEmpty(nonce);
        }

        public byte operation() {
            return operation;
        }

        public String serverId() {
            return serverId;
        }

        public long timestamp() {
            return timestamp;
        }

        public String nonce() {
            return nonce;
        }
    }
}
