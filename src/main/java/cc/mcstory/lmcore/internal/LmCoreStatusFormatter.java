package cc.mcstory.lmcore.internal;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class LmCoreStatusFormatter {
    private LmCoreStatusFormatter() {
    }

    public static Section section(String title, String description, List<String> detailLines) {
        return new Section(title, description, detailLines);
    }

    public static List<String> lines(List<Section> sections) {
        List<String> lines = new ArrayList<String>();
        lines.add("&bLmCore &7状态总览");
        lines.add("&8以下详细状态保留原始键名，便于直接对照配置和排错。");
        if (sections == null) {
            return lines;
        }
        for (Section section : sections) {
            if (section == null || isBlank(section.title)) {
                continue;
            }
            lines.add("&8- &b" + section.title + " &7" + safe(section.description));
            for (String detailLine : section.detailLines) {
                if (!isBlank(detailLine)) {
                    lines.add(formatDetail(detailLine));
                }
            }
        }
        return lines;
    }

    private static String formatDetail(String detailLine) {
        int split = detailLine.indexOf(": ");
        if (split < 0) {
            return "&7  &f" + detailLine;
        }
        String label = detailLine.substring(0, split);
        String value = detailLine.substring(split + 2);
        return "&7  " + label + ": &f" + value;
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    public static final class Section {
        private final String title;
        private final String description;
        private final List<String> detailLines;

        private Section(String title, String description, List<String> detailLines) {
            this.title = title == null ? "" : title;
            this.description = description == null ? "" : description;
            this.detailLines = detailLines == null
                    ? Collections.<String>emptyList()
                    : new ArrayList<String>(detailLines);
        }
    }
}
