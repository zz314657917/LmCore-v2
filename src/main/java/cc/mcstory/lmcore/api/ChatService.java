package cc.mcstory.lmcore.api;

import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

public interface ChatService {
    boolean isPlayerChatAvailable();

    boolean isBukkitFallbackEnabled();

    void registerCapture(Plugin owner, ChatCaptureHandler handler);

    void unregisterCapture(Plugin owner);

    String statusMessage();

    default ChatSelftestResult selftestBukkitFallback(Plugin owner, Player player, String message) {
        return ChatSelftestResult.failure(
                isPlayerChatAvailable(),
                isBukkitFallbackEnabled(),
                false,
                null,
                message,
                "chat selftest is not supported by this implementation"
        );
    }

    default ChatPlayerChatSelftestResult selftestPlayerChat(Plugin owner, Player player, String message) {
        return ChatPlayerChatSelftestResult.failure(
                isPlayerChatAvailable(),
                false,
                false,
                false,
                "",
                player == null ? "" : player.getName(),
                message,
                message,
                "PlayerChat selftest is not supported by this implementation"
        );
    }
}
