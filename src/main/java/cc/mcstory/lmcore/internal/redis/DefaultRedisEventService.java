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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class DefaultRedisEventService implements RedisEventService {
    private static final int PROTOCOL_VERSION = 1;
    private static final int MAX_RAW_MESSAGE_BYTES = 65536;
    private static final int MAX_PAYLOAD_BYTES = 32768;
    private static final int MAX_TOPIC_LENGTH = 128;
    private static final int MAX_EVENT_ID_LENGTH = 128;
    private static final int MAX_PENDING_SYNC_DISPATCHES = 1024;
    private static final int MAX_DEDUP_EVENTS = 4096;
    private static final long EVENT_CLOCK_SKEW_MILLIS = 600000L;
    private static final long DEDUP_TTL_MILLIS = 600000L;
    private static final long SUBSCRIBER_STOP_WAIT_MILLIS = 1000L;

    private final JavaPlugin plugin;
    private final SchedulerService scheduler;
    private final JsonService json;
    private final ServerIdentityService serverIdentity;
    private final Map<String, CopyOnWriteArrayList<SubscriptionImpl>> exactSubscriptions =
            new ConcurrentHashMap<String, CopyOnWriteArrayList<SubscriptionImpl>>();
    private final Map<String, CopyOnWriteArrayList<SubscriptionImpl>> wildcardSubscriptions =
            new ConcurrentHashMap<String, CopyOnWriteArrayList<SubscriptionImpl>>();
    private final Map<String, Long> recentEventIds = new ConcurrentHashMap<String, Long>();
    private final AtomicInteger pendingSyncDispatches = new AtomicInteger();

    private volatile RedisRuntimeConfig config = new RedisRuntimeConfig(false, "127.0.0.1", 6379, 0, null, null, false, "lmcore:events", 3000, 5000L, "");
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
        this.enabled = config.enabled() && config.signingSecretValid();
        this.operational = false;
        this.lastError = enabled ? "pending" : (config.enabled() ? "redis signing secret is too short" : "disabled");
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
        exactSubscriptions.clear();
        wildcardSubscriptions.clear();
        recentEventIds.clear();
        pendingSyncDispatches.set(0);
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
        boolean wildcard = normalizedTopic.indexOf('*') >= 0;
        Map<String, CopyOnWriteArrayList<SubscriptionImpl>> index = wildcard ? wildcardSubscriptions : exactSubscriptions;
        SubscriptionImpl subscription = new SubscriptionImpl(owner, normalizedTopic, wildcard, handler);
        CopyOnWriteArrayList<SubscriptionImpl> bucket = index.get(normalizedTopic);
        if (bucket == null) {
            CopyOnWriteArrayList<SubscriptionImpl> created = new CopyOnWriteArrayList<SubscriptionImpl>();
            CopyOnWriteArrayList<SubscriptionImpl> previous = index.putIfAbsent(normalizedTopic, created);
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
                    jedis.publish(config.channel(), json.toJson(signForPublish(prepareForPublish(envelope))));
                    operational = true;
                    lastError = "ok";
                } catch (Exception exception) {
                    operational = false;
                    lastError = safeMessage(exception);
                    logWarning("LmCore Redis publish failed: " + lastError);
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
                + ", signing=" + config.signingEnabled()
                + ", topics=" + topics().size()
                + ", last-error=" + lastError;
    }

    @Override
    public List<String> topics() {
        List<String> result = new ArrayList<String>(exactSubscriptions.keySet());
        result.addAll(wildcardSubscriptions.keySet());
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
                    logWarning("LmCore Redis subscribe failed: " + lastError);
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
        if (rawMessage == null) {
            lastError = "invalid-envelope";
            return;
        }
        if (rawMessage.getBytes(StandardCharsets.UTF_8).length > MAX_RAW_MESSAGE_BYTES) {
            lastError = "redis-message-too-large";
            return;
        }
        RedisEventEnvelope envelope;
        try {
            envelope = json.fromJson(rawMessage, RedisEventEnvelope.class);
        } catch (Exception exception) {
            lastError = "invalid-envelope";
            return;
        }
        if (!acceptEnvelope(envelope)) {
            return;
        }

        CopyOnWriteArrayList<SubscriptionImpl> exactHandlers = exactSubscriptions.get(normalizeTopic(envelope.topic()));
        dispatchToHandlers(exactHandlers, envelope);
        for (CopyOnWriteArrayList<SubscriptionImpl> handlers : wildcardSubscriptions.values()) {
            dispatchToHandlers(handlers, envelope);
        }
    }

    private boolean acceptEnvelope(RedisEventEnvelope envelope) {
        if (envelope == null) {
            lastError = "invalid-envelope";
            return false;
        }
        if (envelope.protocolVersion() != PROTOCOL_VERSION) {
            lastError = "unsupported-redis-protocol";
            return false;
        }
        String eventId = trimToEmpty(envelope.eventId());
        if (eventId.length() == 0 || eventId.length() > MAX_EVENT_ID_LENGTH) {
            lastError = "invalid-redis-event-id";
            return false;
        }
        String topic = trimToEmpty(envelope.topic());
        if (topic.length() == 0 || topic.length() > MAX_TOPIC_LENGTH || topic.indexOf('*') >= 0) {
            lastError = "invalid-redis-topic";
            return false;
        }
        String payload = envelope.payloadJson();
        if (payload != null && payload.getBytes(StandardCharsets.UTF_8).length > MAX_PAYLOAD_BYTES) {
            lastError = "redis-payload-too-large";
            return false;
        }
        long now = System.currentTimeMillis();
        long occurredAt = envelope.occurredAt();
        if (occurredAt <= 0L || Math.abs(now - occurredAt) > EVENT_CLOCK_SKEW_MILLIS) {
            lastError = "stale-redis-event";
            return false;
        }
        if (envelope.targetServerId() != null
                && envelope.targetServerId().trim().length() > 0
                && !envelope.targetServerId().equalsIgnoreCase(serverIdentity.serverId())) {
            return false;
        }
        if (config.signingEnabled() && !verifySignature(envelope)) {
            lastError = "invalid-redis-signature";
            return false;
        }
        if (!rememberEventId(eventId, now)) {
            lastError = "duplicate-redis-event";
            return false;
        }
        return true;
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
            if (pendingSyncDispatches.incrementAndGet() > MAX_PENDING_SYNC_DISPATCHES) {
                pendingSyncDispatches.decrementAndGet();
                lastError = "redis-dispatch-overloaded";
                continue;
            }
            try {
                scheduler.runSync(subscription.owner(), new Runnable() {
                    @Override
                    public void run() {
                        try {
                            if (!subscription.closed()) {
                                subscription.handler().handle(envelope);
                            }
                        } catch (RuntimeException exception) {
                            lastError = "redis-handler-failed";
                            logWarning("LmCore Redis handler failed for topic " + subscription.topic() + ": " + safeMessage(exception));
                        } finally {
                            pendingSyncDispatches.decrementAndGet();
                        }
                    }
                });
            } catch (RuntimeException exception) {
                pendingSyncDispatches.decrementAndGet();
                lastError = "redis-dispatch-scheduler-failed";
                logWarning("LmCore Redis scheduler dispatch failed for topic " + subscription.topic() + ": " + safeMessage(exception));
            }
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

        if (currentThread != null && currentThread != Thread.currentThread()) {
            try {
                currentThread.join(SUBSCRIBER_STOP_WAIT_MILLIS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            if (currentThread.isAlive()) {
                lastError = "subscriber-stop-timeout";
            }
        }
    }

    private String normalizeTopic(String topic) {
        if (topic == null || topic.trim().isEmpty()) {
            throw new IllegalArgumentException("topic is blank");
        }
        String normalized = topic.trim().toLowerCase();
        if (normalized.length() > MAX_TOPIC_LENGTH) {
            throw new IllegalArgumentException("topic is too long");
        }
        return normalized;
    }

    private String safeMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.trim().isEmpty() ? exception.getClass().getSimpleName() : message;
    }

    private RedisEventEnvelope signForPublish(RedisEventEnvelope envelope) {
        if (!config.signingEnabled()) {
            return envelope;
        }
        String signature = signatureOf(envelope, config.signingSecret());
        return new RedisEventEnvelope(
                envelope.eventId(),
                envelope.topic(),
                envelope.originServerId(),
                envelope.targetServerId(),
                envelope.targetPlayerId(),
                envelope.occurredAt(),
                envelope.payloadJson(),
                signature
        );
    }

    private RedisEventEnvelope prepareForPublish(RedisEventEnvelope envelope) {
        String topic = normalizeTopic(envelope.topic());
        if (topic.indexOf('*') >= 0) {
            throw new IllegalArgumentException("topic must not contain wildcard");
        }
        String eventId = trimToEmpty(envelope.eventId());
        if (eventId.isEmpty()) {
            eventId = UUID.randomUUID().toString();
        }
        if (eventId.length() > MAX_EVENT_ID_LENGTH) {
            throw new IllegalArgumentException("eventId is too long");
        }
        long occurredAt = envelope.occurredAt();
        long now = System.currentTimeMillis();
        if (occurredAt <= 0L || Math.abs(now - occurredAt) > EVENT_CLOCK_SKEW_MILLIS) {
            occurredAt = now;
        }
        String payload = envelope.payloadJson();
        if (payload != null && payload.getBytes(StandardCharsets.UTF_8).length > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("payload is too large");
        }
        return new RedisEventEnvelope(
                eventId,
                topic,
                envelope.originServerId(),
                envelope.targetServerId(),
                envelope.targetPlayerId(),
                occurredAt,
                payload,
                envelope.signature()
        );
    }

    private boolean verifySignature(RedisEventEnvelope envelope) {
        String signature = trimToEmpty(envelope.signature());
        if (signature.isEmpty()) {
            return false;
        }
        String expected = signatureOf(envelope, config.signingSecret());
        return MessageDigest.isEqual(
                signature.getBytes(StandardCharsets.UTF_8),
                expected.getBytes(StandardCharsets.UTF_8)
        );
    }

    private String signatureOf(RedisEventEnvelope envelope, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            update(mac, String.valueOf(PROTOCOL_VERSION));
            update(mac, envelope.eventId());
            update(mac, envelope.topic());
            update(mac, envelope.originServerId());
            update(mac, envelope.targetServerId());
            update(mac, envelope.targetPlayerId());
            update(mac, String.valueOf(envelope.occurredAt()));
            update(mac, envelope.payloadJson());
            return hex(mac.doFinal());
        } catch (Exception exception) {
            throw new IllegalStateException("redis signature failed", exception);
        }
    }

    private void update(Mac mac, String value) {
        mac.update(trimToEmpty(value).getBytes(StandardCharsets.UTF_8));
        mac.update((byte) '\n');
    }

    private String hex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            String part = Integer.toHexString(value & 0xff);
            if (part.length() == 1) {
                builder.append('0');
            }
            builder.append(part);
        }
        return builder.toString();
    }

    private boolean rememberEventId(String eventId, long now) {
        Long previous = recentEventIds.put(eventId, Long.valueOf(now));
        if (previous != null && previous.longValue() >= now - DEDUP_TTL_MILLIS) {
            return false;
        }
        if (recentEventIds.size() > MAX_DEDUP_EVENTS) {
            pruneRecentEventIds(now);
        }
        return true;
    }

    private void pruneRecentEventIds(long now) {
        Iterator<Map.Entry<String, Long>> iterator = recentEventIds.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, Long> entry = iterator.next();
            if (entry.getValue() == null || entry.getValue().longValue() < now - DEDUP_TTL_MILLIS) {
                iterator.remove();
            }
        }
        if (recentEventIds.size() <= MAX_DEDUP_EVENTS) {
            return;
        }
        iterator = recentEventIds.entrySet().iterator();
        while (recentEventIds.size() > MAX_DEDUP_EVENTS && iterator.hasNext()) {
            iterator.next();
            iterator.remove();
        }
    }

    private String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private void logWarning(String message) {
        if (plugin != null && plugin.getLogger() != null) {
            plugin.getLogger().warning(message);
        }
    }

    private final class SubscriptionImpl implements RedisSubscription {
        private final Plugin owner;
        private final String topic;
        private final boolean wildcard;
        private final RedisEventHandler handler;
        private final AtomicBoolean closed = new AtomicBoolean(false);

        private SubscriptionImpl(Plugin owner, String topic, boolean wildcard, RedisEventHandler handler) {
            this.owner = owner;
            this.topic = topic;
            this.wildcard = wildcard;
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
            Map<String, CopyOnWriteArrayList<SubscriptionImpl>> index = wildcard ? wildcardSubscriptions : exactSubscriptions;
            CopyOnWriteArrayList<SubscriptionImpl> handlers = index.get(topic);
            if (handlers != null) {
                handlers.remove(this);
                if (handlers.isEmpty()) {
                    index.remove(topic, handlers);
                }
            }
        }
    }
}
