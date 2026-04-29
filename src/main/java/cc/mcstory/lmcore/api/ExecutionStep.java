package cc.mcstory.lmcore.api;

import java.util.Locale;

public final class ExecutionStep {
    public enum Type {
        MESSAGE,
        BROADCAST,
        ACTION_BAR,
        ACTION_BAR_ALL,
        TITLE,
        TITLE_ALL,
        SOUND,
        CLOSE_INVENTORY,
        DELAY,
        UNSUPPORTED
    }

    private final Type type;
    private final String text;
    private final String title;
    private final String subtitle;
    private final int fadeInTicks;
    private final int stayTicks;
    private final int fadeOutTicks;
    private final String soundName;
    private final String volumeExpression;
    private final String pitchExpression;
    private final String unsupportedType;
    private final String originalInput;

    private ExecutionStep(Type type,
                          String text,
                          String title,
                          String subtitle,
                          int fadeInTicks,
                          int stayTicks,
                          int fadeOutTicks,
                          String soundName,
                          String volumeExpression,
                          String pitchExpression,
                          String unsupportedType,
                          String originalInput) {
        this.type = type == null ? Type.UNSUPPORTED : type;
        this.text = text == null ? "" : text;
        this.title = title == null ? "" : title;
        this.subtitle = subtitle == null ? "" : subtitle;
        this.fadeInTicks = Math.max(0, fadeInTicks);
        this.stayTicks = Math.max(0, stayTicks);
        this.fadeOutTicks = Math.max(0, fadeOutTicks);
        this.soundName = soundName == null ? "" : soundName;
        this.volumeExpression = volumeExpression == null ? "1.0" : volumeExpression;
        this.pitchExpression = pitchExpression == null ? "1.0" : pitchExpression;
        this.unsupportedType = unsupportedType == null ? "" : unsupportedType;
        this.originalInput = originalInput == null ? defaultOriginal(this.type, this.text, this.title, this.soundName, this.unsupportedType) : originalInput;
    }

    public static ExecutionStep message(String text) {
        return new ExecutionStep(Type.MESSAGE, text, "", "", 0, 0, 0, "", "", "", "", null);
    }

    public static ExecutionStep broadcast(String text) {
        return new ExecutionStep(Type.BROADCAST, text, "", "", 0, 0, 0, "", "", "", "", null);
    }

    public static ExecutionStep actionBar(String text) {
        return new ExecutionStep(Type.ACTION_BAR, text, "", "", 0, 0, 0, "", "", "", "", null);
    }

    public static ExecutionStep actionBarAll(String text) {
        return new ExecutionStep(Type.ACTION_BAR_ALL, text, "", "", 0, 0, 0, "", "", "", "", null);
    }

    public static ExecutionStep title(String title, String subtitle, int fadeInTicks, int stayTicks, int fadeOutTicks) {
        return new ExecutionStep(Type.TITLE, "", title, subtitle, fadeInTicks, stayTicks, fadeOutTicks, "", "", "", "", null);
    }

    public static ExecutionStep titleAll(String title, String subtitle, int fadeInTicks, int stayTicks, int fadeOutTicks) {
        return new ExecutionStep(Type.TITLE_ALL, "", title, subtitle, fadeInTicks, stayTicks, fadeOutTicks, "", "", "", "", null);
    }

    public static ExecutionStep sound(String soundName, String volumeExpression, String pitchExpression) {
        return new ExecutionStep(Type.SOUND, "", "", "", 0, 0, 0, soundName, volumeExpression, pitchExpression, "", null);
    }

    public static ExecutionStep closeInventory() {
        return new ExecutionStep(Type.CLOSE_INVENTORY, "", "", "", 0, 0, 0, "", "", "", "", null);
    }

    public static ExecutionStep delay(String millisExpression) {
        return new ExecutionStep(Type.DELAY, millisExpression, "", "", 0, 0, 0, "", "", "", "", null);
    }

    public static ExecutionStep unsupported(String type, String originalInput) {
        return new ExecutionStep(Type.UNSUPPORTED, "", "", "", 0, 0, 0, "", "", "", normalize(type), originalInput);
    }

