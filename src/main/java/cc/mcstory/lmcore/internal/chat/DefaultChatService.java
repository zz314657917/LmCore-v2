package cc.mcstory.lmcore.internal.chat;

import cc.mcstory.lmcore.api.ChatCapture;
import cc.mcstory.lmcore.api.ChatCaptureHandler;
import cc.mcstory.lmcore.api.ChatMessageType;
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
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class DefaultChatService implements ChatService {
    private static final String CHANNEL_EVENT = "cn.handyplus.chat.event.PlayerChannelChatEvent";
    private static final String TELL_EVENT = "cn.handyplus.chat.event.PlayerChannelTellEvent";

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
