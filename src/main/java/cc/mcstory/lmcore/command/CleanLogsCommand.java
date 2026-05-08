package cc.mcstory.lmcore.command;

import cc.mcstory.lmcore.internal.logs.DefaultLogCleanupService;
import cc.mcstory.lmcore.internal.logs.LogCleanupRunResult;
import org.bukkit.command.CommandSender;

import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

final class CleanLogsCommand implements LmCoreSubCommand {
    private final LmCoreCommandContext context;

    CleanLogsCommand(LmCoreCommandContext context) {
        this.context = context;
    }

    @Override
    public String name() {
        return "cleanlogs";
    }

    @Override
    public void execute(final CommandSender sender, String[] args) {
        DefaultLogCleanupService.TriggerResult triggerResult = context.logCleanup().runManualCleanup(new Consumer<LogCleanupRunResult>() {
            @Override
            public void accept(final LogCleanupRunResult result) {
                context.scheduler().runSync(context.plugin(), new Runnable() {
                    @Override
                    public void run() {
                        if (result.isSkipped()) {
                            context.messages().sendPrefixed(sender, "&e日志清理已跳过。");
                        } else if (result.isSuccess()) {
                            context.messages().sendPrefixed(sender, "&a日志清理完成。");
                        } else {
                            context.messages().sendPrefixed(sender, "&e日志清理完成，但存在异常。");
                        }
                        context.messages().send(sender, "&7- &f" + result.summary());
                    }
                });
            }
        });
        if (triggerResult == DefaultLogCleanupService.TriggerResult.DISABLED) {
            context.messages().sendPrefixed(sender, "&e日志清理已关闭。");
            return;
        }
        if (triggerResult == DefaultLogCleanupService.TriggerResult.BUSY) {
            context.messages().sendPrefixed(sender, "&e日志清理任务正在执行中。");
            return;
        }
        context.messages().sendPrefixed(sender, "&7已开始清理 logs 目录中的过期日志...");
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String[] args) {
        return Collections.emptyList();
    }
}
