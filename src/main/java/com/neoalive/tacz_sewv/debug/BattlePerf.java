package com.neoalive.tacz_sewv.debug;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

/**
 * Infantry path cost by caller, and how well a battle plays, between {@code /sewv debug perf start} and the next
 * {@code /sewv debug perf}. Everything here is off outside a recording except one field read.
 */
public final class BattlePerf {

    private static final int SAMPLE_TICKS = 100;
    /** Moved less than this in one sample while holding a path: stuck. */
    private static final double STUCK_BLOCKS = 0.5;
    private static final StackWalker STACK = StackWalker.getInstance();

    private static volatile boolean recording;
    private static long ticks;
    private static long tickStart;

    private static final Samples TICK_MS = new Samples();
    private static final Samples MARCH_LAG = new Samples();
    private static final Samples FIRST_SHOT = new Samples();

    /** caller -> {searches, nanos, failed, partial, nodes in the result}. */
    private static final Map<String, long[]> PATHS = new TreeMap<>();
    /** Requests that ended without a search of their own, by how. */
    private static final Map<String, Long> ANSWERS = new TreeMap<>();
    private static long probeNanos;

    private static final Map<Integer, Long> TARGET_SINCE = new HashMap<>();
    private static final Map<Integer, double[]> LAST_POS = new HashMap<>();
    private static long shots;
    private static long footSamples;
    private static long hullSamples;
    private static double footMoved;
    private static double hullMoved;
    private static long pathing;
    private static long stuck;

    private BattlePerf() {}

    public static boolean recording() {
        return recording;
    }

    public static void start() {
        clear();
        PathingPerf.snapshotAndReset();
        recording = true;
    }

    public static void search(Mob mob, @Nullable Path path, long nanos) {
        if (!recording || !(mob instanceof AbstractUnit)) return;
        long[] row = PATHS.computeIfAbsent(caller(), k -> new long[5]);
        row[0]++;
        row[1] += nanos;
        if (path == null) {
            row[2]++;
            return;
        }
        if (!path.canReach()) row[3]++;
        row[4] += path.getNodeCount();
    }

    /** A request answered by {@code how}; "moved" ones still search, for a better target. */
    public static void answered(Mob mob, String how) {
        if (recording && mob instanceof AbstractUnit) ANSWERS.merge(how, 1L, Long::sum);
    }

    public static void probed(long nanos) {
        probeNanos += nanos;
    }

    public static void marchLag(double lag) {
        if (recording) MARCH_LAG.add(Math.abs(lag));
    }

    public static void targetAcquired(int unitId, long now) {
        if (recording) TARGET_SINCE.putIfAbsent(unitId, now);
    }

    public static void fired(int unitId, long now) {
        if (!recording) return;
        shots++;
        Long since = TARGET_SINCE.remove(unitId);
        if (since != null) FIRST_SHOT.add(now - since);
    }

    /** The goal that asked, or {@code recompute} for vanilla's own refresh after a block change. */
    private static String caller() {
        return STACK.walk(frames -> frames
                .map(f -> f.getMethodName().contains("recomputePath") || f.getMethodName().equals("m_26569_")
                        ? "recompute" : named(f.getClassName()))
                .filter(n -> n != null).findFirst().orElse("other"));
    }

