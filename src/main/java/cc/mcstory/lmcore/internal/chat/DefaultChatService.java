package cc.mcstory.lmcore.internal.chat;

import cc.mcstory.lmcore.api.ChatCapture;
import cc.mcstory.lmcore.api.ChatCaptureHandler;
import cc.mcstory.lmcore.api.ChatMessageType;
import cc.mcstory.lmcore.api.ChatPlayerChatSelftestResult;
import cc.mcstory.lmcore.api.ChatSelftestResult;
import cc.mcstory.lmcore.api.ChatService;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventException;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

public final class DefaultChatService implements ChatService {
    private static final String CHANNEL_EVENT = "cn.handyplus.chat.event.PlayerChannelChatEvent";
    private static final String TELL_EVENT = "cn.handyplus.chat.event.PlayerChannelTellEvent";
    private static final String BC_MESSAGE_PARAM = "cn.handyplus.chat.lib.util.BcUtil$BcMessageParam";
    private static final String SELFTEST_CHANNEL = "lmcore-selftest";

    private final JavaPlugin corePlugin;
    private final Map<Plugin, List<Listener>> listeners = new ConcurrentHashMap<Plugin, List<Listener>>();
    private volatile boolean playerChatEnabled = true;
    private volatile boolean bukkitFallbackEnabled = true;

    public DefaultChatService(JavaPlugin corePlugin) {
        this.corePlugin = corePlugin;
    }

    public void reload(FileConfiguration config) {
        playerChatEnabled = config.getBoolean("chat.player-chat.enabled", true);
        bukkitFallbackEnabled = config.getBoolean("chat.bukkit-fallback.enabled", true);
    }

    @Override
    public boolean isPlayerChatAvailable() {
        return isClassVisible(CHANNEL_EVENT) && isClassVisible(TELL_EVENT);
    }

    @Override
    public boolean isBukkitFallbackEnabled() {
        return bukkitFallbackEnabled;
    }

    @Override
    public void registerCapture(Plugin owner, ChatCaptureHandler handler) {
        if (handler == null) {
            throw new IllegalArgumentException("ChatCaptureHandler cannot be null.");
        }
        Plugin actualOwner = owner == null ? corePlugin : owner;
        unregisterCapture(actualOwner);

        List<Listener> registered = new ArrayList<Listener>();
        if (playerChatEnabled && isPlayerChatAvailable()) {
            registerReflectEvent(actualOwner, registered, CHANNEL_EVENT, ChatMessageType.CHANNEL, handler);
            registerReflectEvent(actualOwner, registered, TELL_EVENT, ChatMessageType.TELL, handler);
        }
        if (bukkitFallbackEnabled) {
            registerBukkitFallback(actualOwner, registered, handler);
        }
        listeners.put(actualOwner, Collections.unmodifiableList(registered));
    }

    @Override
    public void unregisterCapture(Plugin owner) {
        Plugin actualOwner = owner == null ? corePlugin : owner;
        List<Listener> registered = listeners.remove(actualOwner);
        if (registered == null) {
            return;
        }
        for (Listener listener : registered) {
            HandlerList.unregisterAll(listener);
        }
    }

    @Override
    public String statusMessage() {
        return "PlayerChat=" + (isPlayerChatAvailable() ? "available" : "missing")
                + ", player-chat-enabled=" + playerChatEnabled
                + ", bukkit-fallback=" + bukkitFallbackEnabled;
    }

