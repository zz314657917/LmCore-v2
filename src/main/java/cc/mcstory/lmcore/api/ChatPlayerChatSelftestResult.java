package cc.mcstory.lmcore.api;

public final class ChatPlayerChatSelftestResult {
    private final boolean success;
    private final boolean playerChatAvailable;
    private final boolean playerChatEnabled;
    private final boolean channelCaptured;
    private final boolean tellCaptured;
    private final String channelName;
    private final String tellTargetName;
    private final String channelMessage;
    private final String tellMessage;
    private final String error;

    private ChatPlayerChatSelftestResult(boolean success,
                                         boolean playerChatAvailable,
                                         boolean playerChatEnabled,
                                         boolean channelCaptured,
                                         boolean tellCaptured,
                                         String channelName,
                                         String tellTargetName,
                                         String channelMessage,
                                         String tellMessage,
                                         String error) {
        this.success = success;
        this.playerChatAvailable = playerChatAvailable;
        this.playerChatEnabled = playerChatEnabled;
        this.channelCaptured = channelCaptured;
        this.tellCaptured = tellCaptured;
        this.channelName = channelName == null ? "" : channelName;
        this.tellTargetName = tellTargetName == null ? "" : tellTargetName;
        this.channelMessage = channelMessage == null ? "" : channelMessage;
        this.tellMessage = tellMessage == null ? "" : tellMessage;
        this.error = error == null ? "" : error;
    }

    public static ChatPlayerChatSelftestResult success(boolean playerChatAvailable,
                                                       boolean playerChatEnabled,
                                                       String channelName,
                                                       String tellTargetName,
                                                       String channelMessage,
                                                       String tellMessage) {
        return new ChatPlayerChatSelftestResult(true, playerChatAvailable, playerChatEnabled, true, true,
                channelName, tellTargetName, channelMessage, tellMessage, "");
    }

    public static ChatPlayerChatSelftestResult failure(boolean playerChatAvailable,
                                                       boolean playerChatEnabled,
                                                       boolean channelCaptured,
                                                       boolean tellCaptured,
                                                       String channelName,
                                                       String tellTargetName,
                                                       String channelMessage,
                                                       String tellMessage,
                                                       String error) {
        return new ChatPlayerChatSelftestResult(false, playerChatAvailable, playerChatEnabled,
                channelCaptured, tellCaptured, channelName, tellTargetName, channelMessage, tellMessage, error);
    }

    public boolean isSuccess() {
        return success;
    }

    public boolean isPlayerChatAvailable() {
        return playerChatAvailable;
    }

    public boolean isPlayerChatEnabled() {
        return playerChatEnabled;
    }

    public boolean isChannelCaptured() {
        return channelCaptured;
    }

    public boolean isTellCaptured() {
        return tellCaptured;
    }

    public String getChannelName() {
        return channelName;
    }

    public String getTellTargetName() {
        return tellTargetName;
    }

    public String getChannelMessage() {
        return channelMessage;
    }

    public String getTellMessage() {
        return tellMessage;
    }

    public String getError() {
        return error;
    }
}
