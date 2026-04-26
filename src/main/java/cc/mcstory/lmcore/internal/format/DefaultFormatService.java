package cc.mcstory.lmcore.internal.format;

import cc.mcstory.lmcore.api.FormatService;

import java.util.Locale;
import java.util.concurrent.TimeUnit;

public final class DefaultFormatService implements FormatService {
    @Override
    public String compactNumber(long number) {
        long abs = Math.abs(number);
        if (abs >= 1000000000L) {
            return String.format(Locale.US, "%.1fB", number / 1000000000.0D);
        }
        if (abs >= 1000000L) {
            return String.format(Locale.US, "%.1fM", number / 1000000.0D);
        }
        if (abs >= 1000L) {
            return String.format(Locale.US, "%.1fK", number / 1000.0D);
        }
        return String.valueOf(number);
    }

    @Override
    public String commaNumber(long number) {
        return String.format(Locale.US, "%,d", number);
    }

    @Override
    public String percent(double value) {
        return String.format(Locale.US, "%.1f%%", value * 100.0D);
    }

    @Override
    public String duration(long milliseconds) {
        long safe = Math.max(0L, milliseconds);
        long hours = TimeUnit.MILLISECONDS.toHours(safe);
        long minutes = TimeUnit.MILLISECONDS.toMinutes(safe) % 60L;
        long seconds = TimeUnit.MILLISECONDS.toSeconds(safe) % 60L;
        if (hours > 0L) {
            return hours + "小时" + minutes + "分" + seconds + "秒";
        }
        if (minutes > 0L) {
            return minutes + "分" + seconds + "秒";
        }
        return seconds + "秒";
    }

    @Override
    public String durationShort(long milliseconds) {
        long safe = Math.max(0L, milliseconds);
        long hours = TimeUnit.MILLISECONDS.toHours(safe);
        long minutes = TimeUnit.MILLISECONDS.toMinutes(safe) % 60L;
        long seconds = TimeUnit.MILLISECONDS.toSeconds(safe) % 60L;
        if (hours > 0L) {
            return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(Locale.US, "%02d:%02d", minutes, seconds);
    }

    @Override
    public long parseDurationMillis(String input) {
        if (input == null || input.trim().isEmpty()) {
            return 0L;
        }
        long total = 0L;
        StringBuilder number = new StringBuilder();
        String lower = input.trim().toLowerCase(Locale.US);
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (Character.isDigit(c)) {
                number.append(c);
                continue;
            }
            if (number.length() == 0) {
                continue;
            }
            long value = Long.parseLong(number.toString());
            number.setLength(0);
            if (c == 'd') {
                total += TimeUnit.DAYS.toMillis(value);
            } else if (c == 'h') {
                total += TimeUnit.HOURS.toMillis(value);
            } else if (c == 'm') {
                total += TimeUnit.MINUTES.toMillis(value);
            } else if (c == 's') {
                total += TimeUnit.SECONDS.toMillis(value);
            }
        }
        if (number.length() > 0) {
            total += TimeUnit.SECONDS.toMillis(Long.parseLong(number.toString()));
        }
        return total;
    }

    @Override
    public int secondsToTicks(int seconds) {
        return seconds * 20;
    }

    @Override
    public int minutesToTicks(int minutes) {
        return minutes * 60 * 20;
    }

    @Override
    public int ticksToSeconds(long ticks) {
        return (int) (ticks / 20L);
    }
}