    @Override
    public ChatSelftestResult selftestBukkitFallback(Plugin owner, Player player, String message) {
        Plugin actualOwner = owner == null ? corePlugin : owner;
        String probeMessage = message == null || message.trim().isEmpty()
                ? "lmcore-chat-selftest"
                : message;
        if (player == null) {
            return ChatSelftestResult.failure(
                    isPlayerChatAvailable(),
                    bukkitFallbackEnabled,
                    false,
                    null,
                    probeMessage,
                    "player is required"
            );
        }
        if (!bukkitFallbackEnabled) {
            return ChatSelftestResult.failure(
                    isPlayerChatAvailable(),
                    false,
                    false,
                    null,
                    probeMessage,
                    "bukkit fallback is disabled"
            );
        }

        final AtomicReference<ChatCapture> captured = new AtomicReference<ChatCapture>();
        List<Listener> selftestListeners = new ArrayList<Listener>();
        registerBukkitFallback(actualOwner, selftestListeners, new ChatCaptureHandler() {
            @Override
            public void handle(ChatCapture capture) {
                if (capture != null && probeMessage.equals(capture.getMessage())) {
                    captured.compareAndSet(null, capture);
                }
            }
        });
        try {
            Set<Player> recipients = new HashSet<Player>();
            recipients.add(player);
            AsyncPlayerChatEvent event = new AsyncPlayerChatEvent(false, player, probeMessage, recipients);
            Bukkit.getPluginManager().callEvent(event);
        } catch (Throwable throwable) {
            return ChatSelftestResult.failure(
                    isPlayerChatAvailable(),
                    bukkitFallbackEnabled,
                    captured.get() != null,
                    captured.get() == null ? null : captured.get().getType(),
                    probeMessage,
                    throwable.getMessage() == null ? throwable.getClass().getSimpleName() : throwable.getMessage()
            );
        } finally {
            for (Listener listener : selftestListeners) {
                HandlerList.unregisterAll(listener);
            }
        }

        ChatCapture capture = captured.get();
        if (capture == null) {
            return ChatSelftestResult.failure(
                    isPlayerChatAvailable(),
                    bukkitFallbackEnabled,
                    false,
                    null,
                    probeMessage,
                    "fallback event was not captured"
            );
        }
        if (capture.getType() != ChatMessageType.PUBLIC) {
            return ChatSelftestResult.failure(
                    isPlayerChatAvailable(),
                    bukkitFallbackEnabled,
                    true,
                    capture.getType(),
                    probeMessage,
                    "unexpected capture type"
            );
        }
        return ChatSelftestResult.success(
                isPlayerChatAvailable(),
                bukkitFallbackEnabled,
                capture.getType(),
                capture.getMessage()
        );
    }

    @Override
    public ChatPlayerChatSelftestResult selftestPlayerChat(Plugin owner, Player player, String message) {
        Plugin actualOwner = owner == null ? corePlugin : owner;
        String probeMessage = message == null || message.trim().isEmpty()
                ? "lmcore-playerchat-selftest"
                : message;
        String tellTargetName = player == null ? "" : player.getName();
        if (player == null) {
            return playerChatFailure(false, false, SELFTEST_CHANNEL, tellTargetName,
                    probeMessage, probeMessage, "player is required");
        }
        if (!playerChatEnabled) {
            return playerChatFailure(false, false, SELFTEST_CHANNEL, tellTargetName,
                    probeMessage, probeMessage, "PlayerChat adapter is disabled");
        }
        if (!isPlayerChatAvailable() || !isClassVisible(BC_MESSAGE_PARAM)) {
            return playerChatFailure(false, false, SELFTEST_CHANNEL, tellTargetName,
                    probeMessage, probeMessage, "PlayerChat event classes are missing");
        }

        final AtomicReference<ChatCapture> channelCapture = new AtomicReference<ChatCapture>();
        final AtomicReference<ChatCapture> tellCapture = new AtomicReference<ChatCapture>();
        List<Listener> selftestListeners = new ArrayList<Listener>();
        registerReflectEvent(actualOwner, selftestListeners, CHANNEL_EVENT, ChatMessageType.CHANNEL, new ChatCaptureHandler() {
            @Override
            public void handle(ChatCapture capture) {
                if (capture != null && probeMessage.equals(capture.getMessage())) {
                    channelCapture.compareAndSet(null, capture);
                }
            }
        });
        registerReflectEvent(actualOwner, selftestListeners, TELL_EVENT, ChatMessageType.TELL, new ChatCaptureHandler() {
            @Override
            public void handle(ChatCapture capture) {
                if (capture != null && probeMessage.equals(capture.getMessage())) {
                    tellCapture.compareAndSet(null, capture);
                }
            }
        });

        try {
            if (selftestListeners.size() < 2) {
                return playerChatFailure(false, false, SELFTEST_CHANNEL, tellTargetName,
                        probeMessage, probeMessage, "PlayerChat listeners were not registered");
            }
            callPlayerChatEvent(CHANNEL_EVENT, player, probeMessage, SELFTEST_CHANNEL, null, "channel");
            callPlayerChatEvent(TELL_EVENT, player, probeMessage, null, tellTargetName, "tell");
        } catch (Throwable throwable) {
            ChatCapture channel = channelCapture.get();
            ChatCapture tell = tellCapture.get();
            return playerChatFailure(channel != null, tell != null, SELFTEST_CHANNEL, tellTargetName,
                    channel == null ? probeMessage : channel.getMessage(),
                    tell == null ? probeMessage : tell.getMessage(),
                    throwable.getMessage() == null ? throwable.getClass().getSimpleName() : throwable.getMessage());
        } finally {
            for (Listener listener : selftestListeners) {
                HandlerList.unregisterAll(listener);
            }
        }

        ChatCapture channel = channelCapture.get();
        ChatCapture tell = tellCapture.get();
        if (channel == null || tell == null) {
            return playerChatFailure(channel != null, tell != null, SELFTEST_CHANNEL, tellTargetName,
                    channel == null ? probeMessage : channel.getMessage(),
                    tell == null ? probeMessage : tell.getMessage(),
                    "PlayerChat event was not captured");
        }
        if (channel.getType() != ChatMessageType.CHANNEL || tell.getType() != ChatMessageType.TELL) {
            return playerChatFailure(true, true, SELFTEST_CHANNEL, tellTargetName,
                    channel.getMessage(), tell.getMessage(), "unexpected capture type");
        }
        return ChatPlayerChatSelftestResult.success(
                true,
                playerChatEnabled,
                channel.getChannel(),
                tell.getTargetName(),
                channel.getMessage(),
                tell.getMessage()
        );
    }

