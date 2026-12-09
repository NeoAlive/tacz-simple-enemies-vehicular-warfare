package com.neoalive.tacz_sewv.entity.ai.support;

import java.util.LinkedHashMap;
import java.util.Map;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.util.ChunkTicket;
import com.neoalive.tacz_sewv.util.LoadedTerrain;

/** Shared low-level controls and terrain references for helicopter and plane pilots. */
public final class AirframeSupport {

    private static final double TERRAIN_SAMPLE_STEP = 8.0;
    /** Perpendicular offset (blocks) sampled beside the centerline at each step. */
    private static final double LATERAL_BAND = 8.0;
    private static final int CACHE_TTL_TICKS = 10;
    /** Cache size cap. Well past any plausible number of airframes ticking in one level. */
    private static final int CACHE_MAX_ENTRIES = 64;

    /**
     * Highest-ground cache, keyed by hull. This used to be a single set of statics, which meant two
     * aircraft in the air raced for it and each could be served the other's answer for up to
     * {@link #CACHE_TTL_TICKS} — a cruise altitude computed for somebody else's leg. Rare and
     * usually harmless, but the failure it produces (an aircraft holding the wrong height over a
     * ridge) is exactly the one that is impossible to reproduce from a report.
     *
     * <p>Entries are per-thread because the integrated server and the client tick separately, and
     * bounded by insertion order so a level full of transient hulls cannot grow it without limit.
     */
    private static final ThreadLocal<LinkedHashMap<Integer, GroundSample>> GROUND_CACHE =
            ThreadLocal.withInitial(() -> new LinkedHashMap<>(16, 0.75F, false) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Integer, GroundSample> eldest) {
                    return size() > CACHE_MAX_ENTRIES;
                }
            });

    private static final class GroundSample {
        private int destX;
        private int destZ;
        private int lookaheadBucket;
        private long tick = Long.MIN_VALUE;
        private int highest;

        boolean matches(int x, int z, int bucket, long now, int ttl) {
            return x == this.destX && z == this.destZ && bucket == this.lookaheadBucket
                    && now - this.tick < ttl;
        }

        void store(int x, int z, int bucket, long now, int value) {
            this.destX = x;
            this.destZ = z;
            this.lookaheadBucket = bucket;
            this.tick = now;
            this.highest = value;
        }
    }

    private AirframeSupport() {}

    public static void releaseInputs(VehicleEntity vehicle) {
        vehicle.setForwardInputDown(false);
        vehicle.setBackInputDown(false);
        vehicle.setLeftInputDown(false);
        vehicle.setRightInputDown(false);
        vehicle.setDownInputDown(false);
        vehicle.setMouseMoveSpeedX(0.0F);
        vehicle.setMouseMoveSpeedY(0.0F);
    }

    public static void clearDecoy(VehicleEntity vehicle) {
        vehicle.setDecoyInputDown(false);
    }

    public static void updateDecoy(VehicleEntity vehicle, AbstractUnit unit, DecoyEpisode episode,
                            float healthFraction, float chance) {
        float max = vehicle.getMaxHealth();
        if (!(max > 0.0F) || vehicle.getHealth() > max * healthFraction || vehicle.onGround()) {
            clearDecoy(vehicle);
            return;
        }
        if (episode.roll(unit.level().getGameTime(), unit.getRandom(), chance) && vehicle.hasDecoy()) {
            vehicle.setDecoyInputDown(true);
        }
    }

    public static void updateChunkLoading(ChunkTicket ticket, VehicleEntity vehicle, boolean enabled) {
        if (enabled) {
            ticket.follow(vehicle);
        } else {
            ticket.release(vehicle);
        }
    }

    /**
     * Cockpit "pull up": the rising edge of under 12 blocks above the surface while sinking faster than
     * 0.3 blocks a tick, sampled every 20 game ticks. The line's own cooldown spaces repeats.
     */
    public static final class AltitudeWarn {
        private static final double LOW_AGL = 12.0;
        private static final double SINK = -0.3;
        private static final int CHECK_TICKS = 20;
        private long nextCheck;
        private boolean low;

        public void tick(VehicleEntity vehicle, long now, boolean suppressed) {
            if (now < this.nextCheck) return;
            this.nextCheck = now + CHECK_TICKS;
            boolean isLow = !suppressed && !vehicle.onGround()
                    && vehicle.getDeltaMovement().y < SINK
                    && vehicle.getY() - surfaceBelow(vehicle) < LOW_AGL;
            if (isLow && !this.low) com.neoalive.tacz_sewv.crew.CrewRadio.onLowAltitude(vehicle);
            this.low = isLow;
        }
    }

    public static int surfaceBelow(VehicleEntity vehicle) {
        return vehicle.level().getHeight(
                Heightmap.Types.WORLD_SURFACE, vehicle.getBlockX(), vehicle.getBlockZ());
    }

    public static double cruiseAltitudeHere(VehicleEntity vehicle, double flightAltitude) {
        return surfaceBelow(vehicle) + flightAltitude;
    }

    public static double cruiseAltitudeToward(VehicleEntity vehicle, double toX, double toZ,
                                       double flightAltitude, double lookahead) {
        return highestGroundToward(vehicle, toX, toZ, lookahead) + flightAltitude;
    }

    public static double cruiseAltitudeToward(VehicleEntity vehicle, double toX, double toZ,
                                       double flightAltitude, double lookahead, int cacheTtl) {
        return highestGroundToward(vehicle, toX, toZ, lookahead, cacheTtl) + flightAltitude;
    }

    /**
     * Highest {@link Heightmap.Types#WORLD_SURFACE} along the leg to {@code (toX, toZ)}, sampling
     * the centerline and a ±{@link #LATERAL_BAND} band so a ridge beside the course still raises
     * cruise altitude. Cached ~{@link #CACHE_TTL_TICKS} game ticks per hull/dest.
     *
     * <p>Unloaded columns are skipped — never {@code getHeight} into a chunk the ticket does not
     * hold, or a far cruise streams worldgen along its look-ahead.
     */
    public static int highestGroundToward(VehicleEntity vehicle, double toX, double toZ, double lookahead) {
        return highestGroundToward(vehicle, toX, toZ, lookahead, CACHE_TTL_TICKS);
    }

    public static int highestGroundToward(VehicleEntity vehicle, double toX, double toZ,
                                          double lookahead, int cacheTtl) {
        int destX = Mth.floor(toX);
        int destZ = Mth.floor(toZ);
        int lookaheadBucket = Mth.floor(lookahead);
        long now = vehicle.level().getGameTime();
        GroundSample sample = GROUND_CACHE.get()
                .computeIfAbsent(vehicle.getId(), id -> new GroundSample());
        if (sample.matches(destX, destZ, lookaheadBucket, now, cacheTtl)) {
            return sample.highest;
        }

        int highest = sampleHighestGround(vehicle, toX, toZ, lookahead);
        sample.store(destX, destZ, lookaheadBucket, now, highest);
        return highest;
    }

    private static int sampleHighestGround(VehicleEntity vehicle, double toX, double toZ,
                                           double lookahead) {
        int highest = surfaceBelow(vehicle);
        double dx = toX - vehicle.getX();
        double dz = toZ - vehicle.getZ();
        double distance = Math.sqrt(dx * dx + dz * dz);
        if (distance <= 1.0E-4) return highest;

        Level level = vehicle.level();
        double nx = dx / distance;
        double nz = dz / distance;
        // Perpendicular to the bearing in XZ.
        double px = -nz;
        double pz = nx;
        double reach = Math.min(distance, lookahead);
        double ox = vehicle.getX();
        double oz = vehicle.getZ();
        for (double d = TERRAIN_SAMPLE_STEP; d <= reach; d += TERRAIN_SAMPLE_STEP) {
            double cx = ox + nx * d;
            double cz = oz + nz * d;
            highest = Math.max(highest, surfaceAtLoadedOr(level, cx, cz, highest));
            highest = Math.max(highest, surfaceAtLoadedOr(level,
                    cx + px * LATERAL_BAND, cz + pz * LATERAL_BAND, highest));
            highest = Math.max(highest, surfaceAtLoadedOr(level,
                    cx - px * LATERAL_BAND, cz - pz * LATERAL_BAND, highest));
        }
        return highest;
    }

    /**
     * Heightmap read that never sync-loads. Returns {@link Integer#MIN_VALUE} when the column's
     * chunk is unloaded — callers treat that as "no sample" (clear for corridor routing).
     */
    public static int surfaceAtLoaded(Level level, int blockX, int blockZ) {
        return surfaceIn(LoadedTerrain.chunk(level, blockX >> 4, blockZ >> 4), blockX, blockZ);
    }

    /** What {@code Level.getHeight(WORLD_SURFACE)} answers for a loaded chunk, read off the chunk itself. */
    private static int surfaceIn(@javax.annotation.Nullable net.minecraft.world.level.chunk.LevelChunk chunk, int blockX, int blockZ) {
        return chunk == null ? Integer.MIN_VALUE : chunk.getHeight(Heightmap.Types.WORLD_SURFACE, blockX & 15, blockZ & 15) + 1;
    }

    /**
     * Surface heights for one sweep of many columns (the floor ahead, the rooftops round): the last
     * few chunks are kept, so a sweep pays a chunk lookup per chunk crossed instead of per column.
     * Unloaded is -infinity. Use it for one sweep only; a kept chunk may unload after.
     */
    public static final class SurfaceSweep implements java.util.function.DoubleBinaryOperator {
        private static final int SLOTS = 4;
        private final Level level;
        private final long[] keys = new long[SLOTS];
        private final net.minecraft.world.level.chunk.LevelChunk[] chunks = new net.minecraft.world.level.chunk.LevelChunk[SLOTS];
        private final boolean[] used = new boolean[SLOTS];
        private int next;

        public SurfaceSweep(Level level) {
            this.level = level;
        }

        public int at(int blockX, int blockZ) {
            int cx = blockX >> 4, cz = blockZ >> 4;
            long key = net.minecraft.world.level.ChunkPos.asLong(cx, cz);
            for (int i = 0; i < SLOTS; i++) {
                if (this.used[i] && this.keys[i] == key) return surfaceIn(this.chunks[i], blockX, blockZ);
            }
            var chunk = LoadedTerrain.chunk(this.level, cx, cz);
            int slot = this.next;
            this.next = (slot + 1) % SLOTS;
            this.keys[slot] = key;
            this.chunks[slot] = chunk;
            this.used[slot] = true;
            return surfaceIn(chunk, blockX, blockZ);
        }

        @Override
        public double applyAsDouble(double x, double z) {
            int h = at(Mth.floor(x), Mth.floor(z));
            return h == Integer.MIN_VALUE ? Double.NEGATIVE_INFINITY : h;
        }
    }

    private static int surfaceAtLoadedOr(Level level, double x, double z, int fallback) {
        int h = surfaceAtLoaded(level, Mth.floor(x), Mth.floor(z));
        return h == Integer.MIN_VALUE ? fallback : h;
    }
}
