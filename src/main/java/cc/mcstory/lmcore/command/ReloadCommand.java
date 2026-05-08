package cc.mcstory.lmcore.command;

import cc.mcstory.lmcore.api.ReloadResult;
import org.bukkit.command.CommandSender;

import java.util.Collections;
import java.util.List;

final class ReloadCommand implements LmCoreSubCommand {
    private final LmCoreCommandContext context;

    ReloadCommand(LmCoreCommandContext context) {
        this.context = context;
    }

    @Override
    public String name() {
        return "reload";
    }

    @Override
    public void execute(CommandSender sender, String[] args) {
        ReloadResult result = context.lifecycle().reload();
        context.messages().sendPrefixed(sender, result.isSuccess() ? "&a重载完成。" : "&e重载完成，但存在失败项。");
        for (String line : result.getMessages()) {
            context.messages().send(sender, "&7- &f" + line);
        }
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String[] args) {
        return Collections.emptyList();
    }
}
