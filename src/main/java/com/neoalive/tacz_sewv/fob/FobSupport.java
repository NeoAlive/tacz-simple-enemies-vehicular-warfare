package com.neoalive.tacz_sewv.fob;

import java.util.UUID;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.ai.orders.OrderType;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.crew.CrewFacts;
import com.neoalive.tacz_sewv.crew.VehicleAccessLive;
import com.neoalive.tacz_sewv.entity.ai.core.VehicleTargeting;
import com.neoalive.tacz_sewv.entity.ai.support.OrderStandDown;
import com.neoalive.tacz_sewv.entity.ai.support.PmcDownedSupport;
import com.neoalive.tacz_sewv.entity.ai.support.ReturnFire;

public final class FobSupport {

    public static final String TAG_CMD = "sewv:fob_cmd";
    public static final String TAG_ROUTE = "sewv:fob_route";
    public static final String TAG_ROUTE_DEADLINE = "sewv:fob_route_until";
    /**
     * Set when a Route-to-FOB recall finishes during scramble. Stops {@code FobScrambleGoal}
     * remounting that unit until the alarm hysteresis clears.
     */
    public static final String TAG_SCRAMBLE_STOOD_DOWN = "sewv:fob_scramble_stood_down";
    /** Set when a scramble sends a unit to a hull; only these crews get out when the recall arrives. */
    public static final String TAG_SCRAMBLE_BOARDED = "sewv:fob_scramble_boarded";

    private static final double MOVE_DONE_SQ = 6.0 * 6.0;

    private FobSupport() {}

    public static int masterSize() {
        return Math.max(1, SewvConfig.FOB_MASTER_SIZE.get());
    }

    public static int stockpileSize() {
        return Math.max(1, SewvConfig.FOB_STOCKPILE_SIZE.get());
    }

    public static int parkingSize() {
        return Math.max(1, SewvConfig.FOB_PARKING_SIZE.get());
    }

    public static AABB horizontalAabb(BlockPos center, int size, Level level) {
        double half = size / 2.0;
        double cx = center.getX() + 0.5;
        double cz = center.getZ() + 0.5;
        return new AABB(
                cx - half, level.getMinBuildHeight(), cz - half,
                cx + half, level.getMaxBuildHeight(), cz + half);
    }

    /**
     * How much wider than the master area the garrison watches. A base sees an attack coming from
     * outside its own fence or it does not see it coming at all — the buffer used to be the master
     * area itself, so the first warning was a hostile already standing among the huts.
     */
    public static int bufferSize() {
        return Math.max(masterSize(),
                (int) Math.round(masterSize() * SewvConfig.FOB_BUFFER_FACTOR.get()));
    }

    public static void refreshCachedAabbs(FobInstance fob, Level level) {
        fob.cachedMasterAabb = horizontalAabb(fob.commandPos, masterSize(), level);
        fob.cachedBufferAabb = horizontalAabb(fob.commandPos, bufferSize(), level);
        fob.cachedStockpileAabb = fob.stockpilePos != null
                ? horizontalAabb(fob.stockpilePos, stockpileSize(), level) : null;
        fob.cachedParkingAabb = fob.parkingPos != null
                ? horizontalAabb(fob.parkingPos, parkingSize(), level) : null;
    }

    @Nullable
    public static BlockPos stampPos(Entity entity) {
        if (!entity.getPersistentData().contains(TAG_CMD)) return null;
        return BlockPos.of(entity.getPersistentData().getLong(TAG_CMD));
    }

    public static void stamp(Entity entity, BlockPos commandPos) {
        entity.getPersistentData().putLong(TAG_CMD, commandPos.asLong());
    }

    public static void clearStamp(Entity entity) {
        entity.getPersistentData().remove(TAG_CMD);
        clearScrambleStoodDown(entity);
    }

    public static boolean isStamped(Entity entity) {
        return entity.getPersistentData().contains(TAG_CMD);
    }

    public static void markScrambleBoarded(Entity entity) {
        entity.getPersistentData().putBoolean(TAG_SCRAMBLE_BOARDED, true);
    }

