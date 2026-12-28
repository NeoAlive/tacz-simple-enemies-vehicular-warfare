package com.neoalive.tacz_sewv.debug;

/**
 * Running totals for ground path + whisker cost, and for the other per-tick hot paths the perf
 * heuristics trade against. Written from server-thread ticks, read (and reset) by
 * {@code /sewv debug perf}. Observe-only.
 */
public final class PathingPerf {

    public static long fanNanos;
    public static long fanCalls;
    public static long pathNanos;
    public static long pathCalls;
    public static int slotFlips;
    public static int pathFlips;
    /** {@code (x,baseY,z)→Column} cache in {@code GroundTerrainSensor}. */
    public static int columnCacheHits;
    public static int columnCacheMisses;
    public static int gradeCacheHits;
    public static int gradeCacheMisses;
    public static int gradeSkipped;
    /** Per-search cell classification cache in {@code GroundVehicleNodeEvaluator}. */
    public static long cellCacheHits;
    public static long cellCacheMisses;
    /** Searches pushed to a later tick by {@code pathSearchesPerTick}. */
    public static int pathDeferred;
    /** Jumps answered by putting back the route the last jump replaced, instead of a search. */
    public static int pathRestored;
    /** Fans that skipped the flanks, failed the centre beam and had to probe every slot. */
    public static int fanRefills;
    /** Searches that ended on a partial path (destination not reachable). */
    public static int pathPartial;
    /** Why those searches ended short: start footprint blocked, destination past the range, node cap, walled off. */
    public static int partialStart;
    public static int partialRange;
    public static int partialCap;
    public static int partialBlocked;
    /** Hull searches run for a tow approach, inside pathCalls. */
    public static int towSearches;
    /** Wedge escape windows opened ({@code WedgeEscape}). */
    public static int wedgeEscapes;
    public static long treeScanNanos;
    public static int treeScans;
    public static int treeSectionsSkipped;
    public static long coverBakeNanos;
    public static int coverChunksBaked;
    public static long podQueryNanos;
    public static int podRefreshes;
    /** Multi-point maneuver searches ({@code ManeuverPlanner}), each one a PathBudget slot. */
    public static long maneuverNanos;
    public static int maneuverCalls;
    /** K-point searches ({@code KPointPlanner}), run when the three-point search found nothing. */
    public static long kpointNanos;
    public static int kpointCalls;
    /** Full-width sensor checks ({@code probeHeadingBeam}: headingClear and fan winners). Overlaps fanNanos. */
    public static long beamNanos;
    public static int beamCalls;
    /** Every sensor sample step, any probe. */
    public static long sensorSamples;
    /** Ally foot boxes tested across all samples. */
    public static long allyTests;
    /** Swept clearance checks ({@code sweepClear}) for planned maneuvers. */
    public static long sweepNanos;
    public static int sweepCalls;
    /** Evaluator turn-room ring, inside pathNanos. */
    public static long turnRoomNanos;
    /** {@code HullDims.of} calls. */
    public static long dimsLookups;
    /** Ground drive ticks ({@code VehicleDriver.navigateTo}): the per-hull-tick denominator. */
    public static long driveTicks;
    /** Gear decisions ({@code GearChoice}) and how many of them chose reverse. */
    public static long gearNanos;
    public static int gearCalls;
    public static int gearReverse;
    /** Wheeled helm: reverse episodes granted, refused (busy or settling), refused for budget; shift brakes; maneuver segments ended on contact. */
    public static int helmGranted;
    public static int helmRefused;
    public static int helmExhausted;
    public static int shiftBrakes;
    public static int segmentContacts;
    /** Route straightening: time, routes, nodes dropped. */
    public static long straightenNanos;
    public static int straightenCalls;
    public static int straightenDropped;
    /** Hybrid A* fallback: search time, searches, routes found, runs aborted. */
    public static long hybridNanos;
    public static int hybridCalls;
    public static int hybridFound;
    public static int hybridAborted;

    private PathingPerf() {}