    @Nullable
    private static String named(String cls) {
        if (cls.contains(".navigation.") || cls.endsWith("BattlePerf")) return null;
        return cls.substring(cls.lastIndexOf('.') + 1);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onTickStart(TickEvent.ServerTickEvent event) {
        if (recording && event.phase == TickEvent.Phase.START) tickStart = System.nanoTime();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onTickEnd(TickEvent.ServerTickEvent event) {
        if (!recording || event.phase != TickEvent.Phase.END || tickStart == 0L) return;
        TICK_MS.add((System.nanoTime() - tickStart) / 1.0e6);
        if (++ticks % SAMPLE_TICKS == 0) {
            for (ServerLevel level : event.getServer().getAllLevels()) sample(level);
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        clear();
    }

    private static void sample(ServerLevel level) {
        for (Entity e : level.getAllEntities()) {
            boolean hull = e instanceof VehicleEntity v && !v.getPassengers().isEmpty();
            if (!hull && (!(e instanceof AbstractUnit) || e.isPassenger())) continue;
            double[] was = LAST_POS.put(e.getId(), new double[] {e.getX(), e.getZ()});
            if (was == null) continue;
            double moved = Math.hypot(e.getX() - was[0], e.getZ() - was[1]);
            if (hull) {
                hullSamples++;
                hullMoved += moved;
                continue;
            }
            footSamples++;
            footMoved += moved;
            if (((AbstractUnit) e).getNavigation().isDone()) continue;
            pathing++;
            if (moved < STUCK_BLOCKS) stuck++;
        }
    }

    public static String report() {
        if (!recording) return "battle: not recording, use /sewv debug perf start";
        double minutes = Math.max(1, ticks) / 1200.0;
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("battle ticks=%d mspt mean=%.1f p50=%.1f p95=%.1f", ticks, TICK_MS.mean(),
                TICK_MS.at(0.5), TICK_MS.at(0.95)));
        long searches = 0;
        long nanos = 0;
        for (long[] r : PATHS.values()) {
            searches += r[0];
            nanos += r[1];
        }
        sb.append(String.format("%ninfantry searches=%d %.3fms/tick probes %.3fms/tick answers=%s", searches,
                nanos / 1.0e6 / Math.max(1, ticks), probeNanos / 1.0e6 / Math.max(1, ticks), ANSWERS));
        PATHS.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue()[1], a.getValue()[1])).limit(14)
                .forEach(en -> {
                    long[] r = en.getValue();
                    sb.append(String.format("%n  %s n=%d avg=%.3fms %.3fms/tick failed=%d partial=%d nodes=%d",
                            en.getKey(), r[0], r[1] / 1.0e6 / r[0], r[1] / 1.0e6 / Math.max(1, ticks), r[2], r[3],
                            r[4] / r[0]));
                });
        sb.append(String.format("%nquality marchLag p50=%.2f p95=%.2f (%d) | firstShot p50=%.0ft p95=%.0ft (%d)"
                        + " | shots/min=%.0f | foot=%.1f hull=%.1f blocks/min | stuck=%d/%d pathing",
                MARCH_LAG.at(0.5), MARCH_LAG.at(0.95), MARCH_LAG.n, FIRST_SHOT.at(0.5), FIRST_SHOT.at(0.95),
                FIRST_SHOT.n, shots / minutes, perMinute(footMoved, footSamples), perMinute(hullMoved, hullSamples),
                stuck, pathing));
        return sb.toString();
    }

    private static double perMinute(double moved, long samples) {
        return samples == 0 ? 0.0 : moved / samples * (1200.0 / SAMPLE_TICKS);
    }

    private static void clear() {
        recording = false;
        ticks = 0;
        tickStart = 0;
        TICK_MS.n = 0;
        MARCH_LAG.n = 0;
        FIRST_SHOT.n = 0;
        PATHS.clear();
        ANSWERS.clear();
        probeNanos = 0;
        TARGET_SINCE.clear();
        LAST_POS.clear();
        shots = 0;
        footSamples = hullSamples = pathing = stuck = 0;
        footMoved = hullMoved = 0;
    }

    /** The last {@code CAP} values, enough for a percentile. */
    private static final class Samples {
        private static final int CAP = 16384;
        private final double[] v = new double[CAP];
        private int n;

        void add(double x) {
            v[n++ % CAP] = x;
        }

        double mean() {
            return n == 0 ? 0.0 : Arrays.stream(v, 0, Math.min(n, CAP)).average().orElse(0.0);
        }

        double at(double q) {
            int len = Math.min(n, CAP);
            if (len == 0) return 0.0;
            double[] s = Arrays.copyOf(v, len);
            Arrays.sort(s);
            return s[(int) Math.min(len - 1, q * len)];
        }
    }
}
