package cc.mcstory.lmcore.api;

public interface FormatService {
    String compactNumber(long number);

    String commaNumber(long number);

    String percent(double value);

    String duration(long milliseconds);

    String durationShort(long milliseconds);

    long parseDurationMillis(String input);

    int secondsToTicks(int seconds);

    int minutesToTicks(int minutes);

    int ticksToSeconds(long ticks);
}
