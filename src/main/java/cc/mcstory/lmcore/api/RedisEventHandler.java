package cc.mcstory.lmcore.api;

public interface RedisEventHandler {
    void handle(RedisEventEnvelope envelope);
}
