package cc.mcstory.lmcore.api;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PlayerDirectoryService {
    List<PlayerDirectoryEntry> listOnlinePlayers();

    Optional<PlayerDirectoryEntry> findOnlinePlayer(UUID playerId);

    String statusMessage();
}