    public static ExecutionStep parse(String input) {
        String original = input == null ? "" : input;
        String trimmed = original.trim();
        if (!trimmed.startsWith("[")) {
            throw new IllegalArgumentException("execution step must start with [type]");
        }
        int end = trimmed.indexOf(']');
        if (end <= 1) {
            throw new IllegalArgumentException("execution step type is empty");
        }
        String rawType = trimmed.substring(1, end).trim();
        String type = normalize(rawType);
        String body = trimmed.substring(end + 1).trim();
        if ("message".equals(type) || "msg".equals(type)) {
            return new ExecutionStep(Type.MESSAGE, body, "", "", 0, 0, 0, "", "", "", "", original);
        }
        if ("broadcast".equals(type) || "bc".equals(type) || "messageall".equals(type) || "msgall".equals(type)) {
            return new ExecutionStep(Type.BROADCAST, body, "", "", 0, 0, 0, "", "", "", "", original);
        }
        if ("action".equals(type) || "actionbar".equals(type)) {
            return new ExecutionStep(Type.ACTION_BAR, body, "", "", 0, 0, 0, "", "", "", "", original);
        }
        if ("actionall".equals(type) || "actionbarall".equals(type)) {
            return new ExecutionStep(Type.ACTION_BAR_ALL, body, "", "", 0, 0, 0, "", "", "", "", original);
        }
        if ("title".equals(type) || "titleall".equals(type)) {
            String[] parts = splitTitle(body);
            return new ExecutionStep(
                    "titleall".equals(type) ? Type.TITLE_ALL : Type.TITLE,
                    "",
                    part(parts, 0),
                    part(parts, 1),
                    parseInt(part(parts, 2), 10),
                    parseInt(part(parts, 3), 40),
                    parseInt(part(parts, 4), 10),
                    "",
                    "",
                    "",
                    "",
                    original
            );
        }
        if ("sound".equals(type)) {
            String[] parts = body.split(":", 3);
            return new ExecutionStep(
                    Type.SOUND,
                    "",
                    "",
                    "",
                    0,
                    0,
                    0,
                    part(parts, 0),
                    partOrDefault(parts, 1, "1.0"),
                    partOrDefault(parts, 2, "1.0"),
                    "",
                    original
            );
        }
        if ("close".equals(type)) {
            return new ExecutionStep(Type.CLOSE_INVENTORY, "", "", "", 0, 0, 0, "", "", "", "", original);
        }
        if ("delay".equals(type)) {
            return new ExecutionStep(Type.DELAY, body, "", "", 0, 0, 0, "", "", "", "", original);
        }
        return unsupported(type, original);
    }

    public Type getType() {
        return type;
    }

    public String getText() {
        return text;
    }

    public String getTitle() {
        return title;
    }

    public String getSubtitle() {
        return subtitle;
    }

    public int getFadeInTicks() {
        return fadeInTicks;
    }

    public int getStayTicks() {
        return stayTicks;
    }

    public int getFadeOutTicks() {
        return fadeOutTicks;
    }

    public String getSoundName() {
        return soundName;
    }

    public String getVolumeExpression() {
        return volumeExpression;
    }

    public String getPitchExpression() {
        return pitchExpression;
    }

    public String getDelayMillisExpression() {
        return text;
    }

    public String getUnsupportedType() {
        return unsupportedType;
    }

    public String originalInput() {
        return originalInput;
    }

    public String typeName() {
        if (type == Type.UNSUPPORTED) {
            return unsupportedType.length() == 0 ? "unsupported" : unsupportedType;
        }
        return type.name().toLowerCase(Locale.ENGLISH);
    }

    private static String[] splitTitle(String body) {
        String value = body == null ? "" : body;
        String[] parts = value.split("\\|", -1);
        return parts.length > 1 ? parts : value.split(";", -1);
    }

    private static String part(String[] parts, int index) {
        return parts == null || index < 0 || index >= parts.length ? "" : parts[index].trim();
    }

    private static String partOrDefault(String[] parts, int index, String fallback) {
        String value = part(parts, index);
        return value.length() == 0 ? fallback : value;
    }

    private static int parseInt(String value, int fallback) {
        if (value == null || value.trim().isEmpty()) {
            return fallback;
        }
        return Integer.parseInt(value.trim());
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ENGLISH).replace("-", "").replace("_", "");
    }

    private static String defaultOriginal(Type type, String text, String title, String soundName, String unsupportedType) {
        if (type == Type.MESSAGE || type == Type.BROADCAST || type == Type.ACTION_BAR || type == Type.ACTION_BAR_ALL || type == Type.DELAY) {
            return type.name() + ":" + (text == null ? "" : text);
        }
        if (type == Type.TITLE || type == Type.TITLE_ALL) {
            return type.name() + ":" + (title == null ? "" : title);
        }
        if (type == Type.SOUND) {
            return type.name() + ":" + (soundName == null ? "" : soundName);
        }
        if (type == Type.UNSUPPORTED) {
            return type.name() + ":" + (unsupportedType == null ? "" : unsupportedType);
        }
        return type.name();
    }
}
