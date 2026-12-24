package com.neoalive.tacz_sewv.compat;

import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.RUunitEntity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.USunitEntity;
import org.berezka.berezka_api.API;
import org.berezka.berezka_api.events.onStructureSpawned;

import com.neoalive.tacz_sewv.config.EasyMode;
import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.grace.GracePeriodData;
import com.neoalive.tacz_sewv.init.ModGameRules;
import com.neoalive.tacz_sewv.spawn.TankSpawner;
import com.neoalive.tacz_sewv.util.VehicleDrops;

/**
 * Soft compat with <b>berezka_api</b>: when one of its structures generates, field faction
 * vehicles from the config pools at it. Every faction — RU, US and PMC — gets a crewed, armed,
 * fuelled hull ({@link TankSpawner#spawnGroundWithCrew}), like a village garrison; a PMC structure
 * fields friendly (ownerless) PMC crew. (Earlier PMC structures spawned a bare hull for the
 * player to capture; they are crewed now so a friendly camp is actually defended.)
 *
 * <p>This class references berezka_api types directly, so it is <b>only ever loaded</b> via
 * {@link #register()}, which {@code TaczSewv} calls behind a {@code ModList.isLoaded} gate.
 * berezka posts {@code onStructureSpawned} on the Forge event bus with the structure's
 * start-pool id (e.g. {@code "russian_army_structures:tank"}) and an anchor position, and
 * exposes {@link API#getCurWorld()} for the level being generated.
 */
public final class BerezkaStructureCompat {

    public static final String MODID = "berezka_api";
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("tacz_sewv/berezka");

    private BerezkaStructureCompat() {}

    public static void register() {
        MinecraftForge.EVENT_BUS.register(BerezkaStructureCompat.class);
    }

    /** Grow each footprint a little: template entities can stand on a roof or just past a wall. */
    private static final int GRACE_BOX_MARGIN = 4;
    /** Footprints of Berezka structures generated during grace; their RU/US units are refused on join. */
    private static final Queue<GraceBox> GRACE_BOXES = new ConcurrentLinkedQueue<>();

    private record GraceBox(@Nullable ResourceKey<Level> dimension, BoundingBox box) {}

    /**
     * Grace period: true for an RU/US unit inside a Berezka structure generated during grace, so
     * the caller cancels its join. The footprint comes from {@link onStructureSpawned}, which berezka
     * posts while the structure starts, before its template entities ever reach the level, so the
     * join needs no world read (a structure lookup there runs mid chunk promotion).
     */
    public static boolean refusesOnJoin(Level level, AbstractUnit unit) {
        if (!(unit instanceof RUunitEntity || unit instanceof USunitEntity)) return false;
        BlockPos pos = unit.blockPosition();
        for (GraceBox g : GRACE_BOXES) {
            if ((g.dimension() == null || g.dimension() == level.dimension()) && g.box().isInside(pos)) return true;
        }
        return false;
    }

    /** Grace is over: nothing generated from here on is purged. */
    public static void clearGraceBoxes() {
        GRACE_BOXES.clear();
    }

    private static void noteGraceBox(onStructureSpawned event, @Nullable ServerLevel level) {
        if (level == null || !GracePeriodData.active(level)) return;
        BoundingBox bounds = structureBounds(event.getPieces());
        if (bounds == null && event.getBlockPos() != null) bounds = new BoundingBox(event.getBlockPos()).inflatedBy(48);
        if (bounds == null) return;
        GRACE_BOXES.add(new GraceBox(level.dimension(), bounds.inflatedBy(GRACE_BOX_MARGIN)));
    }

    @SubscribeEvent
    public static void onStructureSpawned(onStructureSpawned event) {
        ServerLevel level = API.getCurWorld();
        noteGraceBox(event, level);
        if (!EasyMode.structureVehiclesEnabled()) return;

        if (level == null) {
            LOG.info("structure {} at {}: no current world, skipped", event.getStructureName(), event.getBlockPos());
            return;
        }

        TankSpawner.TankFaction faction = factionFor(event.getStructureName());
        if (faction == null) return;
        LOG.info("structure {} at {} -> {} vehicles", event.getStructureName(), event.getBlockPos(), faction);
        if (faction == TankSpawner.TankFaction.PMC
                && !level.getGameRules().getBoolean(ModGameRules.PMC_AMBIENT_SPAWNS)) {
            return;
        }
        BlockPos anchor = event.getBlockPos();
        if (anchor == null) return;
        // allowsAt rather than allows: a berezka structure can generate over claimed colony
        // chunks, and armour inside colony borders is a massacre rather than a fight — see
        // MineColoniesCompat.
        if (!com.neoalive.tacz_sewv.spawn.AmbientSpawnGate.allowsAt(level, anchor)) {
            LOG.info("  blocked by ambient spawn gate");
            return;
        }
        // Footprint of the just-generated structure — hulls spawn just OUTSIDE it, not at the
        // origin. Pieces are immutable data, safe to read off this (possibly worldgen) thread.
        BoundingBox bounds = structureBounds(event.getPieces());

        // berezka posts this from a worldgen worker, while the structure's chunk is still being
        // generated — it is NOT loaded yet when the main thread first sees it, so a one-shot check
        // always failed. Queue it and let the server tick spawn once the chunk is actually full,
        // never force-generating neighbours from the frontier (that cascades into more events).
        PENDING.add(new Pending(level, anchor, bounds, faction, level.getGameTime() + PENDING_TTL_TICKS));
    }

    private record Pending(ServerLevel level, BlockPos anchor, @Nullable BoundingBox bounds,
                           TankSpawner.TankFaction faction, long expiresAt) {}

