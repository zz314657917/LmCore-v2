package cc.mcstory.lmcore.internal.runtime;

import cc.mcstory.lmcore.api.CompatService;
import cc.mcstory.lmcore.api.ExecutionRequest;
import cc.mcstory.lmcore.api.ExecutionResult;
import cc.mcstory.lmcore.api.ExecutionService;
import cc.mcstory.lmcore.api.ExecutionStep;
import cc.mcstory.lmcore.api.ExecutionStepResult;
import cc.mcstory.lmcore.api.ExpressionContext;
import cc.mcstory.lmcore.api.ExpressionResult;
import cc.mcstory.lmcore.api.ExpressionService;
import cc.mcstory.lmcore.api.MessageService;
import cc.mcstory.lmcore.api.SchedulerService;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class DefaultExecutionService implements ExecutionService {
    private static final long DEFAULT_MAX_DELAY_MILLIS = 600000L;

    private final ExpressionService expressions;
    private final MessageService messages;
    private final CompatService compat;
    private final OnlinePlayers onlinePlayers;
    private final SchedulerService scheduler;
    private final Plugin schedulerOwner;
    private final Logger logger;
    private volatile boolean enabled = true;
    private volatile long maxDelayMillis = DEFAULT_MAX_DELAY_MILLIS;

    public DefaultExecutionService(ExpressionService expressions,
                                   MessageService messages,
                                   CompatService compat) {
        this(expressions, messages, compat, new BukkitOnlinePlayers(), null, null, null);
    }

    public DefaultExecutionService(ExpressionService expressions,
                                   MessageService messages,
                                   CompatService compat,
                                   SchedulerService scheduler,
                                   Plugin schedulerOwner,
                                   Logger logger) {
        this(expressions, messages, compat, new BukkitOnlinePlayers(), scheduler, schedulerOwner, logger);
    }

    DefaultExecutionService(ExpressionService expressions,
                            MessageService messages,
                            CompatService compat,
                            OnlinePlayers onlinePlayers) {
        this(expressions, messages, compat, onlinePlayers, null, null, null);
    }

    DefaultExecutionService(ExpressionService expressions,
                            MessageService messages,
                            CompatService compat,
                            OnlinePlayers onlinePlayers,
                            SchedulerService scheduler,
                            Plugin schedulerOwner) {
        this(expressions, messages, compat, onlinePlayers, scheduler, schedulerOwner, null);
    }

    DefaultExecutionService(ExpressionService expressions,
                            MessageService messages,
                            CompatService compat,
                            OnlinePlayers onlinePlayers,
                            SchedulerService scheduler,
                            Plugin schedulerOwner,
                            Logger logger) {
        this.expressions = expressions;
        this.messages = messages;
        this.compat = compat;
        this.onlinePlayers = onlinePlayers == null ? new EmptyOnlinePlayers() : onlinePlayers;
        this.scheduler = scheduler;
        this.schedulerOwner = schedulerOwner;
        this.logger = logger;
    }

    public void configure(boolean enabled) {
        configure(enabled, maxDelayMillis);
    }

    public void configure(boolean enabled, long maxDelayMillis) {
        this.enabled = enabled;
        this.maxDelayMillis = maxDelayMillis > 0L ? maxDelayMillis : DEFAULT_MAX_DELAY_MILLIS;
    }

    @Override
    public ExecutionResult validate(ExpressionContext context, ExecutionRequest request) {
        return run(context, request, false);
    }

    @Override
    public ExecutionResult execute(ExpressionContext context, ExecutionRequest request) {
        ExecutionResult validation = validate(context, request);
        if (!validation.isSuccess()) {
            return validation;
        }
        return executeFrom(context == null ? ExpressionContext.empty() : context, request, 0);
    }

    @Override
    public String statusMessage() {
        return enabled
                ? "enabled, types=[message, broadcast, action_bar, action_bar_all, title, title_all, sound, close_inventory, delay], max-delay-ms=" + maxDelayMillis
                : "disabled by config";
    }

    private ExecutionResult run(ExpressionContext context, ExecutionRequest request, boolean execute) {
        ExpressionContext current = context == null ? ExpressionContext.empty() : context;
        if (!enabled) {
            return ExecutionResult.failure(request == null ? "" : request.originalInput(),
                    "execution runtime is disabled",
                    Collections.<ExecutionStepResult>emptyList());
        }
        if (request == null) {
            return ExecutionResult.failure("", "execution request is null", Collections.<ExecutionStepResult>emptyList());
        }
        if (request.getSource().trim().isEmpty() || request.getReason().trim().isEmpty() || request.getTraceId().trim().isEmpty()) {
            return ExecutionResult.failure(request.originalInput(),
                    "source, reason and traceId are required",
                    Collections.<ExecutionStepResult>emptyList());
        }
        List<ExecutionStepResult> steps = new ArrayList<ExecutionStepResult>();
        for (ExecutionStep step : request.getSteps()) {
            ExecutionStepResult result = execute ? executeStep(current, step) : validateStep(current, step);
            steps.add(result);
            if (!result.isSuccess()) {
                return ExecutionResult.failure(request.originalInput(), result.getMessage(), steps);
            }
        }
        return ExecutionResult.success(request.originalInput(), steps);
    }

    private ExecutionStepResult validateStep(ExpressionContext context, ExecutionStep step) {
        if (step == null) {
            return ExecutionStepResult.failure("", "", "execution step is null");
        }
        if (step.getType() == ExecutionStep.Type.UNSUPPORTED) {
            return ExecutionStepResult.failure(step.typeName(), step.originalInput(), "execution step is disabled: " + step.typeName());
        }
        if (step.getType() == ExecutionStep.Type.MESSAGE) {
            return validatePlayerText(context, step, step.getText());
        }
        if (step.getType() == ExecutionStep.Type.BROADCAST) {
            return validateText(context, step, step.getText());
        }
        if (step.getType() == ExecutionStep.Type.ACTION_BAR) {
            if (compat == null) {
                return ExecutionStepResult.failure(step.typeName(), step.originalInput(), "compat service is not available");
            }
            return validatePlayerText(context, step, step.getText());
        }
        if (step.getType() == ExecutionStep.Type.ACTION_BAR_ALL) {
            if (compat == null) {
                return ExecutionStepResult.failure(step.typeName(), step.originalInput(), "compat service is not available");
            }
            return validateText(context, step, step.getText());
        }
        if (step.getType() == ExecutionStep.Type.TITLE) {
            if (compat == null) {
                return ExecutionStepResult.failure(step.typeName(), step.originalInput(), "compat service is not available");
            }
            if (context.getPlayer() == null) {
                return ExecutionStepResult.failure(step.typeName(), step.originalInput(), "player is required");
            }
            RenderedTitle title = renderTitle(context, step);
            return title.success
                    ? ExecutionStepResult.success(step.typeName(), step.originalInput(), title.value())
                    : ExecutionStepResult.failure(step.typeName(), step.originalInput(), title.message);
        }
        if (step.getType() == ExecutionStep.Type.TITLE_ALL) {
            if (compat == null) {
                return ExecutionStepResult.failure(step.typeName(), step.originalInput(), "compat service is not available");
            }
            RenderedTitle title = renderTitle(context, step);
            return title.success
                    ? ExecutionStepResult.success(step.typeName(), step.originalInput(), title.value())
                    : ExecutionStepResult.failure(step.typeName(), step.originalInput(), title.message);
        }
        if (step.getType() == ExecutionStep.Type.SOUND) {
            if (context.getPlayer() == null) {
                return ExecutionStepResult.failure(step.typeName(), step.originalInput(), "player is required");
            }
            RenderedSound sound = renderSound(context, step);
            return sound.success
                    ? ExecutionStepResult.success(step.typeName(), step.originalInput(), sound.value())
                    : ExecutionStepResult.failure(step.typeName(), step.originalInput(), sound.message);
        }
        if (step.getType() == ExecutionStep.Type.CLOSE_INVENTORY) {
            return context.getPlayer() == null
                    ? ExecutionStepResult.failure(step.typeName(), step.originalInput(), "player is required")
                    : ExecutionStepResult.success(step.typeName(), step.originalInput(), "close_inventory");
        }
        if (step.getType() == ExecutionStep.Type.DELAY) {
            if (scheduler == null) {
                return ExecutionStepResult.failure(step.typeName(), step.originalInput(), "scheduler service is not available");
            }
            RenderedDelay delay = renderDelay(context, step);
            return delay.success
                    ? ExecutionStepResult.success(step.typeName(), step.originalInput(), delay.validateValue())
                    : ExecutionStepResult.failure(step.typeName(), step.originalInput(), delay.message);
        }
        return ExecutionStepResult.failure(step.typeName(), step.originalInput(), "unknown execution step");
    }

    private ExecutionResult executeFrom(ExpressionContext context, final ExecutionRequest request, int startIndex) {
        final ExpressionContext current = context == null ? ExpressionContext.empty() : context;
        List<ExecutionStepResult> steps = new ArrayList<ExecutionStepResult>();
        List<ExecutionStep> requestSteps = request.getSteps();
        for (int i = Math.max(0, startIndex); i < requestSteps.size(); i++) {
            ExecutionStep step = requestSteps.get(i);
            if (step != null && step.getType() == ExecutionStep.Type.DELAY) {
                ExecutionStepResult result = scheduleContinuation(current, request, step, i + 1);
                steps.add(result);
                if (!result.isSuccess()) {
                    return ExecutionResult.failure(request.originalInput(), result.getMessage(), steps);
                }
                return ExecutionResult.success(request.originalInput(), steps);
            }
            ExecutionStepResult result = executeStep(current, step);
            steps.add(result);
            if (!result.isSuccess()) {
                return ExecutionResult.failure(request.originalInput(), result.getMessage(), steps);
            }
        }
        return ExecutionResult.success(request.originalInput(), steps);
    }

    private ExecutionStepResult scheduleContinuation(final ExpressionContext context,
                                                     final ExecutionRequest request,
                                                     ExecutionStep step,
                                                     final int nextIndex) {
        RenderedDelay delay = renderDelay(context, step);
        if (!delay.success) {
            return ExecutionStepResult.failure(step.typeName(), step.originalInput(), delay.message);
        }
        try {
            scheduler.runLater(schedulerOwner, new Runnable() {
                @Override
                public void run() {
                    try {
                        ExecutionResult result = executeFrom(context, request, nextIndex);
                        if (!result.isSuccess()) {
                            logDelayedFailure(request, result.getMessage());
                        }
                    } catch (Throwable throwable) {
                        logDelayedFailure(request, throwable);
                    }
                }
            }, delay.ticks);
        } catch (Throwable throwable) {
            logDelayedFailure(request, throwable);
            return ExecutionStepResult.failure(step.typeName(), step.originalInput(), "delay scheduling failed: " + rootMessage(throwable));
        }
        return ExecutionStepResult.success(step.typeName(), step.originalInput(), delay.scheduledValue());
    }

    private ExecutionStepResult executeStep(ExpressionContext context, ExecutionStep step) {
        ExecutionStepResult validation = validateStep(context, step);
        if (!validation.isSuccess()) {
            return validation;
        }
        Player player = context.getPlayer();
        if (step.getType() == ExecutionStep.Type.MESSAGE) {
            messages.send(player, validation.getValue());
            return validation;
        }
        if (step.getType() == ExecutionStep.Type.BROADCAST) {
            for (Player online : onlinePlayers.onlinePlayers()) {
                messages.send(online, validation.getValue());
            }
            return validation;
        }
        if (step.getType() == ExecutionStep.Type.ACTION_BAR) {
            compat.sendActionBar(player, validation.getValue());
            return validation;
        }
        if (step.getType() == ExecutionStep.Type.ACTION_BAR_ALL) {
            for (Player online : onlinePlayers.onlinePlayers()) {
                compat.sendActionBar(online, validation.getValue());
            }
            return validation;
        }
        if (step.getType() == ExecutionStep.Type.TITLE) {
            RenderedTitle title = renderTitle(context, step);
            compat.sendTitle(player, title.title, title.subtitle, step.getFadeInTicks(), step.getStayTicks(), step.getFadeOutTicks());
            return validation;
        }
        if (step.getType() == ExecutionStep.Type.TITLE_ALL) {
            RenderedTitle title = renderTitle(context, step);
            for (Player online : onlinePlayers.onlinePlayers()) {
                compat.sendTitle(online, title.title, title.subtitle, step.getFadeInTicks(), step.getStayTicks(), step.getFadeOutTicks());
            }
            return validation;
        }
        if (step.getType() == ExecutionStep.Type.SOUND) {
            RenderedSound sound = renderSound(context, step);
            player.playSound(player.getLocation(), sound.sound, (float) sound.volume, (float) sound.pitch);
            return validation;
        }
        if (step.getType() == ExecutionStep.Type.CLOSE_INVENTORY) {
            player.closeInventory();
            return validation;
        }
        if (step.getType() == ExecutionStep.Type.DELAY) {
            return validation;
        }
        return ExecutionStepResult.failure(step.typeName(), step.originalInput(), "unknown execution step");
    }

    private ExecutionStepResult validatePlayerText(ExpressionContext context, ExecutionStep step, String text) {
        if (context.getPlayer() == null) {
            return ExecutionStepResult.failure(step.typeName(), step.originalInput(), "player is required");
        }
        return validateText(context, step, text);
    }

    private ExecutionStepResult validateText(ExpressionContext context, ExecutionStep step, String text) {
        if (messages == null) {
            return ExecutionStepResult.failure(step.typeName(), step.originalInput(), "message service is not available");
        }
        ExpressionResult rendered = render(context, text);
        if (!rendered.isSuccess()) {
            return ExecutionStepResult.failure(step.typeName(), step.originalInput(), rendered.getMessage());
        }
        if (rendered.getValue().trim().isEmpty()) {
            return ExecutionStepResult.failure(step.typeName(), step.originalInput(), "text is empty");
        }
        return ExecutionStepResult.success(step.typeName(), step.originalInput(), rendered.getValue());
    }

    private RenderedTitle renderTitle(ExpressionContext context, ExecutionStep step) {
        ExpressionResult title = render(context, step.getTitle());
        if (!title.isSuccess()) {
            return RenderedTitle.failure(title.getMessage());
        }
        ExpressionResult subtitle = render(context, step.getSubtitle());
        if (!subtitle.isSuccess()) {
            return RenderedTitle.failure(subtitle.getMessage());
        }
        if (title.getValue().trim().isEmpty() && subtitle.getValue().trim().isEmpty()) {
            return RenderedTitle.failure("title is empty");
        }
        return RenderedTitle.success(title.getValue(), subtitle.getValue());
    }

    private RenderedSound renderSound(ExpressionContext context, ExecutionStep step) {
        String soundName = step.getSoundName() == null ? "" : step.getSoundName().trim();
        if (soundName.isEmpty()) {
            return RenderedSound.failure("sound is empty");
        }
        Sound sound;
        try {
            sound = Sound.valueOf(soundName.toUpperCase(Locale.ENGLISH));
        } catch (IllegalArgumentException exception) {
            return RenderedSound.failure("unknown sound: " + soundName);
        }
        ExpressionResult volumeResult = render(context, step.getVolumeExpression());
        if (!volumeResult.isSuccess()) {
            return RenderedSound.failure(volumeResult.getMessage());
        }
        ExpressionResult pitchResult = render(context, step.getPitchExpression());
        if (!pitchResult.isSuccess()) {
            return RenderedSound.failure(pitchResult.getMessage());
        }
        double volume;
        double pitch;
        try {
            volume = parsePositive(volumeResult.getValue(), "volume");
            pitch = parsePositive(pitchResult.getValue(), "pitch");
        } catch (IllegalArgumentException exception) {
            return RenderedSound.failure(exception.getMessage());
        }
        return RenderedSound.success(sound, volume, pitch);
    }

    private RenderedDelay renderDelay(ExpressionContext context, ExecutionStep step) {
        ExpressionResult delayResult = render(context, step.getDelayMillisExpression());
        if (!delayResult.isSuccess()) {
            return RenderedDelay.failure(delayResult.getMessage());
        }
        String value = delayResult.getValue() == null ? "" : delayResult.getValue().trim();
        if (value.isEmpty()) {
            return RenderedDelay.failure("delay is empty");
        }
        double parsed;
        try {
            parsed = Double.parseDouble(value);
        } catch (Exception exception) {
            return RenderedDelay.failure("delay is not numeric: " + value);
        }
        if (Double.isNaN(parsed) || Double.isInfinite(parsed) || parsed <= 0.0D) {
            return RenderedDelay.failure("delay must be positive");
        }
        if (parsed > maxDelayMillis) {
            return RenderedDelay.failure("delay exceeds max: " + maxDelayMillis + "ms");
        }
        long millis = Math.max(1L, (long) Math.ceil(parsed));
        long ticks = Math.max(1L, (long) Math.ceil(millis / 50.0D));
        return RenderedDelay.success(millis, ticks);
    }

    private ExpressionResult render(ExpressionContext context, String text) {
        if (expressions == null) {
            return ExpressionResult.success(text, text);
        }
        return expressions.render(context, text);
    }

    private double parsePositive(String value, String label) {
        double parsed;
        try {
            parsed = Double.parseDouble(value.trim());
        } catch (Exception exception) {
            throw new IllegalArgumentException(label + " is not numeric: " + value);
        }
        if (parsed <= 0.0D) {
            throw new IllegalArgumentException(label + " must be positive");
        }
        return parsed;
    }

    private void logDelayedFailure(ExecutionRequest request, String message) {
        if (logger != null) {
            logger.warning("Delayed execution failed: source=" + request.getSource()
                    + ", reason=" + request.getReason()
                    + ", traceId=" + request.getTraceId()
                    + ", message=" + message);
        }
    }

    private void logDelayedFailure(ExecutionRequest request, Throwable throwable) {
        if (logger != null) {
            logger.log(Level.WARNING,
                    "Delayed execution failed: source=" + request.getSource()
                            + ", reason=" + request.getReason()
                            + ", traceId=" + request.getTraceId(),
                    throwable);
        }
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current != null && current.getCause() != null) {
            current = current.getCause();
        }
        if (current == null) {
            return "unknown";
        }
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }

    interface OnlinePlayers {
        Iterable<? extends Player> onlinePlayers();
    }

    private static final class BukkitOnlinePlayers implements OnlinePlayers {
        @Override
        public Iterable<? extends Player> onlinePlayers() {
            return Bukkit.getOnlinePlayers();
        }
    }

    private static final class EmptyOnlinePlayers implements OnlinePlayers {
        @Override
        public Iterable<? extends Player> onlinePlayers() {
            return Collections.<Player>emptyList();
        }
    }

    private static final class RenderedTitle {
        private final boolean success;
        private final String title;
        private final String subtitle;
        private final String message;

        private RenderedTitle(boolean success, String title, String subtitle, String message) {
            this.success = success;
            this.title = title == null ? "" : title;
            this.subtitle = subtitle == null ? "" : subtitle;
            this.message = message == null ? "" : message;
        }

        private static RenderedTitle success(String title, String subtitle) {
            return new RenderedTitle(true, title, subtitle, "ok");
        }

        private static RenderedTitle failure(String message) {
            return new RenderedTitle(false, "", "", message);
        }

        private String value() {
            return title + "|" + subtitle;
        }
    }

    private static final class RenderedSound {
        private final boolean success;
        private final Sound sound;
        private final double volume;
        private final double pitch;
        private final String message;

        private RenderedSound(boolean success, Sound sound, double volume, double pitch, String message) {
            this.success = success;
            this.sound = sound;
            this.volume = volume;
            this.pitch = pitch;
            this.message = message == null ? "" : message;
        }

        private static RenderedSound success(Sound sound, double volume, double pitch) {
            return new RenderedSound(true, sound, volume, pitch, "ok");
        }

        private static RenderedSound failure(String message) {
            return new RenderedSound(false, null, 0.0D, 0.0D, message);
        }

        private String value() {
            return sound.name() + ":" + volume + ":" + pitch;
        }
    }

    private static final class RenderedDelay {
        private final boolean success;
        private final long millis;
        private final long ticks;
        private final String message;

        private RenderedDelay(boolean success, long millis, long ticks, String message) {
            this.success = success;
            this.millis = Math.max(0L, millis);
            this.ticks = Math.max(0L, ticks);
            this.message = message == null ? "" : message;
        }

        private static RenderedDelay success(long millis, long ticks) {
            return new RenderedDelay(true, millis, ticks, "ok");
        }

        private static RenderedDelay failure(String message) {
            return new RenderedDelay(false, 0L, 0L, message);
        }

        private String validateValue() {
            return "delay:" + millis + "ms/" + ticks + "t";
        }

        private String scheduledValue() {
            return "scheduled:" + millis + "ms/" + ticks + "t";
        }
    }
}