    public static String snapshotAndReset() {
        String s = String.format(
                "pathing fan=%.2fms/%d refills=%d path=%.2fms/%d partial=%d (start=%d range=%d cap=%d blocked=%d) tow=%d wedge=%d deferred=%d restored=%d slotFlips=%d pathFlips=%d "
                        + "colCache=%d/%d gradeCache=%d/%d gradeSkip=%d cellCache=%d/%d"
                        + " | trees=%.2fms/%d sectionsSkipped=%d | cover=%.2fms/%d chunks | pods=%.2fms/%d refreshes | maneuver=%.2fms/%d kpoint=%.2fms/%d | gear=%.3fms/%d rev=%d"
                        + " | helm grant=%d refuse=%d exhausted=%d brakes=%d contacts=%d"
                        + " | straighten=%.2fms/%d dropped=%d | hybrid=%.2fms/%d found=%d aborted=%d"
                        + " | sensor beam=%.2fms/%d samples=%d ally=%d sweep=%.2fms/%d turnRoom=%.2fms dims=%d driveTicks=%d",
                fanNanos / 1.0e6, fanCalls, fanRefills, pathNanos / 1.0e6, pathCalls, pathPartial, partialStart, partialRange,
                partialCap, partialBlocked, towSearches, wedgeEscapes, pathDeferred, pathRestored, slotFlips, pathFlips,
                columnCacheHits, columnCacheHits + columnCacheMisses,
                gradeCacheHits, gradeCacheHits + gradeCacheMisses, gradeSkipped,
                cellCacheHits, cellCacheHits + cellCacheMisses,
                treeScanNanos / 1.0e6, treeScans, treeSectionsSkipped,
                coverBakeNanos / 1.0e6, coverChunksBaked,
                podQueryNanos / 1.0e6, podRefreshes, maneuverNanos / 1.0e6, maneuverCalls, kpointNanos / 1.0e6, kpointCalls,
                gearNanos / 1.0e6, gearCalls, gearReverse,
                helmGranted, helmRefused, helmExhausted, shiftBrakes, segmentContacts,
                straightenNanos / 1.0e6, straightenCalls, straightenDropped,
                hybridNanos / 1.0e6, hybridCalls, hybridFound, hybridAborted,
                beamNanos / 1.0e6, beamCalls, sensorSamples, allyTests, sweepNanos / 1.0e6, sweepCalls,
                turnRoomNanos / 1.0e6, dimsLookups, driveTicks);
        fanNanos = 0;
        fanCalls = 0;
        fanRefills = 0;
        beamNanos = 0;
        beamCalls = 0;
        sensorSamples = 0;
        allyTests = 0;
        sweepNanos = 0;
        sweepCalls = 0;
        turnRoomNanos = 0;
        dimsLookups = 0;
        driveTicks = 0;
        pathPartial = 0;
        partialStart = 0;
        partialRange = 0;
        partialCap = 0;
        partialBlocked = 0;
        towSearches = 0;
        wedgeEscapes = 0;
        pathNanos = 0;
        pathCalls = 0;
        pathDeferred = 0;
        pathRestored = 0;
        slotFlips = 0;
        pathFlips = 0;
        columnCacheHits = 0;
        columnCacheMisses = 0;
        gradeCacheHits = 0;
        gradeCacheMisses = 0;
        gradeSkipped = 0;
        cellCacheHits = 0;
        cellCacheMisses = 0;
        treeScanNanos = 0;
        treeScans = 0;
        treeSectionsSkipped = 0;
        coverBakeNanos = 0;
        coverChunksBaked = 0;
        podQueryNanos = 0;
        podRefreshes = 0;
        maneuverNanos = 0;
        maneuverCalls = 0;
        kpointNanos = 0;
        kpointCalls = 0;
        gearNanos = 0;
        gearCalls = 0;
        gearReverse = 0;
        helmGranted = 0;
        helmRefused = 0;
        helmExhausted = 0;
        shiftBrakes = 0;
        segmentContacts = 0;
        straightenNanos = 0;
        straightenCalls = 0;
        straightenDropped = 0;
        hybridNanos = 0;
        hybridCalls = 0;
        hybridFound = 0;
        hybridAborted = 0;
        return s;
    }
}
