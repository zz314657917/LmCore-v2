package cc.mcstory.lmcore.command;

import cc.mcstory.lmcore.api.DatabaseService;
import org.bukkit.command.CommandSender;

import java.util.Collections;
import java.util.List;

final class DatabaseTestCommand implements LmCoreSubCommand {
    private final LmCoreCommandContext context;

    DatabaseTestCommand(LmCoreCommandContext context) {
        this.context = context;
    }

    @Override
    public String name() {
        return "testdb";
    }

    @Override
    public void execute(CommandSender sender, String[] args) {
        String profileName = args.length >= 2 ? args[1].trim() : "";
        String target = profileName.length() == 0 ? "default" : profileName;
        DatabaseService database = profileName.length() == 0
                ? context.databases().database()
                : context.databases().database(profileName);
        boolean ok = database.testConnection();
        if (ok) {
            context.messages().sendPrefixed(sender, "&a数据库连接测试成功。 &7(profile=" + target + ")");
            context.messages().send(sender, "&7- &f" + database.statusMessage());
            return;
        }
        context.messages().sendPrefixed(sender, "&c数据库连接测试失败或未启用。 &7(profile=" + target + ")");
        context.messages().send(sender, "&7- &f" + database.statusMessage());
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String[] args) {
        if (args.length == 2) {
            return context.filter(context.databases().configuredProfiles(), args[1]);
        }
        return Collections.emptyList();
    }
}
