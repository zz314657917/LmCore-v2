package cc.mcstory.lmcore.command;

import cc.mcstory.lmcore.api.AiResponse;
import org.bukkit.command.CommandSender;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;

final class AiTestCommand implements LmCoreSubCommand {
    private final LmCoreCommandContext context;

    AiTestCommand(LmCoreCommandContext context) {
        this.context = context;
    }

    @Override
    public String name() {
        return "testai";
    }

    @Override
    public void execute(final CommandSender sender, String[] args) {
        if (!context.ai().isEnabled()) {
            context.messages().sendPrefixed(sender, "&cAI 服务未启用。");
            return;
        }
        String prompt = args.length <= 1 ? "你好" : context.joinArgs(args, 1);
        context.messages().sendPrefixed(sender, "&7正在请求 AI...");
        CompletableFuture<AiResponse> future = context.ai().chatAsync(prompt);
        future.whenComplete(new java.util.function.BiConsumer<AiResponse, Throwable>() {
            @Override
            public void accept(final AiResponse response, final Throwable throwable) {
                context.scheduler().runSync(context.plugin(), new Runnable() {
                    @Override
                    public void run() {
                        if (throwable != null) {
                            context.messages().sendPrefixed(sender, "&cAI 请求失败: " + context.rootMessage(throwable));
                            return;
                        }
                        List<String> lines = AiTestResultFormatter.lines(response);
                        if (lines.isEmpty()) {
                            context.messages().sendPrefixed(sender, "&eAI 已响应，但没有可显示的结果。");
                            return;
                        }
                        context.messages().sendPrefixed(sender, lines.get(0));
                        for (int i = 1; i < lines.size(); i++) {
                            context.messages().send(sender, lines.get(i));
                        }
                    }
                });
            }
        });
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String[] args) {
        return Collections.emptyList();
    }
}