    public static void clearScrambleBoarded(Entity entity) {
        entity.getPersistentData().remove(TAG_SCRAMBLE_BOARDED);
    }

    public static boolean isScrambleBoarded(Entity entity) {
        return entity.getPersistentData().getBoolean(TAG_SCRAMBLE_BOARDED);
    }

    public static void markScrambleStoodDown(Entity entity) {
        entity.getPersistentData().putBoolean(TAG_SCRAMBLE_STOOD_DOWN, true);
    }

    public static void clearScrambleStoodDown(Entity entity) {
        entity.getPersistentData().remove(TAG_SCRAMBLE_STOOD_DOWN);
    }

    public static boolean isScrambleStoodDown(Entity entity) {
        return entity.getPersistentData().getBoolean(TAG_SCRAMBLE_STOOD_DOWN);
    }

    /**
     * How long a route may run before it gives up, in game ticks (5 minutes). A route outranks
     * every order and every combat decision, and the only thing that ends one is arriving at the
     * pad — so a unit that cannot path there (fenced in, stranded across water, pad rebuilt out
     * from under it) would otherwise refuse the player's orders for the rest of the save with
     * nothing to explain it but a bench unassign.
     */
    private static final long ROUTE_TIMEOUT_TICKS = 6000L;

    public static void markRoutePending(Entity entity, BlockPos commandPos) {
        entity.getPersistentData().putLong(TAG_ROUTE, commandPos.asLong());
        // Absolute game time, not a countdown: nothing ticks this down, and it has to mean the
        // same moment after a save/load.
        entity.getPersistentData().putLong(TAG_ROUTE_DEADLINE,
                entity.level().getGameTime() + ROUTE_TIMEOUT_TICKS);
    }

    public static void clearRoutePending(Entity entity) {
        entity.getPersistentData().remove(TAG_ROUTE);
        entity.getPersistentData().remove(TAG_ROUTE_DEADLINE);
    }

    public static boolean hasRoutePending(Entity entity) {
        return entity.getPersistentData().contains(TAG_ROUTE);
    }

    @Nullable
    public static BlockPos routeCommandPos(Entity entity) {
        if (!entity.getPersistentData().contains(TAG_ROUTE)) return null;
        return BlockPos.of(entity.getPersistentData().getLong(TAG_ROUTE));
    }

    @Nullable
    public static FobInstance fobForEntity(Entity entity, Level level) {
        BlockPos cmd = stampPos(entity);
        if (cmd == null || !(level instanceof ServerLevel server)) return null;
        return FobManager.get(server).getFob(cmd);
    }

    public static boolean blocksOrders(PmcUnitEntity pmc) {
        return stationedAt(pmc) != null;
    }

    /** Outside the ground a stationed unit moves on in a fight: the master area, or the whole buffer during an alarm. */
    public static boolean outsideBase(AbstractUnit unit, Entity e) {
        FobInstance fob = stationedAt(unit);
        return fob != null && outside(fob, e, fob.scrambleActive ? bufferSize() : masterSize());
    }

    /** With no alarm, a stationed unit has no targets at all past the buffer, whoever shoots or calls. */
    public static boolean beyondBuffer(AbstractUnit unit, Entity e) {
        FobInstance fob = stationedAt(unit);
        return fob != null && !fob.scrambleActive && outside(fob, e, bufferSize());
    }

    /** An alarm lifts every limit. Otherwise, outside the base, only a target that hit the unit or that it was ordered onto. */
    public static boolean refusesTarget(AbstractUnit unit, LivingEntity target) {
        FobInstance fob = stationedAt(unit);
        if (fob == null || fob.scrambleActive || !outside(fob, target, masterSize())) return false;
        if (outside(fob, target, bufferSize())) return true;
        PmcUnitEntity pmc = (PmcUnitEntity) unit;
        if (pmc.getOrder() == OrderType.ATTACK_THAT_TARGET && pmc.getAttackTargetId() == target.getId()) return false;
        return !ReturnFire.pastLimits(pmc, target);
    }

