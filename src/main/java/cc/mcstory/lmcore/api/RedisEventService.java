package cc.mcstory.lmcore.api;

import org.bukkit.plugin.Plugin;

import java.util.List;

public interface RedisEventService {
    RedisSubscription subscribe(Plugin owner, String topic, RedisEventHandler handler);

    void publish(Plugin owner, RedisEventEnvelope envelope);

    boolean enabled();

    boolean operational();

    String statusMessage();

    List<String> topics();
}
