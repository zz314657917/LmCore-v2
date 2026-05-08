package cc.mcstory.lmcore.command;

import org.bukkit.command.CommandSender;

import java.util.Collections;
import java.util.List;

final class DepsCommand implements LmCoreSubCommand {
    private final LmCoreCommandContext context;

    DepsCommand(LmCoreCommandContext context) {
        this.context = context;
    }

    @Override
    public String name() {
        return "deps";
    }

    @Override
    public void execute(CommandSender sender, String[] args) {
        for (String line : context.diagnostics().collect()) {
            context.messages().send(sender, "&7- &f" + line);
        }
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String[] args) {
        return Collections.emptyList();
    }
}