    /** The FOB whose command the unit is under, or null. */
    @Nullable
    private static FobInstance stationedAt(AbstractUnit unit) {
        if (!(unit instanceof PmcUnitEntity pmc)) return null;
        FobInstance fob = fobForEntity(pmc, pmc.level());
        return fob != null && fob.fobCommandActive && fob.garrisons(pmc.getUUID()) ? fob : null;
    }

    /** Horizontal only, like the areas themselves. */
    private static boolean outside(FobInstance fob, Entity e, int size) {
        return Math.abs(e.getX() - fob.commandPos.getX() - 0.5) > size / 2.0
                || Math.abs(e.getZ() - fob.commandPos.getZ() - 0.5) > size / 2.0;
    }

    /** With no alarm, lets go of targets that left the ground, and of attack orders onto one, whoever gave them. */
    static void dropOutsideTargets(ServerLevel level, FobInstance fob) {
        if (!fob.fobCommandActive) return;
        for (UUID id : fob.assignedLiving) {
            if (!(level.getEntity(id) instanceof PmcUnitEntity pmc)) continue;
            if (pmc.getOrder() == OrderType.ATTACK_THAT_TARGET
                    && level.getEntity(pmc.getAttackTargetId()) instanceof LivingEntity ordered && beyondBuffer(pmc, ordered)) {
                OrderStandDown.toIdle(pmc);
            }
            if (pmc.getTarget() != null && refusesTarget(pmc, pmc.getTarget())) pmc.setTarget(null);
        }
    }

    /**
     * A SEM order left on a stationed unit from before the FOB took command. Nobody can cancel it from outside,
     * and SEM never ends a move by itself, so an arrived one counts. A task that walks on a move order does not.
     */
    public static boolean ignoresSemOrder(PmcUnitEntity pmc) {
        if (!isStamped(pmc) || !blocksOrders(pmc) || OrderStandDown.hasStandingTask(pmc)) return false;
        return pmc.getOrder() != OrderType.ATTACK_THAT_TARGET && (!underPlayerMoveOrder(pmc)
                || pmc.position().distanceToSqr(pmc.getMoveToTarget()) < MOVE_DONE_SQ);
    }

    @Nullable
    public static AABB parkingPad(FobInstance fob, Level level) {
        if (fob.parkingPos == null) return null;
        if (fob.cachedParkingAabb == null) {
            refreshCachedAabbs(fob, level);
        }
        return fob.cachedParkingAabb;
    }

    /**
     * Horizontal slack beyond the configured pad AABB for "FOB / parking reached" tests.
     * Matches {@code VehicleTargeting}'s generic stop band so a hull blocked by others already
     * on the pad still counts as arrived instead of grinding at the contested center forever.
     */
    private static final double PARKING_ARRIVAL_INFLATE = 8.0;

    /**
     * True when {@code entity} is on or near the parking pad — not the center block alone.
     * Inflated on purpose: Route-to-FOB and peacetime park must finish when the pad is crowded.
     */
    public static boolean withinParkingPad(FobInstance fob, Entity entity, Level level) {
        AABB pad = parkingPad(fob, level);
        if (pad == null) return false;
        double inflate = PARKING_ARRIVAL_INFLATE;
        if (entity instanceof VehicleEntity hull) {
            inflate = Math.max(inflate, hull.getBbWidth());
        }
        return pad.inflate(inflate).contains(entity.getX(), entity.getY(), entity.getZ());
    }

