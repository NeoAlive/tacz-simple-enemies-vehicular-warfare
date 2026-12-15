package com.neoalive.tacz_sewv.entity.ai.goal;

import java.util.EnumSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.mojang.logging.LogUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;
import org.slf4j.Logger;

import com.neoalive.tacz_sewv.bridge.IVehicleBoarder;
import com.neoalive.tacz_sewv.compat.NpcVehicleOverrides;
import com.neoalive.tacz_sewv.compat.boarding.BoardingMotion;
import com.neoalive.tacz_sewv.compat.ia.IaCompat;
import com.neoalive.tacz_sewv.compat.lv.LvCompat;
import com.neoalive.tacz_sewv.crew.VehicleAccessLive;
import com.neoalive.tacz_sewv.entity.ai.navigation.NavBudget;
import com.neoalive.tacz_sewv.entity.ai.support.BoardingPlanner;
import com.neoalive.tacz_sewv.entity.ai.support.CommanderSeating;
import com.neoalive.tacz_sewv.entity.ai.support.PmcDownedSupport;
import com.neoalive.tacz_sewv.item.LockItem;
import com.neoalive.tacz_sewv.order.OrderFailure;
import com.neoalive.tacz_sewv.order.OrderReport;
import com.neoalive.tacz_sewv.spawn.TankSpawner;

/**
 * Walks a unit to the vehicle it has been told to board and puts it in a seat.
 *
 * <p>This goal only ever <em>executes</em> a standing order on {@link IVehicleBoarder}; it never
 * decides to board anything. That split is what lets one goal serve both factions, which arrive
 * at an order by completely different routes:
 * <ul>
 *   <li><b>PMC</b> — the player points at a hull and presses the board key, and
 *       {@code PacketBoardVehicle} writes the order server-side.
 *   <li><b>RU/US</b> — {@link SeekAbandonedVehicleGoal} spots an abandoned hull and writes the
 *       same order. They have no order queue a player command could arrive through.
 * </ul>
 *
 * <p>Nothing here is player-specific, which is why the network bridge lives entirely on the
 * writing side: an order is three fields, and by the time this goal reads them it cannot tell
 * (and has no reason to care) which one put them there.
 */
public class BoardVehicleGoal extends Goal {

    private static final double MOUNT_DISTANCE = 5.0;
    private static final double NAV_STUCK_DISTANCE_SQ = 36.0; // 6 blocks²
    // 200 goal ticks ≈ 20 s wall clock: goals tick every other game tick.
    private static final int MAX_BOARDING_TICKS = 200;
    /** Goal ticks between repath attempts while the path keeps coming up empty. */
    private static final int REPATH_INTERVAL = 10;
    /** Min game ticks between cancel feedbacks to the same owner (squad cancel spam). */
    private static final int CANCEL_FEEDBACK_COOLDOWN = 40;
    private static final Logger LOGGER = LogUtils.getLogger();
    /** Goal ticks between replans and repaths toward the scene's start, which moves with the hull. */
    private static final int ENTRY_REPATH_INTERVAL = 20;
    /** The climb is planned from this close to the hull; farther out the plan would only go stale. */
    private static final double PLAN_RANGE = 10.0;
    /** Once navigation has stopped, a scene may start this far from its planned start. */
    private static final double START_SLACK = 2.0;
    /** Goal ticks of walking toward the climb's start before it counts as unreachable. */
    private static final int START_WALK_LIMIT = 60;

    private static final ConcurrentHashMap<UUID, Long> LAST_CANCEL_FEEDBACK = new ConcurrentHashMap<>();

    /** Drop all cancel-feedback throttle rows (server stop). */
    public static void clearCancelFeedback() {
        LAST_CANCEL_FEEDBACK.clear();
    }

    /** Drop one owner's cancel-feedback throttle (logout). */
    public static void clearCancelFeedback(UUID ownerId) {
        LAST_CANCEL_FEEDBACK.remove(ownerId);
    }

    private enum CancelReason { FULL, WRECKED, TIMEOUT, GONE, PLAYER_ONLY, NOT_OWNED }

    private final AbstractUnit unit;
    private VehicleEntity targetVehicle;
    private int boardingTicks;
    private BoardingMotion.Plan scenePlan;
    private int scenePlanAge;
    private int sceneWalkTicks;
    /** Hull id this order mounts plainly onto: decided once per order, logged with its reason. */
    private int plainHullId = -1;

