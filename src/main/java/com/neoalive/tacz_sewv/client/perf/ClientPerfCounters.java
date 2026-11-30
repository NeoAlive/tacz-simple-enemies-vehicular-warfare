package com.neoalive.tacz_sewv.client.perf;

/**
 * Plain counters for the client render perf hooks, read by {@code /sewvc perf}. Client thread
 * only; a lost increment is harmless.
 */
public final class ClientPerfCounters {

    public static long unitsOccluded;
    public static long hullsOccluded;
    public static long unseenMoveSkips;
    public static long writerCubes;
    public static long fallbackCubes;
    public static long fastBones;

    private static long lastResetNanos = System.nanoTime();

    private ClientPerfCounters() {}

    /** One line of per-second rates since the previous call, then resets. */
    public static String drain() {
        long now = System.nanoTime();
        double seconds = Math.max(0.001, (now - lastResetNanos) / 1.0E9);
        String line = String.format(
                "over %.1fs, per s: unitsOccluded=%.0f hullsOccluded=%.0f unseenMoveSkips=%.0f "
                        + "writerCubes=%.0f fallbackCubes=%.0f fastBones=%.0f",
                seconds, unitsOccluded / seconds, hullsOccluded / seconds, unseenMoveSkips / seconds,
                writerCubes / seconds, fallbackCubes / seconds, fastBones / seconds);
        unitsOccluded = 0;
        hullsOccluded = 0;
        unseenMoveSkips = 0;
        writerCubes = 0;
        fallbackCubes = 0;
        fastBones = 0;
        lastResetNanos = now;
        return line;
    }
}