    /**
     * Clears stale route tags (dead FOB, unassigned unit, missing parking, etc.) and returns
     * {@code true} when the tag was removed.
     */
    public static boolean sanitizeRoutePending(PmcUnitEntity pmc, ServerLevel level) {
        if (!hasRoutePending(pmc)) return false;

        BlockPos routeCmd = routeCommandPos(pmc);
        if (routeCmd == null) {
            clearRoutePending(pmc);
            FobDebug.logEntity(pmc, "cleared route: missing command pos tag");
            return true;
        }
        long deadline = pmc.getPersistentData().getLong(TAG_ROUTE_DEADLINE);
        if (deadline > 0L && level.getGameTime() > deadline) {
            clearRoutePending(pmc);
            FobDebug.logEntity(pmc, "cleared route: timed out before reaching the parking pad");
            return true;
        }
        FobInstance fob = FobManager.get(level).getFob(routeCmd);
        if (fob == null) {
            clearRoutePending(pmc);
            FobDebug.logEntity(pmc, "cleared route: FOB gone");
            return true;
        }
        if (!fob.valid || fob.parkingPos == null) {
            clearRoutePending(pmc);
            FobDebug.logEntity(pmc, "cleared route: invalid FOB or missing parking");
            return true;
        }
        // Either the unit is assigned, or it is driving an assigned hull home. The second case is
        // why neither this nor a stamp check can stand alone: "Route Vehicles to FOB" is gated on
        // ASSIGNED VEHICLES, and a tank whose crew the player never stamped still has to drive
        // back — otherwise the order silently does nothing for exactly the hulls it advertises.
        if (!fob.assignedLiving.contains(pmc.getUUID()) && !drivesAssignedHull(pmc, fob)) {
            clearRoutePending(pmc);
            FobDebug.logEntity(pmc, "cleared route: unassigned");
            return true;
        }
        if (!pmc.isAlive()) {
            clearRoutePending(pmc);
            return true;
        }
        return false;
    }

    private static boolean drivesAssignedHull(PmcUnitEntity pmc, FobInstance fob) {
        return pmc.getVehicle() instanceof VehicleEntity hull
                && hull.getFirstPassenger() == pmc
                && fob.assignedVehicles.contains(hull.getUUID());
    }

    /** The FOB whose motor pool this hull is standing in for, or null. A crew on a sortie takes it out. */
    @Nullable
    private static FobInstance commandedHull(VehicleEntity hull) {
        FobInstance fob = fobForEntity(hull, hull.level());
        return fob != null && fob.fobCommandActive && fob.assignedVehicles.contains(hull.getUUID())
                && !fob.crewOnSortie(hull) ? fob : null;
    }

    /** The FOB keeps this hull, whoever drives it. */
    public static boolean keepsHull(VehicleEntity hull) {
        return commandedHull(hull) != null;
    }

    @Nullable
    public static BlockPos parkDestination(AbstractUnit unit, @Nullable VehicleEntity vehicle) {
        if (vehicle == null) return null;
        if (PmcDownedSupport.isDowned(unit)) return null;
        if (hasRoutePending(unit)) return null;
        if (FobResupplySupport.holdingForResupply(unit, vehicle)) return null;
        FobInstance fob = commandedHull(vehicle);
        if (fob == null || fob.scrambleActive) return null;
        if (unit.getTarget() != null) return null;
        BlockPos park = fob.parkingPos;
        if (park == null) return null;
        // Already near the pad — do not keep steering into a contested center. Peacetime park
        // stays "hold nearby"; scramble / Route-to-FOB use withinParkingPad to dismount instead.
        if (withinParkingPad(fob, vehicle, vehicle.level())) return null;
        return park;
    }

    @Nullable
    public static AbstractUnit ownerPerspective(ServerLevel level, UUID ownerId) {
        for (Entity e : level.getAllEntities()) {
            if (e instanceof PmcUnitEntity pmc && ownerId.equals(pmc.getOwnerUUID())) {
                return pmc;
            }
        }
        return null;
    }

    @Nullable
    public static AbstractUnit ownerPerspectiveAny(ServerLevel level, UUID ownerId) {
        AbstractUnit local = ownerPerspective(level, ownerId);
        if (local != null) return local;
        for (ServerLevel dim : level.getServer().getAllLevels()) {
            if (dim == level) continue;
            local = ownerPerspective(dim, ownerId);
            if (local != null) return local;
        }
        return null;
    }

