package cc.mcstory.lmcore.api;

public final class RedisEventEnvelope {
    private String eventId;
    private String topic;
    private String originServerId;
    private String targetServerId;
    private String targetPlayerId;
    private long occurredAt;
    private String payloadJson;

    public RedisEventEnvelope() {
    }

    public RedisEventEnvelope(String eventId, String topic, String originServerId,
                              String targetServerId, String targetPlayerId,
                              long occurredAt, String payloadJson) {
        this.eventId = eventId;
        this.topic = topic;
        this.originServerId = originServerId;
        this.targetServerId = targetServerId;
        this.targetPlayerId = targetPlayerId;
        this.occurredAt = occurredAt;
        this.payloadJson = payloadJson;
    }

    public String eventId() {
        return eventId;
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
}
