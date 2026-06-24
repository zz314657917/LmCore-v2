package cc.mcstory.lmcore.command;

import cc.mcstory.lmcore.internal.DatabaseStatusFormatter;
import cc.mcstory.lmcore.internal.LmCoreStatusFormatter;
import cc.mcstory.lmcore.internal.compat.RuntimeCompatibilityStatus;
import org.bukkit.command.CommandSender;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

final class StatusCommand implements LmCoreSubCommand {
    private final LmCoreCommandContext context;

    StatusCommand(LmCoreCommandContext context) {
        this.context = context;
    }

    @Override
    public String name() {
        return "status";
    }

    @Override
    public void execute(CommandSender sender, String[] args) {
        List<LmCoreStatusFormatter.Section> sections = new ArrayList<LmCoreStatusFormatter.Section>();
        sections.add(LmCoreStatusFormatter.section(
                "服务器标识",
                "当前服唯一标识，用于跨服识别",
                Arrays.asList(
                        "当前服务器: " + context.serverIdentity().serverId() + " / " + context.serverIdentity().serverGroup() + " / " + context.serverIdentity().serverDisplayName(),
                        "详细状态: " + context.serverIdentity().statusMessage()
                )));
        sections.add(LmCoreStatusFormatter.section(
                "玩家目录",
                "在线玩家查询来源，本服或跨服桥接",
                Arrays.asList(
                        "状态结论: " + StatusConclusionFormatter.playerDirectoryConclusion(context.playerDirectory().statusMessage()),
                        "详细状态: " + context.playerDirectory().statusMessage())));
        sections.add(LmCoreStatusFormatter.section(
                "Redis 事件总线",
                "跨服发布/订阅基础服务",
                Arrays.asList(
                        "状态结论: " + StatusConclusionFormatter.redisConclusion(context.redis().enabled(), context.redis().operational(), context.redis().statusMessage()),
                        "详细状态: " + context.redis().statusMessage(),
                        "已注册 topic: " + (context.redis().topics().isEmpty() ? "-" : context.joinValues(context.redis().topics()))
                )));
        sections.add(LmCoreStatusFormatter.section(
                "玩家状态同步",
                "多服玩家状态会话、revision 与 flush 框架",
                context.playerStates().statusLines()));
        sections.add(LmCoreStatusFormatter.section(
                "玩家状态转服屏障",
                "Waterfall 转服前的 source prepare 与代理确认屏障",
                playerStateTransferBarrierLines()));
        sections.add(LmCoreStatusFormatter.section(
                "数据库",
                "默认库和按插件拆分的连接状态",
                DatabaseStatusFormatter.lines(context.databases())));
        sections.add(LmCoreStatusFormatter.section(
                "AI 服务",
                "AI 请求开关与模型配置",
                Arrays.asList("详细状态: " + context.ai().statusMessage())));
        sections.add(LmCoreStatusFormatter.section(
                "聊天捕获",
                "PlayerChat 与 Bukkit 聊天事件接入状态",
                Arrays.asList("详细状态: " + context.chat().statusMessage())));
        sections.add(LmCoreStatusFormatter.section(
                "PlayerCurrency",
                "第三方货币插件接入状态",
                Arrays.asList("详细状态: " + context.playerCurrency().statusMessage())));
        sections.add(LmCoreStatusFormatter.section(
                "Economy",
                "统一经济入口与可用提供者",
                Arrays.asList("详细状态: " + context.economy().statusMessage())));
        sections.add(LmCoreStatusFormatter.section(
                "Runtime",
                "只读表达式、规则判断与显式动作执行边界",
                Arrays.asList(
                        "表达式: " + context.expressions().statusMessage(),
                        "规则: " + context.rules().statusMessage(),
                        "动作: " + context.actions().statusMessage()
                )));
        sections.add(LmCoreStatusFormatter.section(
                "PlaceholderAPI",
                "占位符解析能力是否可用",
                Arrays.asList("详细状态: " + context.placeholders().statusMessage())));
        sections.add(LmCoreStatusFormatter.section(
                "运行兼容",
                "Java 运行时、插件字节码目标、Bukkit 模式与桥接就绪状态",
                RuntimeCompatibilityStatus.lines(
                        context.compat(),
                        context.serverIdentity().statusMessage(),
                        context.playerDirectory().statusMessage())));
        sections.add(LmCoreStatusFormatter.section(
                "日志清理",
                "服务端 logs 目录过期日志自动清理",
                logCleanupLines()));
        for (String line : LmCoreStatusFormatter.lines(sections)) {
            context.messages().send(sender, line);
        }
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String[] args) {
        return Collections.emptyList();
    }

    private List<String> playerStateTransferBarrierLines() {
        if (context.playerStateTransferBarrier() == null) {
            return Collections.singletonList("详细状态: unavailable");
        }
        return context.playerStateTransferBarrier().statusLines();
    }

    private List<String> logCleanupLines() {
        if (context.logCleanup() == null) {
            return Collections.singletonList("详细状态: unavailable");
        }
        return context.logCleanup().statusLines();
    }
}
