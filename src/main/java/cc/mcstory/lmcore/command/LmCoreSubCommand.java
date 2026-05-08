package cc.mcstory.lmcore.command;

import org.bukkit.command.CommandSender;

import java.util.List;

interface LmCoreSubCommand {
    String name();

    void execute(CommandSender sender, String[] args);

    List<String> tabComplete(CommandSender sender, String[] args);
}
