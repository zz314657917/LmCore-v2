package cc.mcstory.lmcore.command;

import cc.mcstory.lmcore.api.AiResponse;

import java.util.ArrayList;
import java.util.List;

public final class AiTestResultFormatter {
    private static final int RAW_LIMIT = 240;

    private AiTestResultFormatter() {
    }

    public static List<String> lines(AiResponse response) {
        List<String> lines = new ArrayList<String>();
        if (response == null) {
            lines.add("&eAI 已响应，但结果对象为空。");
            return lines;
        }

        String model = safe(response.getModel(), "unknown");
        String content = trimToEmpty(response.getContent());
        if (!content.isEmpty()) {
            lines.add("&aAI 返回(&7model=" + model + "&a): &f" + content);
            return lines;
        }

        lines.add("&eAI 已响应，但正文为空。&7(model=" + model + ")");
        String raw = abbreviate(singleLine(response.getRawJson()), RAW_LIMIT);
        if (!raw.isEmpty()) {
            lines.add("&7- &f原始响应: " + raw);
        }
        return lines;
    }

    private static String singleLine(String value) {
        return trimToEmpty(value).replace('\r', ' ').replace('\n', ' ');
    }

    private static String abbreviate(String value, int maxLength) {
        if (value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, Math.max(0, maxLength - 3)) + "...";
    }

    private static String safe(String value, String fallback) {
        String normalized = trimToEmpty(value);
        return normalized.isEmpty() ? fallback : normalized;
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }
}