    public void shutdown() {
        for (Plugin owner : new ArrayList<Plugin>(listeners.keySet())) {
            unregisterCapture(owner);
        }
    }

    private void registerReflectEvent(final Plugin owner, List<Listener> registered, String className,
                                      final ChatMessageType type, final ChatCaptureHandler handler) {
        try {
            Class<?> rawClass = Class.forName(className);
            if (!Event.class.isAssignableFrom(rawClass)) {
                return;
            }
            @SuppressWarnings("unchecked")
            Class<? extends Event> eventClass = (Class<? extends Event>) rawClass;
            Listener listener = new Listener() {
            };
            EventExecutor executor = new EventExecutor() {
                @Override
                public void execute(Listener listener, Event event) throws EventException {
                    ChatCapture capture = createCapture(event, type);
                    if (capture != null) {
                        safeHandle(owner, handler, capture);
                    }
                }
            };
            Bukkit.getPluginManager().registerEvent(eventClass, listener, EventPriority.MONITOR, executor, owner, true);
            registered.add(listener);
        } catch (ClassNotFoundException ignored) {
            // PlayerChat is optional.
        }
    }

    private void registerBukkitFallback(final Plugin owner, List<Listener> registered, final ChatCaptureHandler handler) {
        Listener listener = new Listener() {
        };
        EventExecutor executor = new EventExecutor() {
            @Override
            public void execute(Listener listener, Event event) throws EventException {
                if (!(event instanceof AsyncPlayerChatEvent)) {
                    return;
                }
                AsyncPlayerChatEvent chatEvent = (AsyncPlayerChatEvent) event;
                ChatCapture capture = new ChatCapture(
                        chatEvent.getPlayer(),
                        chatEvent.getMessage(),
                        ChatMessageType.PUBLIC,
                        null,
                        null,
                        chatEvent
                );
                safeHandle(owner, handler, capture);
            }
        };
        Bukkit.getPluginManager().registerEvent(AsyncPlayerChatEvent.class, listener, EventPriority.MONITOR, executor, owner, true);
        registered.add(listener);
    }

