package cc.mcstory.lmcore.command;

import cc.mcstory.lmcore.api.CurrencyRef;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

final class EconomyCommand implements LmCoreSubCommand {
    private static final List<String> DEFAULT_CURRENCIES = Collections.unmodifiableList(Arrays.asList(
            "vault",
            "player_points",
            "player_currency:money"
    ));

    private final LmCoreCommandContext context;

    EconomyCommand(LmCoreCommandContext context) {
        this.context = context;
    }

    @Override
    public String name() {
        return "economy";
    }

    @Override
    public void execute(CommandSender sender, String[] args) {
        if (args.length < 2 || !"selftest".equalsIgnoreCase(args[1])) {
            sendHelp(sender);
            return;
        }
        if (args.length < 3) {
            context.messages().sendPrefixed(sender, "&e用法: /lmcore economy selftest <玩家> [currency...]");
            return;
        }
        Player target = context.resolveOnlinePlayer(sender, args[2]);
        if (target == null) {
            context.messages().sendPrefixed(sender, "&c找不到在线玩家: " + args[2]);
            return;
        }

        List<String> currencyInputs = args.length > 3
                ? Arrays.asList(Arrays.copyOfRange(args, 3, args.length))
                : DEFAULT_CURRENCIES;
        context.messages().sendPrefixed(sender, "&aEconomy selftest started: player=" + target.getName());
        context.messages().send(sender, "&7- &fstatus=" + context.economy().statusMessage());
        context.messages().send(sender, "&7- &favailable-providers=" + context.joinValues(context.economy().availableProviders()));
        for (String input : currencyInputs) {
            CurrencyRef currency = CurrencyRef.parse(input);
            boolean available = context.economy().isAvailable(currency);
            double balance = available ? context.economy().getBalance(target, currency) : 0.0D;
            boolean hasZero = available && context.economy().has(target, currency, 0.0D);
            context.messages().send(sender, "&7- &fcurrency=" + currency.key()
                    + ", provider=" + currency.getProvider()
                    + ", type=" + currency.getType()
                    + ", available=" + available
                    + ", balance=" + formatNumber(balance)
                    + ", has-zero=" + hasZero);
        }
        context.messages().sendPrefixed(sender, "&aEconomy selftest PASS");
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String[] args) {
        if (args.length == 2) {
            return context.filter(Collections.singletonList("selftest"), args[1]);
        }
        if (args.length == 3 && "selftest".equalsIgnoreCase(args[1])) {
            return context.filter(context.onlinePlayerNames(), args[2]);
        }
        if (args.length >= 4 && "selftest".equalsIgnoreCase(args[1])) {
            return context.filter(DEFAULT_CURRENCIES, args[args.length - 1]);
        }
        return Collections.emptyList();
    }

    private void sendHelp(CommandSender sender) {
        context.messages().send(sender, "&bLmCore Economy 命令:");
        context.messages().send(sender, "&7/lmcore economy selftest <玩家> [vault player_points player_currency:money]");
        context.messages().send(sender, "&8Economy selftest 只读取可用性和余额，不扣款、不发钱。");
    }

    private String formatNumber(double value) {
        return Math.rint(value) == value ? String.valueOf((long) value) : String.valueOf(value);
    }
}
