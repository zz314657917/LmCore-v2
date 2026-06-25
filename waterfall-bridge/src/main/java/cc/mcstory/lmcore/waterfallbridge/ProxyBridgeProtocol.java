package cc.mcstory.lmcore.waterfallbridge;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collection;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

final class ProxyBridgeProtocol {
    static final int MAGIC = 0x4C4D4342;
    static final byte VERSION = 3;
    static final byte OP_RESOLVE_SERVER = 1;
    static final byte OP_LIST_PLAYERS = 2;

    private ProxyBridgeProtocol() {
    }

    static boolean verifyResolve(String sharedSecret,
                                 String serverId,
                                 long timestamp,
                                 String nonce,
                                 int listenPort,
                                 String explicitHost,
                                 Collection<String> candidates,
                                 String signature) throws IOException {
        return MessageDigest.isEqual(
                bytes(signResolve(sharedSecret, serverId, timestamp, nonce, listenPort, explicitHost, candidates)),
                bytes(signature)
        );
    }

    static boolean verifyListPlayers(String sharedSecret,
                                     String serverId,
                                     long timestamp,
                                     String nonce,
                                     String signature) throws IOException {
        return MessageDigest.isEqual(
                bytes(signListPlayers(sharedSecret, serverId, timestamp, nonce)),
                bytes(signature)
        );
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
}