    /** Two minutes: long enough for a chunk that is genuinely on its way in, short of a stale leak. */
    private static final long PENDING_TTL_TICKS = 2400;
    private static final Queue<Pending> PENDING = new ConcurrentLinkedQueue<>();

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || PENDING.isEmpty()) return;
        for (int n = PENDING.size(); n > 0; n--) {
            Pending p = PENDING.poll();
            if (p == null) return;
            if (p.level().isLoaded(p.anchor())) {
                spawnVehicles(p.level(), p.anchor(), p.bounds(), p.faction());
            } else if (p.level().getGameTime() < p.expiresAt()) {
                PENDING.add(p);
            } else {
                LOG.info("  anchor {} never loaded, gave up", p.anchor());
            }
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        PENDING.clear();
        GRACE_BOXES.clear();
    }

    private static TankSpawner.TankFaction factionFor(String structureName) {
        if (structureName == null) return null;
        if (SewvConfig.PMC_VEHICLE_STRUCTURES.get().contains(structureName)) return TankSpawner.TankFaction.PMC;
        if (SewvConfig.RU_VEHICLE_STRUCTURES.get().contains(structureName)) return TankSpawner.TankFaction.RU;
        if (SewvConfig.US_VEHICLE_STRUCTURES.get().contains(structureName)) return TankSpawner.TankFaction.US;
        return null;
    }

    private static void spawnVehicles(ServerLevel level, BlockPos anchor, @Nullable BoundingBox bounds,
                                      TankSpawner.TankFaction faction) {

        int count = rollCount(level);
        for (int i = 0; i < count; i++) {
            BlockPos pos = placement(level, anchor, bounds, i);
            // Placement sits just OUTSIDE the footprint, often in a neighbour chunk that has not
            // generated yet. Spawning there force-loads worldgen → more berezka events → freeze.
            if (!level.isLoaded(pos)) {
                LOG.info("  hull {} at {} not loaded, skipped", i, pos);
                continue;
            }
            // Ground only (SBW-typed): a rotor-pool heli, which takeoffs with a
            // ticking Forge chunk ticket and streams terrain forever along its flight path —
            // the other half of the "chunks permanently freeze loading" report with big packs.
            VehicleEntity hull = TankSpawner.spawnGroundWithCrew(level, pos, faction, null);
            if (hull != null) VehicleDrops.markCrewAndHull(hull);
            else LOG.info("  hull {} at {}: spawnGroundWithCrew returned null", i, pos);
        }
    }

    // One vehicle at world start, ramping toward the configured cap as in-game days accrue.
    // Each vehicle past the first is an independent weighted coin flip on the ramp progress,
    // so the count climbs with the war's age (with randomness) and never exceeds the cap.
    private static int rollCount(ServerLevel level) {
        int max = SewvConfig.STRUCTURE_VEHICLE_MAX_COUNT.get();
        if (max <= 1) return 1;
        int rampDays = SewvConfig.STRUCTURE_VEHICLE_RAMP_DAYS.get();
        double days = level.getGameTime() / 24000.0;
        double progress = rampDays <= 0 ? 1.0 : Math.min(1.0, days / rampDays);
        int count = 1;
        for (int i = 1; i < max; i++) {
            if (level.random.nextDouble() < progress) count++;
        }
        return count;
    }

    /** How far past the structure's outer wall a hull is pushed before the ground/clear search. */
    private static final int EDGE_MARGIN = 3;

    // Fan hulls around the OUTSIDE of the structure's footprint on a golden-angle spread, each
    // pushed just past the bounding-box edge in its direction — the anchor is the structure
    // origin (usually mid-building), so spawning there buries the hull. adjustHeight drops it to
    // the local surface and TankSpawner.findClearSpawn snaps off any remaining obstruction.
    // Falls back to an anchor-centred ring when the event carried no pieces to bound.
    private static BlockPos placement(ServerLevel level, BlockPos anchor, @Nullable BoundingBox bounds, int index) {
        double angle = index * 2.399963; // ~137.5°, even angular spread
        double dirX = Math.cos(angle), dirZ = Math.sin(angle);
        int x, z;
        if (bounds != null) {
            double cx = (bounds.minX() + bounds.maxX() + 1) / 2.0;
            double cz = (bounds.minZ() + bounds.maxZ() + 1) / 2.0;
            double hx = (bounds.maxX() - bounds.minX() + 1) / 2.0;
            double hz = (bounds.maxZ() - bounds.minZ() + 1) / 2.0;
            // Distance from centre to the box edge along the ray (nearer face wins), then a margin
            // clear of the wall. |dir| is never both ~0, so at least one term is finite.
            double tx = Math.abs(dirX) < 1e-4 ? Double.MAX_VALUE : hx / Math.abs(dirX);
            double tz = Math.abs(dirZ) < 1e-4 ? Double.MAX_VALUE : hz / Math.abs(dirZ);
            double t = Math.min(tx, tz) + EDGE_MARGIN;
            x = (int) Math.round(cx + dirX * t);
            z = (int) Math.round(cz + dirZ * t);
        } else {
            int radius = 6 + index * 2;
            x = anchor.getX() + (int) Math.round(dirX * radius);
            z = anchor.getZ() + (int) Math.round(dirZ * radius);
        }
        return TankSpawner.adjustHeight(level, new BlockPos(x, anchor.getY(), z));
    }

    /** Union of the structure pieces' boxes — the footprint hulls must clear. Null if none given. */
    @Nullable
    private static BoundingBox structureBounds(List<StructurePiece> pieces) {
        if (pieces == null || pieces.isEmpty()) return null;
        BoundingBox union = null;
        for (StructurePiece piece : pieces) {
            if (piece == null) continue;
            BoundingBox box = piece.getBoundingBox();
            union = union == null ? box : union.encapsulate(box);
        }
        return union;
    }
}
