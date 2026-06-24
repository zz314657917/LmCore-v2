package cc.mcstory.lmcore.api;

public final class ChatSelftestResult {
    private final boolean success;
    private final boolean playerChatAvailable;
    private final boolean bukkitFallbackEnabled;
    private final boolean captured;
    private final ChatMessageType type;
    private final String message;
    private final String error;

    private ChatSelftestResult(boolean success,
                               boolean playerChatAvailable,
                               boolean bukkitFallbackEnabled,
                               boolean captured,
                               ChatMessageType type,
                               String message,
                               String error) {
        this.success = success;
        this.playerChatAvailable = playerChatAvailable;
        this.bukkitFallbackEnabled = bukkitFallbackEnabled;
        this.captured = captured;
        this.type = type;
        this.message = message == null ? "" : message;
        this.error = error == null ? "" : error;
    }

    public static ChatSelftestResult success(boolean playerChatAvailable,
                                             boolean bukkitFallbackEnabled,
                                             ChatMessageType type,
                                             String message) {
        return new ChatSelftestResult(true, playerChatAvailable, bukkitFallbackEnabled, true, type, message, "");
    }

    public static ChatSelftestResult failure(boolean playerChatAvailable,
                                             boolean bukkitFallbackEnabled,
                                             boolean captured,
                                             ChatMessageType type,
                                             String message,
                                             String error) {
        return new ChatSelftestResult(false, playerChatAvailable, bukkitFallbackEnabled, captured, type, message, error);
    }

    public boolean isSuccess() {
        return success;
    }

    public boolean isPlayerChatAvailable() {
        return playerChatAvailable;
    }

    public boolean isBukkitFallbackEnabled() {
        return bukkitFallbackEnabled;
    }

    public boolean isCaptured() {
        return captured;
    }

    public ChatMessageType getType() {
        return type;
    }

    public String getMessage() {
        return message;
    }

    public String getError() {
        return error;
    }
}
