package cc.mcstory.lmcore.api;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public interface ProxyTransferService {
    CompletableFuture<ProxyTransferResult> transfer(UUID playerId, String targetServerId);

    String statusMessage();
}
