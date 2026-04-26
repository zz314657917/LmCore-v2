package cc.mcstory.lmcore.api;

import java.util.UUID;

public final class PlayerDirectoryEntry {
    private final UUID playerId;
    private final String playerName;
    private final String serverId;

    public PlayerDirectoryEntry(UUID playerId, String playerName, String serverId) {
        this.playerId = playerId;
        this.playerName = playerName == null ? "" : playerName;
        this.serverId = serverId == null ? "" : serverId;
    }

    public UUID getPlayerId() {
        return playerId;
    }

    public String getPlayerName() {
        return playerName;
    }

    public String getServerId() {
        return serverId;
    }
}