    /**
     * A hull with <b>any</b> RU/US passenger is locked — stolen, or enemy armour parked in the
     * perimeter. Deliberately per-passenger rather than {@link CrewFacts#factionOf}, which needs a
     * unanimous crew and so reads a half-captured hull as nobody's.
     */
    public static boolean isVehicleLocked(VehicleEntity hull) {
        for (Entity passenger : hull.getPassengers()) {
            CrewFacts.Faction faction = CrewFacts.factionOfCrew(passenger);
            if (faction == CrewFacts.Faction.RU || faction == CrewFacts.Faction.US) return true;
        }
        return false;
    }

    /**
     * Whether a player may assign this hull to their FOB. Looser than
     * {@link #playerOwnerOfEmptyHull} on purpose: the parking field lists what is <b>standing in
     * the FOB</b>, and a hull that has never been driven has no ownership signal at all (SBW has
     * no owner field — only {@code lastDriver}, which is why a freshly spawned tank parked on the
     * pad used not to appear in the list at all). The master-AABB test at the call site is what
     * makes "anything here" a safe rule, so this only has to reject what is somebody else's.
     *
     * <p>Checked <b>per passenger</b>, not via {@link CrewFacts#pmcOwner}: that helper needs a
     * unanimous all-PMC crew and would otherwise miss a mixed boarding (other-player PMC + empty
     * seat noise, or another player sharing a seat with anything) and let the hull through.
     * Empty hulls, own-PMC crews, and hulls the player themselves are riding stay claimable.
     * An empty hull whose stamp (or last-driver backfill) names someone else does not.
     */
    public static boolean vehicleClaimableBy(VehicleEntity hull, UUID playerId) {
        if (isVehicleLocked(hull)) return false;
        for (Entity passenger : hull.getPassengers()) {
            if (passenger instanceof Player rider) {
                if (!rider.getUUID().equals(playerId)) return false;
                continue;
            }
            if (passenger instanceof PmcUnitEntity pmc) {
                UUID owner = pmc.getOwnerUUID();
                if (owner != null && !owner.equals(playerId)) return false;
            }
        }
        VehicleAccessLive.ensureStamp(hull);
        return VehicleAccessLive.stampOwnedBy(hull, playerId);
    }

    /**
     * Last driver UUID for an empty hull, or null when passengers remain, the last driver is not
     * a player/PMC, or the hull is enemy-crewed. This is the strict test, used for map markers —
     * an empty hull anywhere in the world is only yours if you have actually driven it.
     */
    @Nullable
    public static UUID playerOwnerOfEmptyHull(VehicleEntity hull) {
        if (!hull.getPassengers().isEmpty() || isVehicleLocked(hull)) return null;
        Entity last = hull.getLastDriver();
        if (last instanceof net.minecraft.server.level.ServerPlayer sp) return sp.getUUID();
        if (last instanceof PmcUnitEntity pmc) return pmc.getOwnerUUID();
        return null;
    }

    /** Route-to-FOB keeps driving the parking waypoint through contact — fire only, no chase. */
    public static boolean holdsRouteThroughContact(AbstractUnit unit) {
        return unit instanceof PmcUnitEntity pmc && hasRoutePending(pmc);
    }

    /**
     * A live MOVE_TO_POSITION click, which outranks every piece of FOB automation — patrol,
     * walking to the stockpile, and mounting up on a scramble. The player pointing at a spot is
     * the most explicit instruction in the game and has to beat behaviour the base decided on its
     * own; a route is the one thing above it, and it clears the order when it starts.
     */
    public static boolean underPlayerMoveOrder(AbstractUnit unit) {
        if (hasRoutePending(unit)) return false;
        if (!(unit instanceof PmcUnitEntity pmc)) return false;
        if (pmc.getOrder() != OrderType.MOVE_TO_POSITION) return false;
        Vec3 dest = pmc.getMoveToTarget();
        return dest != null && !dest.equals(Vec3.ZERO);
    }

    public static boolean isHostileToOwner(AbstractUnit perspective, LivingEntity target) {
        return target.isAlive() && !VehicleTargeting.isNonHostile(perspective, target);
    }
}