    public BoardVehicleGoal(AbstractUnit unit) {
        this.unit = unit;
        // Claim no flags so the goal selector never gates canUse() behind MOVE/LOOK
        // contention — boarding must stay evaluable even while other goals run.
        this.setFlags(EnumSet.noneOf(Flag.class));
    }

    private IVehicleBoarder boarder() {
        return (IVehicleBoarder) this.unit;
    }

    @Override
    public boolean canUse() {
        if (this.unit.level().isClientSide()) return false;
        // Flagless navigator — DownedGoal's MOVE lock does not stop this goal from walking.
        if (PmcDownedSupport.isDowned(this.unit)) return false;
        if (!boarder().tacz_sewv$isBoarding()) return false;
        if (this.unit.getVehicle() != null) return false;
        if (IaCompat.inScene(this.unit)) return false;

        int mountId = boarder().tacz_sewv$getMountTargetId();
        if (mountId == -1) return false;

        Entity e = this.unit.level().getEntity(mountId);
        if (e == null) return false; // not resolvable right now — keep the order pending
        // A Limitless Vehicles hull: LvBoardGoal owns that order, so leave it standing.
        if (LvCompat.isLvHull(e)) return false;

        // The target resolved but can't be boarded (destroyed, wrecked, or full): drop the
        // order instead of leaving the boarding flag latched — otherwise the unit would
        // spontaneously walk off to board whenever a seat frees up later.
        if (!(e instanceof VehicleEntity v) || !v.isAlive()) {
            cancelBoarding(CancelReason.GONE);
            return false;
        }
        if (v.isWreck()) {
            cancelBoarding(CancelReason.WRECKED);
            return false;
        }
        if (LockItem.blocksNpc(v, this.unit)) {
            cancelBoarding(CancelReason.GONE);
            return false;
        }
        // Backstop for every order writer: a hull that refuses NPC riders would otherwise
        // be walked to and retried for the whole MAX_BOARDING_TICKS timeout.
        if (NpcVehicleOverrides.refusesNpcRiders(v)) {
            cancelBoarding(CancelReason.PLAYER_ONLY);
            return false;
        }
        if (isFull(v)) {
            cancelBoarding(CancelReason.FULL);
            return false;
        }

        this.targetVehicle = v;
        return true;
    }

    @Override
    public boolean canContinueToUse() {
        if (PmcDownedSupport.isDowned(this.unit)) return false;
        if (!boarder().tacz_sewv$isBoarding()) return false; // order cancelled
        if (this.unit.getVehicle() != null) return false;    // mounted — success
        if (this.targetVehicle == null) return false;
        // A vehicle that filled up is deliberately NOT stopped on here; tick() cancels the
        // order for that, so the reason the unit gave up is recorded rather than just lost.
        return this.targetVehicle.isAlive() && !this.targetVehicle.isWreck();
    }

    @Override
    public void start() {
        this.boardingTicks = 0;
        NavBudget.moveTo(this.unit, this.targetVehicle, 1.0);
    }

    @Override
    public void tick() {
        if (this.targetVehicle == null) return;
        if (VehicleAccessLive.deniesMount(this.unit, this.targetVehicle)) {
            cancelBoarding(CancelReason.NOT_OWNED);
            return;
        }

        // Stuck in a crowd, or it can't be reached at all.
        if (++this.boardingTicks > MAX_BOARDING_TICKS) {
            cancelBoarding(CancelReason.TIMEOUT);
            return;
        }
        if (isFull(this.targetVehicle)) { // filled up while we walked over
            cancelBoarding(CancelReason.FULL);
            return;
        }
        if (LockItem.blocksNpc(this.targetVehicle, this.unit)) {
            cancelBoarding(CancelReason.GONE);
            return;
        }

        this.unit.getLookControl().setLookAt(this.targetVehicle, 30F, 30F);

        if (sceneTick()) return;

        double distSq = this.unit.distanceToSqr(this.targetVehicle);
        // Navigation can finish just short of a large vehicle's hull; treat "path done and
        // already within 6 blocks" as close enough to board rather than stalling.
        boolean navStuck = this.unit.getNavigation().isDone() && distSq <= NAV_STUCK_DISTANCE_SQ;

        if (distSq <= MOUNT_DISTANCE * MOUNT_DISTANCE || navStuck) {
            // Passenger-only order: never take the wheel, and never board ahead of the player.
            // SBW's driver is just the FIRST passenger, so boarding an empty hull would make this
            // unit the driver. Wait beside it until the owning player presses "board my vehicle"
            // from a seat in THIS hull (PacketClearBoarding) — giving them first pick of seat —
            // and only then pile in; MAX_BOARDING_TICKS still bounds the wait.
            if (boarder().tacz_sewv$isPassengerOnly() && !boarder().tacz_sewv$isBoardCleared()) {
                return;
            }
            // A refused mount (seat raced away, another mod cancelled it) keeps the order:
            // the full-vehicle check above and the timeout still bound the retries.
            mountNow(this.targetVehicle);
        } else if (this.unit.getNavigation().isDone() && this.boardingTicks % REPATH_INTERVAL == 0) {
            // Throttled: an unreachable vehicle leaves navigation "done" every tick, which
            // would otherwise force a full repath every tick until the timeout.
            NavBudget.moveTo(this.unit, this.targetVehicle, 1.0);
        }
    }

