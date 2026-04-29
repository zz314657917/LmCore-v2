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
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class DefaultExecutionService implements ExecutionService {
    private final ExpressionService expressions;
    private final MessageService messages;
    private final CompatService compat;
    private final OnlinePlayers onlinePlayers;
    private volatile boolean enabled = true;

    public DefaultExecutionService(ExpressionService expressions,
                                   MessageService messages,
                                   CompatService compat) {
        this(expressions, messages, compat, new BukkitOnlinePlayers());
    }

    DefaultExecutionService(ExpressionService expressions,
                            MessageService messages,
                            CompatService compat,
                            OnlinePlayers onlinePlayers) {
        this.expressions = expressions;
        this.messages = messages;
        this.compat = compat;
        this.onlinePlayers = onlinePlayers == null ? new EmptyOnlinePlayers() : onlinePlayers;
    }

    public void configure(boolean enabled) {
        this.enabled = enabled;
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
        return run(context, request, true);
    }

    @Override
    public String statusMessage() {
        return enabled
                ? "enabled, types=[message, broadcast, action_bar, action_bar_all, title, title_all, sound, close_inventory]"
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
        return ExecutionStepResult.failure(step.typeName(), step.originalInput(), "unknown execution step");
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
}
