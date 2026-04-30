package cc.mcstory.lmcore.internal.redis;

import cc.mcstory.lmcore.api.JsonService;
import cc.mcstory.lmcore.api.RedisEventEnvelope;
import cc.mcstory.lmcore.api.RedisEventHandler;
import cc.mcstory.lmcore.api.RedisEventService;
import cc.mcstory.lmcore.api.RedisSubscription;
import cc.mcstory.lmcore.api.SchedulerService;
import cc.mcstory.lmcore.api.ServerIdentityService;
import org.apache.commons.pool2.impl.GenericObjectPoolConfig;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPubSub;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

public final class DefaultRedisEventService implements RedisEventService {
    private final JavaPlugin plugin;
    private final SchedulerService scheduler;
    private final JsonService json;
    private final ServerIdentityService serverIdentity;
    private final Map<String, CopyOnWriteArrayList<SubscriptionImpl>> subscriptions =
            new ConcurrentHashMap<String, CopyOnWriteArrayList<SubscriptionImpl>>();

    private volatile RedisRuntimeConfig config = new RedisRuntimeConfig(false, "127.0.0.1", 6379, 0, null, null, false, "lmcore:events", 3000, 5000L);
    private volatile JedisPool pool;
    private volatile Thread subscriberThread;
    private volatile JedisPubSub activePubSub;
    private volatile boolean enabled;
    private volatile boolean operational;
    private volatile String lastError = "disabled";

    public DefaultRedisEventService(JavaPlugin plugin, SchedulerService scheduler, JsonService json, ServerIdentityService serverIdentity) {
        this.plugin = plugin;
        this.scheduler = scheduler;
        this.json = json;
        this.serverIdentity = serverIdentity;
    }

    public synchronized void reload(FileConfiguration fileConfiguration) {
        shutdownTransport();
        this.config = RedisRuntimeConfig.from(fileConfiguration);
        this.enabled = config.enabled();
        this.operational = false;
        this.lastError = enabled ? "pending" : "disabled";
        if (!enabled) {
            return;
        }

        GenericObjectPoolConfig<Jedis> poolConfig = new GenericObjectPoolConfig<Jedis>();
        poolConfig.setMaxTotal(8);
        poolConfig.setMaxIdle(4);
        poolConfig.setMinIdle(0);

        DefaultJedisClientConfig clientConfig = DefaultJedisClientConfig.builder()
                .connectionTimeoutMillis(config.connectTimeoutMillis())
                .socketTimeoutMillis(config.connectTimeoutMillis())
                .database(config.database())
                .user(config.username())
                .password(config.password())
                .ssl(config.ssl())
                .clientName("LmCore")
                .build();
        this.pool = new JedisPool(poolConfig, new HostAndPort(config.host(), config.port()), clientConfig);
        startSubscriber();
    }

    public synchronized void shutdown() {
        shutdownTransport();
        subscriptions.clear();
    }

    @Override
    public RedisSubscription subscribe(Plugin owner, String topic, RedisEventHandler handler) {
        if (owner == null) {
            throw new IllegalArgumentException("owner is null");
        }
        if (handler == null) {
            throw new IllegalArgumentException("handler is null");
        }
        String normalizedTopic = normalizeTopic(topic);
        SubscriptionImpl subscription = new SubscriptionImpl(owner, normalizedTopic, handler);
        CopyOnWriteArrayList<SubscriptionImpl> bucket = subscriptions.get(normalizedTopic);
        if (bucket == null) {
            CopyOnWriteArrayList<SubscriptionImpl> created = new CopyOnWriteArrayList<SubscriptionImpl>();
            CopyOnWriteArrayList<SubscriptionImpl> previous = subscriptions.putIfAbsent(normalizedTopic, created);
            bucket = previous == null ? created : previous;
        }
        bucket.add(subscription);
        return subscription;
    }

    @Override
    public void publish(Plugin owner, final RedisEventEnvelope envelope) {
        if (!enabled || pool == null || envelope == null) {
            return;
        }
        final Plugin actualOwner = owner == null ? plugin : owner;
        scheduler.runAsync(actualOwner, new Runnable() {
            @Override
            public void run() {
                try (Jedis jedis = pool.getResource()) {
                    jedis.publish(config.channel(), json.toJson(envelope));
                    operational = true;
                    lastError = "ok";
                } catch (Exception exception) {
                    operational = false;
                    lastError = safeMessage(exception);
                    plugin.getLogger().warning("LmCore Redis publish failed: " + lastError);
                }
            }
        });
    }

    @Override
    public boolean enabled() {
        return enabled;
    }

    @Override
    public boolean operational() {
        Thread current = subscriberThread;
        return enabled && operational && current != null && current.isAlive();
    }

