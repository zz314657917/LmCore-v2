package cc.mcstory.lmcore.api;

public interface RedisSubscription {
    String topic();

    boolean closed();

    void close();
}