    /**
     * The animated path (interactive_animation and Superb Warfare: Boarding installed, a still hull, a
     * player watching): walk to where the boarding mod's climb begins, then play it from there. The scene
     * pauses this unit's AI, and the mount runs off its marker. Answers false to leave the tick to the
     * plain mount.
     */
    private boolean sceneTick() {
        VehicleEntity v = this.targetVehicle;
        if (this.plainHullId == v.getId() || !IaCompat.boardingAvailable()) return false;
        if (this.unit.distanceToSqr(v) > PLAN_RANGE * PLAN_RANGE) {
            this.scenePlan = null;
            return false;
        }
        if (this.scenePlan == null || ++this.scenePlanAge >= ENTRY_REPATH_INTERVAL) {
            CommanderSeating.install(v);
            boolean first = this.scenePlan == null;
            this.scenePlan = BoardingPlanner.plan(this.unit, v);
            this.scenePlanAge = 0;
            if (first) this.sceneWalkTicks = 0;
            if (this.scenePlan == null) return goPlain(v, BoardingPlanner.lastRefusal());
        }
        Vec3 start = BoardingMotion.approachWorld(v, this.scenePlan);
        double dx = start.x - this.unit.getX();
        double dz = start.z - this.unit.getZ();
        double d2 = dx * dx + dz * dz;
        boolean stopped = this.unit.getNavigation().isDone();
        if (d2 <= BoardingMotion.START_REACH * BoardingMotion.START_REACH
                || (stopped && d2 <= START_SLACK * START_SLACK)) {
            if (boarder().tacz_sewv$isPassengerOnly() && !boarder().tacz_sewv$isBoardCleared()) return true;
            // Someone is climbing in already: wait at the start, then plan for whatever seat is left.
            if (IaCompat.boardingOnto(v)) return waitTurn();
            // Replanned from where the unit actually stands, as the boarding mod does at its mount.
            CommanderSeating.install(v);
            BoardingMotion.Plan fresh = BoardingPlanner.plan(this.unit, v);
            this.scenePlan = null;
            if (fresh == null) return goPlain(v, BoardingPlanner.lastRefusal());
            Vec3 freshStart = BoardingMotion.approachWorld(v, fresh);
            double fx = freshStart.x - this.unit.getX();
            double fz = freshStart.z - this.unit.getZ();
            if (fx * fx + fz * fz > START_SLACK * START_SLACK) {
                // The seat left over gets in elsewhere: walk there first.
                this.scenePlan = fresh;
                this.scenePlanAge = 0;
                this.sceneWalkTicks = 0;
                NavBudget.moveTo(this.unit, freshStart.x, freshStart.y, freshStart.z, 1.0);
                return true;
            }
            IaCompat.Result result = IaCompat.board(this.unit, v, fresh, () -> mountNextTick(v));
            if (result == IaCompat.Result.BUSY) return waitTurn();
            if (result != IaCompat.Result.PLAYING) return goPlain(v, "scene refused");
            // One scene per order: if it ends without a mount, the retry is plain.
            this.plainHullId = v.getId();
            this.unit.getNavigation().stop();
            LOGGER.info("[sewv] crew boarding: unit {} climbs {} ({})", this.unit.getId(),
                    v.getType().getDescriptionId(), fresh.clip());
            return true;
        }
        if (++this.sceneWalkTicks > START_WALK_LIMIT && stopped) {
            return goPlain(v, String.format("start unreachable, %.1f blocks off", Math.sqrt(d2)));
        }
        if (stopped || this.scenePlanAge == 0) {
            NavBudget.moveTo(this.unit, start.x, start.y, start.z, 1.0);
        }
        return true;
    }

