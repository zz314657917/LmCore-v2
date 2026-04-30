package cc.mcstory.lmcore.api;

import org.bukkit.plugin.Plugin;

import java.util.List;

public interface RedisEventService {
    /**
     * Subscribes to events by topic.
     *
     * <p>Topics without {@code *} are matched exactly, ignoring case. Topics with
     * {@code *} use lightweight glob matching, so {@code player.*} receives
     * events such as {@code player.login} and {@code player.server-change}.
     * Handlers are called back through LmCore's Bukkit scheduler boundary.</p>
     */
    RedisSubscription subscribe(Plugin owner, String topic, RedisEventHandler handler);

    void publish(Plugin owner, RedisEventEnvelope envelope);

    boolean enabled();

    boolean operational();

    String statusMessage();

    List<String> topics();
}
