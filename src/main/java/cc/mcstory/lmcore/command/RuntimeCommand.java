package cc.mcstory.lmcore.command;

import cc.mcstory.lmcore.api.ActionRequest;
import cc.mcstory.lmcore.api.ActionResult;
import cc.mcstory.lmcore.api.ActionStep;
import cc.mcstory.lmcore.api.CostRequest;
import cc.mcstory.lmcore.api.CostStep;
import cc.mcstory.lmcore.api.CurrencyRef;
import cc.mcstory.lmcore.api.EconomyService;
import cc.mcstory.lmcore.api.ExecutionRequest;
import cc.mcstory.lmcore.api.ExecutionResult;
import cc.mcstory.lmcore.api.ExecutionStep;
import cc.mcstory.lmcore.api.ExpressionContext;
import cc.mcstory.lmcore.api.ExpressionResult;
import cc.mcstory.lmcore.api.RewardRequest;
import cc.mcstory.lmcore.api.RewardStep;
import cc.mcstory.lmcore.api.RuleRequest;
import cc.mcstory.lmcore.api.RuleResult;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

final class RuntimeCommand implements LmCoreSubCommand {
    private final LmCoreCommandContext context;

    RuntimeCommand(LmCoreCommandContext context) {
        this.context = context;
    }

    @Override
    public String name() {
        return "runtime";
    }

