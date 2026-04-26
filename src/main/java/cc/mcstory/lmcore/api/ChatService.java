package cc.mcstory.lmcore.api;

import org.bukkit.plugin.Plugin;

public interface ChatService {
    boolean isPlayerChatAvailable();

    boolean isBukkitFallbackEnabled();

    void registerCapture(Plugin owner, ChatCaptureHandler handler);

    void unregisterCapture(Plugin owner);

    String statusMessage();
}