    /** Holds at the climb's start while the hull is in someone else's scene; the order timeout still applies. */
    private boolean waitTurn() {
        this.unit.getNavigation().stop();
        this.sceneWalkTicks = 0;
        return true;
    }

    private boolean goPlain(VehicleEntity v, String why) {
        this.plainHullId = v.getId();
        this.scenePlan = null;
        LOGGER.info("[sewv] crew boarding: unit {} mounts {} plainly ({})", this.unit.getId(),
                v.getType().getDescriptionId(), why);
        return false;
    }

    /** Mount on the tick after the scene's marker, so the scene is no longer placing the body. */
    private void mountNextTick(VehicleEntity v) {
        MinecraftServer server = this.unit.getServer();
        if (server == null) return;
        server.tell(new TickTask(server.getTickCount() + 1, () -> {
            if (!this.unit.isAlive() || !v.isAlive() || this.unit.getVehicle() != null) return;
            if (!boarder().tacz_sewv$isBoarding() || boarder().tacz_sewv$getMountTargetId() != v.getId()) return;
            mountNow(v);
        }));
    }

    private boolean mountNow(VehicleEntity v) {
        CommanderSeating.install(v);
        if (!this.unit.startRiding(v)) return false;
        this.plainHullId = -1;
        // Clear the order so it doesn't loop, or re-board after a dismount.
        boarder().tacz_sewv$setBoarding(false);
        boarder().tacz_sewv$setMountTargetId(-1);
        boarder().tacz_sewv$setPassengerOnly(false);
        boarder().tacz_sewv$setBoardCleared(false);
        this.unit.getNavigation().stop();
        TankSpawner.maybeStockFactionBoardAmmo(v, this.unit);
        return true;
    }

    @Override
    public void stop() {
        this.scenePlan = null;
        // The order deliberately survives: stop() fires on any interruption and the unit
        // still wants to board. It's dropped by the timeout, an unusable target, or a bail-out.
        this.unit.getNavigation().stop();
        this.boardingTicks = 0;
    }

    private void cancelBoarding(CancelReason reason) {
        boarder().tacz_sewv$setBoarding(false);
        boarder().tacz_sewv$setMountTargetId(-1);
        boarder().tacz_sewv$setPassengerOnly(false);
        boarder().tacz_sewv$setBoardCleared(false);
        this.targetVehicle = null;
        this.plainHullId = -1;
        notifyOwner(reason);
    }

    private void notifyOwner(CancelReason reason) {
        if (!(this.unit instanceof PmcUnitEntity pmc)) return;
        UUID ownerId = pmc.getOwnerUUID();
        if (ownerId == null) return;
        if (!(this.unit.level() instanceof ServerLevel level)) return;
        ServerPlayer owner = level.getServer().getPlayerList().getPlayer(ownerId);
        if (owner == null) return;

        long now = level.getGameTime();
        Long last = LAST_CANCEL_FEEDBACK.get(ownerId);
        if (last != null) {
            if (now - last < CANCEL_FEEDBACK_COOLDOWN) return;
            LAST_CANCEL_FEEDBACK.remove(ownerId, last);
        }
        LAST_CANCEL_FEEDBACK.put(ownerId, now);

        OrderReport.fail(owner, switch (reason) {
            case FULL -> OrderFailure.VEHICLE_FULL;
            case WRECKED -> OrderFailure.VEHICLE_WRECKED;
            case TIMEOUT -> OrderFailure.UNREACHABLE;
            case GONE -> OrderFailure.VEHICLE_GONE;
            case PLAYER_ONLY -> OrderFailure.VEHICLE_PLAYER_ONLY;
            case NOT_OWNED -> OrderFailure.VEHICLE_NOT_OWNED;
        }, this.unit);
    }

    private static boolean isFull(VehicleEntity v) {
        return v.getPassengers().size() >= v.getMaxPassengers();
    }
}
