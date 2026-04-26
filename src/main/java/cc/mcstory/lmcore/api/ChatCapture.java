package cc.mcstory.lmcore.api;

import org.bukkit.entity.Player;

public final class ChatCapture {
    private final Player player;
    private final String message;
    private final ChatMessageType type;
    private final String channel;
    private final String targetName;
    private final Object originalEvent;

    public ChatCapture(Player player, String message, ChatMessageType type, String channel, String targetName, Object originalEvent) {
        this.player = player;
        this.message = message;
        this.type = type;
        this.channel = channel;
        this.targetName = targetName;
        this.originalEvent = originalEvent;
    }

    public Player getPlayer() {
        return player;
    }

    public String getMessage() {
        return message;
    }

    public ChatMessageType getType() {
        return type;
    }

    public String getChannel() {
        return channel;
    }

    public String getTargetName() {
        return targetName;
    }

    public Object getOriginalEvent() {
        return originalEvent;
    }
}
