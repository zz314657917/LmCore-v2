package cc.mcstory.lmcore.api;

import java.util.List;
import java.util.UUID;

public interface PlayerCurrencyService {
    boolean isEnabled();

    boolean isAvailable();

    long getBalance(UUID playerId, String currencyType);

    boolean has(UUID playerId, String currencyType, long amount);

    boolean give(UUID playerId, String currencyType, long amount, String source, String reason);

    boolean take(UUID playerId, String currencyType, long amount, String source, String reason);

    boolean set(UUID playerId, String currencyType, long amount, String source, String reason);

    List<String> findTypes();

    String getDescription(String currencyType);

    String statusMessage();
}
