package cc.mcstory.lmcore.api;

public final class RedisEventEnvelope {
    private int protocolVersion = 1;
    private String eventId;
    private String topic;
    private String originServerId;
    private String targetServerId;
    private String targetPlayerId;
    private long occurredAt;
    private String payloadJson;
    private String signature;

    public RedisEventEnvelope() {
    }

    public RedisEventEnvelope(String eventId, String topic, String originServerId,
                              String targetServerId, String targetPlayerId,
                              long occurredAt, String payloadJson) {
        this(eventId, topic, originServerId, targetServerId, targetPlayerId, occurredAt, payloadJson, null);
    }

    public RedisEventEnvelope(String eventId, String topic, String originServerId,
                              String targetServerId, String targetPlayerId,
                              long occurredAt, String payloadJson, String signature) {
        this.eventId = eventId;
        this.topic = topic;
        this.originServerId = originServerId;
        this.targetServerId = targetServerId;
        this.targetPlayerId = targetPlayerId;
        this.occurredAt = occurredAt;
        this.payloadJson = payloadJson;
        this.signature = signature;
    }

    public String eventId() {
        return eventId;
    }

    public int protocolVersion() {
        return protocolVersion;
    }

    public String topic() {
        return topic;
    }

    public String originServerId() {
        return originServerId;
    }

    public String targetServerId() {
        return targetServerId;
    }

    public String targetPlayerId() {
        return targetPlayerId;
    }

    public long occurredAt() {
        return occurredAt;
    }

    public String payloadJson() {
        return payloadJson;
    }

    public String signature() {
        return signature;
    }
}
