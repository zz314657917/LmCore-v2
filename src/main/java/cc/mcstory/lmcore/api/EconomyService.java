package cc.mcstory.lmcore.api;

import org.bukkit.OfflinePlayer;

import java.util.List;
import java.util.UUID;

public interface EconomyService {
    boolean isAvailable(CurrencyRef currency);

    List<String> availableProviders();

    double getBalance(OfflinePlayer player, CurrencyRef currency);

    double getBalance(UUID playerId, CurrencyRef currency);

    boolean has(OfflinePlayer player, CurrencyRef currency, double amount);

    boolean has(UUID playerId, CurrencyRef currency, double amount);

    EconomyResult withdraw(OfflinePlayer player, CurrencyRef currency, double amount, String reason);

    EconomyResult withdraw(UUID playerId, CurrencyRef currency, double amount, String reason);

    EconomyResult deposit(OfflinePlayer player, CurrencyRef currency, double amount, String reason);

    EconomyResult deposit(UUID playerId, CurrencyRef currency, double amount, String reason);

    EconomyResult set(OfflinePlayer player, CurrencyRef currency, double amount, String reason);

    EconomyResult set(UUID playerId, CurrencyRef currency, double amount, String reason);

    String format(CurrencyRef currency, double amount);

    String statusMessage();
}