    @Override
    public String statusMessage() {
        return "enabled=" + enabled
                + ", operational=" + operational()
                + ", channel=" + config.channel()
                + ", endpoint=" + config.host() + ":" + config.port()
                + ", topics=" + topics().size()
                + ", last-error=" + lastError;
    }

    @Override
    public List<String> topics() {
        List<String> result = new ArrayList<String>(subscriptions.keySet());
        Collections.sort(result);
        return result;
    }

    private void startSubscriber() {
        subscriberThread = new Thread(new Runnable() {
            @Override
            public void run() {
                subscribeLoop();
            }
        }, "LmCore-RedisSubscriber");
        subscriberThread.setDaemon(true);
        subscriberThread.start();
    }

    private void subscribeLoop() {
        while (enabled && !Thread.currentThread().isInterrupted()) {
            try (Jedis jedis = pool.getResource()) {
                JedisPubSub pubSub = new JedisPubSub() {
                    @Override
                    public void onMessage(String channel, String message) {
                        if (config.channel().equals(channel)) {
                            dispatch(message);
                        }
                    }
                };
                activePubSub = pubSub;
                operational = true;
                lastError = "ok";
                jedis.subscribe(pubSub, config.channel());
            } catch (Exception exception) {
                if (enabled) {
                    operational = false;
                    lastError = safeMessage(exception);
                    plugin.getLogger().warning("LmCore Redis subscribe failed: " + lastError);
                }
            } finally {
                activePubSub = null;
            }
            if (!enabled) {
                break;
            }
            try {
                Thread.sleep(config.reconnectDelayMillis());
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    private void dispatch(String rawMessage) {
        RedisEventEnvelope envelope;
        try {
            envelope = json.fromJson(rawMessage, RedisEventEnvelope.class);
        } catch (Exception exception) {
            lastError = "invalid-envelope";
            return;
        }
        if (envelope == null || envelope.topic() == null) {
            return;
        }
        if (envelope.targetServerId() != null
                && envelope.targetServerId().trim().length() > 0
                && !envelope.targetServerId().equalsIgnoreCase(serverIdentity.serverId())) {
            return;
        }

        for (CopyOnWriteArrayList<SubscriptionImpl> handlers : subscriptions.values()) {
            dispatchToHandlers(handlers, envelope);
        }
    }

    private void dispatchToHandlers(CopyOnWriteArrayList<SubscriptionImpl> handlers, final RedisEventEnvelope envelope) {
        if (handlers == null || handlers.isEmpty()) {
            return;
        }
        for (final SubscriptionImpl subscription : handlers) {
            if (subscription.closed()) {
                continue;
            }
            if (!RedisTopicRoutingRules.matches(subscription.topic(), envelope.topic())) {
                continue;
            }
            scheduler.runSync(subscription.owner(), new Runnable() {
                @Override
                public void run() {
                    if (!subscription.closed()) {
                        subscription.handler().handle(envelope);
                    }
                }
            });
        }
    }

    private synchronized void shutdownTransport() {
        enabled = false;
        operational = false;

        JedisPubSub pubSub = activePubSub;
        activePubSub = null;
        if (pubSub != null) {
            try {
                pubSub.unsubscribe();
            } catch (Exception ignored) {
            }
        }

        Thread currentThread = subscriberThread;
        subscriberThread = null;
        if (currentThread != null) {
            currentThread.interrupt();
        }

        JedisPool currentPool = pool;
        pool = null;
        if (currentPool != null) {
            try {
                currentPool.close();
            } catch (Exception ignored) {
            }
        }
    }

    private String normalizeTopic(String topic) {
        if (topic == null || topic.trim().isEmpty()) {
            throw new IllegalArgumentException("topic is blank");
        }
        return topic.trim();
    }

    private String safeMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.trim().isEmpty() ? exception.getClass().getSimpleName() : message;
    }

    private final class SubscriptionImpl implements RedisSubscription {
        private final Plugin owner;
        private final String topic;
        private final RedisEventHandler handler;
        private final AtomicBoolean closed = new AtomicBoolean(false);

        private SubscriptionImpl(Plugin owner, String topic, RedisEventHandler handler) {
            this.owner = owner;
            this.topic = topic;
            this.handler = handler;
        }

        private Plugin owner() {
            return owner;
        }

        private RedisEventHandler handler() {
            return handler;
        }

        @Override
        public String topic() {
            return topic;
        }

        @Override
        public boolean closed() {
            return closed.get();
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            CopyOnWriteArrayList<SubscriptionImpl> handlers = subscriptions.get(topic);
            if (handlers != null) {
                handlers.remove(this);
                if (handlers.isEmpty()) {
                    subscriptions.remove(topic, handlers);
                }
            }
        }
    }
}
