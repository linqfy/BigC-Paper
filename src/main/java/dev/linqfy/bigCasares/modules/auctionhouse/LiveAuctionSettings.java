package dev.linqfy.bigCasares.modules.auctionhouse;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.time.Duration;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

/** Values read from the {@code live-auction} section of config.yml: the timing and the bid rules of {@code /subastas}. */
public record LiveAuctionSettings(
    Duration countdown,
    Duration lotDuration,
    Duration extendTo,
    Duration pause,
    int incrementPercent,
    long minIncrement,
    long maxBid,
    boolean blockNonPayers,
    List<LocalTime> schedule
) {
    public static final String SECTION = "live-auction";

    public LiveAuctionSettings {
        countdown = atLeast(countdown, Duration.ZERO, Duration.ofSeconds(30));
        lotDuration = atLeast(lotDuration, Duration.ofSeconds(10), Duration.ofSeconds(60));
        extendTo = atLeast(extendTo, Duration.ZERO, Duration.ofSeconds(15));
        if (extendTo.compareTo(lotDuration) > 0) extendTo = lotDuration;
        pause = atLeast(pause, Duration.ZERO, Duration.ofSeconds(5));
        incrementPercent = Math.clamp(incrementPercent, 0, 100);
        minIncrement = Math.max(1, minIncrement);
        maxBid = Math.max(1, maxBid);
        schedule = schedule == null ? List.of() : List.copyOf(schedule);
    }

    private static Duration atLeast(Duration value, Duration minimum, Duration fallback) {
        if (value == null || value.isNegative()) return fallback;
        return value.compareTo(minimum) < 0 ? minimum : value;
    }

    public static LiveAuctionSettings defaults() {
        return new LiveAuctionSettings(Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ofSeconds(15),
            Duration.ofSeconds(5), 5, 10, 1_000_000_000L, true, List.of());
    }

    public static LiveAuctionSettings load(FileConfiguration config, Logger logger) {
        LiveAuctionSettings defaults = defaults();
        ConfigurationSection section = config == null ? null : config.getConfigurationSection(SECTION);
        if (section == null) return defaults;
        List<LocalTime> times = new ArrayList<>();
        for (String time : section.getStringList("schedule")) {
            try {
                times.add(LocalTime.parse(time.strip()));
            } catch (DateTimeParseException invalid) {
                if (logger != null) logger.warning("[Subastas] Ignoring schedule time '" + time + "' (use HH:mm)");
            }
        }
        return new LiveAuctionSettings(
            Duration.ofSeconds(section.getLong("countdown-seconds", defaults.countdown().toSeconds())),
            Duration.ofSeconds(section.getLong("lot-seconds", defaults.lotDuration().toSeconds())),
            Duration.ofSeconds(section.getLong("extend-seconds", defaults.extendTo().toSeconds())),
            Duration.ofSeconds(section.getLong("pause-seconds", defaults.pause().toSeconds())),
            section.getInt("min-increment-percent", defaults.incrementPercent()),
            section.getLong("min-increment", defaults.minIncrement()),
            section.getLong("max-bid", defaults.maxBid()),
            section.getBoolean("block-non-payers", defaults.blockNonPayers()),
            times
        );
    }

    /** The least a new bid must add to {@code current}: the larger of the percentage (rounded up) and the minimum. */
    public long increment(long current) {
        long share;
        try {
            share = Math.addExact(Math.multiplyExact(Math.max(0, current), (long) incrementPercent), 99) / 100;
        } catch (ArithmeticException huge) {
            share = current / 100 * incrementPercent;
        }
        return Math.max(minIncrement, share);
    }
}
