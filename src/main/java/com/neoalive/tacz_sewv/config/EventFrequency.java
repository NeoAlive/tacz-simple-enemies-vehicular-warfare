package com.neoalive.tacz_sewv.config;

/** The master event frequency dial as pure arithmetic, so the engines and the self check share it. */
public final class EventFrequency {

    /** Cooldown used when frequency is zero: events never come back. */
    private static final long OFF_TICKS = 24L * 3600L * 20L * 365L;

    private EventFrequency() {}

    /** Chance a crossed mark fires: the configured chance times the dial, capped at 1. */
    public static double triggerChance(double configured, double frequency) {
        if (frequency <= 0.0) return 0.0;
        return Math.min(1.0, Math.max(0.0, configured) * frequency);
    }

    /** Cooldown after an event: the configured length divided by the dial. */
    public static long cooldownTicks(long configured, double frequency) {
        if (frequency <= 0.0) return OFF_TICKS;
        return Math.max(0L, Math.round(configured / frequency));
    }
}