    private ChatCapture createCapture(Event event, ChatMessageType type) {
        Player player = invokePlayer(event, "getPlayer");
        String message = invokeString(event, "getOriginalMessage");
        if (message == null) {
            message = invokeString(event, "getMessage");
        }
        if (player == null || message == null) {
            return null;
        }
        String channel = type == ChatMessageType.CHANNEL ? invokeString(event, "getChannel") : null;
        String target = type == ChatMessageType.TELL ? invokeString(event, "getTellPlayerName") : null;
        return new ChatCapture(player, message, type, channel, target, event);
    }

    private void callPlayerChatEvent(String eventClassName, Player player, String message,
                                     String channel, String tellTargetName, String type) throws Exception {
        Class<?> paramClass = Class.forName(BC_MESSAGE_PARAM);
        Object param = paramClass.newInstance();
        invokeSetter(param, "setPluginName", "LmCore");
        invokeSetter(param, "setType", type);
        invokeSetter(param, "setPlayerName", player.getName());
        invokeLongSetter(param, "setTimestamp", System.currentTimeMillis());
        invokeSetter(param, "setMessage", playerChatPayload(message, channel, tellTargetName));

        Class<?> eventClass = Class.forName(eventClassName);
        Object event = eventClass.getConstructor(Player.class, paramClass).newInstance(player, param);
        Bukkit.getPluginManager().callEvent((Event) event);
    }

    private ChatPlayerChatSelftestResult playerChatFailure(boolean channelCaptured,
                                                           boolean tellCaptured,
                                                           String channelName,
                                                           String tellTargetName,
                                                           String channelMessage,
                                                           String tellMessage,
                                                           String error) {
        return ChatPlayerChatSelftestResult.failure(
                isPlayerChatAvailable(),
                playerChatEnabled,
                channelCaptured,
                tellCaptured,
                channelName,
                tellTargetName,
                channelMessage,
                tellMessage,
                error
        );
    }

    private String playerChatPayload(String message, String channel, String tellTargetName) {
        return "{"
                + "\"channel\":" + jsonString(channel) + ","
                + "\"message\":" + jsonString(message) + ","
                + "\"tellPlayerName\":" + jsonString(tellTargetName) + ","
                + "\"source\":\"LmCore\""
                + "}";
    }

    private String jsonString(String value) {
        if (value == null) {
            return "null";
        }
        StringBuilder builder = new StringBuilder(value.length() + 2);
        builder.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"':
                    builder.append("\\\"");
                    break;
                case '\\':
                    builder.append("\\\\");
                    break;
                case '\b':
                    builder.append("\\b");
                    break;
                case '\f':
                    builder.append("\\f");
                    break;
                case '\n':
                    builder.append("\\n");
                    break;
                case '\r':
                    builder.append("\\r");
                    break;
                case '\t':
                    builder.append("\\t");
                    break;
                default:
                    if (c < 0x20) {
                        builder.append(String.format("\\u%04x", (int) c));
                    } else {
                        builder.append(c);
                    }
                    break;
            }
        }
        builder.append('"');
        return builder.toString();
    }

    private void invokeSetter(Object target, String methodName, String value) throws Exception {
        target.getClass().getMethod(methodName, String.class).invoke(target, value);
    }

    private void invokeLongSetter(Object target, String methodName, long value) throws Exception {
        target.getClass().getMethod(methodName, Long.class).invoke(target, Long.valueOf(value));
    }

    private Player invokePlayer(Object target, String methodName) {
        Object value = invoke(target, methodName);
        return value instanceof Player ? (Player) value : null;
    }

    private String invokeString(Object target, String methodName) {
        Object value = invoke(target, methodName);
        return value == null ? null : String.valueOf(value);
    }

    private Object invoke(Object target, String methodName) {
        try {
            Method method = target.getClass().getMethod(methodName);
            return method.invoke(target);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void safeHandle(Plugin owner, ChatCaptureHandler handler, ChatCapture capture) {
        try {
            handler.handle(capture);
        } catch (Throwable t) {
            owner.getLogger().warning("LmCore chat capture handler failed: " + t.getMessage());
        }
    }

    private boolean isClassVisible(String className) {
        try {
            Class.forName(className);
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }
}