    @Override
    public void execute(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sendRuntimeHelp(sender);
            return;
        }
        if ("eval".equalsIgnoreCase(args[1])) {
            executeEval(sender, args);
            return;
        }
        if ("selftest".equalsIgnoreCase(args[1])) {
            executeSelftest(sender, args);
            return;
        }
        sendRuntimeHelp(sender);
    }

    private void executeEval(CommandSender sender, String[] args) {
        if (args.length < 4) {
            context.messages().sendPrefixed(sender, "&e用法: /lmcore runtime eval <玩家> <表达式>");
            return;
        }
        Player target = context.resolveOnlinePlayer(sender, args[2]);
        if (target == null) {
            context.messages().sendPrefixed(sender, "&c找不到在线玩家: " + args[2]);
            return;
        }
        String expression = context.joinArgs(args, 3);
        ExpressionContext expressionContext = ExpressionContext.builder()
                .player(target)
                .value("level", target.getLevel())
                .build();
        ExpressionResult result = context.expressions().evaluate(expressionContext, expression);
        if (!result.isSuccess()) {
            context.messages().sendPrefixed(sender, "&c表达式计算失败: " + result.getMessage());
            context.messages().send(sender, "&7- &foriginal=" + result.getOriginalInput());
            return;
        }
        context.messages().sendPrefixed(sender, "&a表达式计算完成。");
        context.messages().send(sender, "&7- &foriginal=" + result.getOriginalInput());
        context.messages().send(sender, "&7- &fvalue=" + result.getValue());
    }

    private void executeSelftest(CommandSender sender, String[] args) {
        if (args.length < 3) {
            context.messages().sendPrefixed(sender, "&e用法: /lmcore runtime selftest <玩家>");
            return;
        }
        Player target = context.resolveOnlinePlayer(sender, args[2]);
        if (target == null) {
            context.messages().sendPrefixed(sender, "&c找不到在线玩家: " + args[2]);
            return;
        }

        String traceId = "lmcore-runtime-selftest-" + System.currentTimeMillis();
        ExpressionContext runtimeContext = ExpressionContext.builder()
                .player(target)
                .value("level", target.getLevel())
                .value("selftest_amount", 1)
                .build();
        CurrencyRef currency = chooseSelftestCurrency(target);
        List<ActionStep> actionSteps = new ArrayList<ActionStep>();
        List<CostStep> costSteps = new ArrayList<CostStep>();
        List<RewardStep> rewardSteps = new ArrayList<RewardStep>();
        if (currency != null) {
            actionSteps.add(ActionStep.deposit(currency, "{formula:selftest_amount}"));
            rewardSteps.add(RewardStep.deposit(currency, "{formula:selftest_amount}"));
            if (canAfford(target, currency, 1.0D)) {
                costSteps.add(CostStep.withdraw(currency, "{formula:selftest_amount}"));
            }
        }

        ExpressionResult expression = context.expressions().evaluate(runtimeContext, "{formula:100+20}");
        RuleResult rule = context.rules().evaluate(runtimeContext, RuleRequest.expression("{formula:10*2}", "==", "20"));
        ActionResult action = context.actions().validate(
                runtimeContext,
                ActionRequest.of("LmCore", "runtime-selftest", traceId, actionSteps)
        );
        ActionResult cost = context.costs().validate(
                runtimeContext,
                CostRequest.of("LmCore", "runtime-selftest", traceId, costSteps)
        );
        ActionResult reward = context.rewards().validate(
                runtimeContext,
                RewardRequest.of("LmCore", "runtime-selftest", traceId, rewardSteps)
        );
        ExecutionRequest executionRequest = ExecutionRequest.of(
                "LmCore",
                "runtime-selftest",
                traceId,
                Collections.singletonList(ExecutionStep.message("LmCore runtime selftest {formula:6*7}"))
        );
        ExecutionResult executionValidate = context.execution().validate(runtimeContext, executionRequest);
        ExecutionResult executionExecute = executionValidate.isSuccess()
                ? context.execution().execute(runtimeContext, executionRequest)
                : null;
        ExecutionResult unsupported = context.execution().validate(
                runtimeContext,
                ExecutionRequest.of("LmCore", "runtime-selftest", traceId,
                        Collections.singletonList(ExecutionStep.parse("[console] say blocked")))
        );
        boolean unsupportedBlocked = unsupported != null
                && !unsupported.isSuccess()
                && unsupported.getMessage().contains("disabled");
        boolean passed = expression.isSuccess()
                && "120".equals(expression.getValue())
                && rule.isSuccess()
                && action.isSuccess()
                && cost.isSuccess()
                && reward.isSuccess()
                && executionValidate.isSuccess()
                && executionExecute != null
                && executionExecute.isSuccess()
                && unsupportedBlocked;

        context.messages().sendPrefixed(sender, passed ? "&aRuntime selftest PASS" : "&cRuntime selftest FAIL");
        context.messages().send(sender, "&7- &fplayer=" + target.getName());
        context.messages().send(sender, "&7- &ftraceId=" + traceId);
        context.messages().send(sender, "&7- &fexpression=" + expression.isSuccess() + ", value=" + expression.getValue());
        sendFailure(sender, "expression", expression.getMessage(), expression.isSuccess());
        context.messages().send(sender, "&7- &frule=" + rule.isSuccess() + ", value=" + rule.getValue());
        sendFailure(sender, "rule", rule.getMessage(), rule.isSuccess());
        context.messages().send(sender, "&7- &faction.validate=" + action.isSuccess()
                + ", steps=" + action.getStepResults().size()
                + ", mode=" + (actionSteps.isEmpty() ? "contract-only" : "economy-deposit")
                + ", currency=" + currencyKey(currency));
        sendFailure(sender, "action", action.getMessage(), action.isSuccess());
        context.messages().send(sender, "&7- &fcost.validate=" + cost.isSuccess()
                + ", steps=" + cost.getStepResults().size()
                + ", mode=" + (costSteps.isEmpty() ? "contract-only" : "economy-withdraw")
                + ", currency=" + currencyKey(currency));
        sendFailure(sender, "cost", cost.getMessage(), cost.isSuccess());
        context.messages().send(sender, "&7- &freward.validate=" + reward.isSuccess()
                + ", steps=" + reward.getStepResults().size()
                + ", mode=" + (rewardSteps.isEmpty() ? "contract-only" : "economy-deposit")
                + ", currency=" + currencyKey(currency));
        sendFailure(sender, "reward", reward.getMessage(), reward.isSuccess());
        context.messages().send(sender, "&7- &fexecution.validate=" + executionValidate.isSuccess()
                + ", steps=" + executionValidate.getStepResults().size());
        sendFailure(sender, "execution.validate", executionValidate.getMessage(), executionValidate.isSuccess());
        context.messages().send(sender, "&7- &fexecution.execute=" + (executionExecute != null && executionExecute.isSuccess())
                + ", side-effects=message-only");
        if (executionExecute != null) {
            sendFailure(sender, "execution.execute", executionExecute.getMessage(), executionExecute.isSuccess());
        }
        context.messages().send(sender, "&7- &funsupported-blocked=" + unsupportedBlocked
                + ", message=" + (unsupported == null ? "" : unsupported.getMessage()));
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String[] args) {
        if (args.length == 2) {
            return context.filter(Arrays.asList("eval", "selftest"), args[1]);
        }
        if (args.length == 3 && ("eval".equalsIgnoreCase(args[1]) || "selftest".equalsIgnoreCase(args[1]))) {
            return context.filter(context.onlinePlayerNames(), args[2]);
        }
        if (args.length == 4 && "eval".equalsIgnoreCase(args[1])) {
            return context.filter(Arrays.asList("{formula:100+level*20}", "{weight:100:10:20:10}", "{balance:vault}"), args[3]);
        }
        return Collections.emptyList();
    }

    private void sendRuntimeHelp(CommandSender sender) {
        context.messages().send(sender, "&bLmCore Runtime 命令:");
        context.messages().send(sender, "&7/lmcore runtime eval <玩家> {formula:100+level*20}");
        context.messages().send(sender, "&7/lmcore runtime eval <玩家> {weight:100:10:20:10}");
        context.messages().send(sender, "&7/lmcore runtime eval <玩家> {balance:vault}");
        context.messages().send(sender, "&7/lmcore runtime selftest <玩家>");
        context.messages().send(sender, "&8Runtime eval 只做只读计算；selftest 只执行一条安全 message 反馈。");
    }

    private CurrencyRef chooseSelftestCurrency(Player target) {
        EconomyService economy = context.economy();
        if (economy == null) {
            return null;
        }
        CurrencyRef[] candidates = new CurrencyRef[]{
                CurrencyRef.playerCurrency("money"),
                CurrencyRef.vault(),
                CurrencyRef.playerPoints()
        };
        for (CurrencyRef candidate : candidates) {
            try {
                if (economy.isAvailable(candidate)) {
                    return candidate;
                }
            } catch (RuntimeException ignored) {
            }
        }
        return null;
    }

    private boolean canAfford(Player target, CurrencyRef currency, double amount) {
        if (currency == null || context.economy() == null) {
            return false;
        }
        try {
            return context.economy().has(target, currency, amount);
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private String currencyKey(CurrencyRef currency) {
        return currency == null ? "none" : currency.key();
    }

    private void sendFailure(CommandSender sender, String label, String message, boolean success) {
        if (!success) {
            context.messages().send(sender, "&7- &f" + label + ".error=" + message);
        }
    }
}
