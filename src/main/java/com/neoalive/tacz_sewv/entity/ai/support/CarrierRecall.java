package com.neoalive.tacz_sewv.entity.ai.support;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.bridge.IVehicleBoarder;
import com.neoalive.tacz_sewv.config.SewvConfig;

/**
 * A ground carrier picks its squad back up once the target that made it dismount is gone. Owned by
 * the driver's {@code DriveVehicleGoal}, beside {@link DismountSequence}.
 *
 * <p>ARMED after a carrier dismount puts at least one RU/US man out. It waits for the origin target
 * to be dead, removed or unloaded and for the driver to hold no other target, then RECALLS: every
 * {@link #CHECK_TICKS} each dismount that is on foot, idle and inside {@code carrierRecallRadius}
 * gets an ordinary board order, and {@code BoardVehicleGoal} does the walking. The hull holds while
 * recalling. It ends when nobody is still coming, on a new target, or on {@code carrierRecallTimeoutTicks};
 * orders still walking to this hull are then cancelled so nobody chases a hull that drives off.
 *
 * <p>PMCs are never recalled: the player owns where they go. The IFV dismount never arms this.
 */
public final class CarrierRecall {

    private static final long CHECK_TICKS = 20L;
    /** An origin that outlives this keeps its dismounts out for good. */
    private static final long MAX_ARMED_TICKS = 6000L;

    private enum Phase { IDLE, ARMED, RECALLING }

    private Phase phase = Phase.IDLE;
    private int originId = -1;
    private int hullId = -1;
    private final List<Integer> squad = new ArrayList<>();
    private final Set<Integer> ordered = new HashSet<>();
    private long armedAt;
    private long startedAt;
    private long nextCheck;

    /** Note who went out. Merges with an earlier squad still out from the same hull. */
    public void arm(LivingEntity origin, List<Integer> exited, VehicleEntity hull, Level level) {
        if (origin == null || hull == null) return;
        if (this.phase == Phase.RECALLING) end(level);
        if (this.hullId != hull.getId()) this.squad.clear();
        for (int id : exited) {
            Entity e = level.getEntity(id);
            if (e instanceof AbstractUnit && !(e instanceof PmcUnitEntity) && !this.squad.contains(id)) {
                this.squad.add(id);
            }
        }
        if (this.squad.isEmpty()) {
            reset();
            return;
        }
        this.originId = origin.getId();
        this.hullId = hull.getId();
        this.armedAt = level.getGameTime();
        this.phase = Phase.ARMED;
    }

    /** True when the goal should run for this recall: a recall under way, or one ready to start. */
    public boolean pending(AbstractUnit driver, VehicleEntity hull) {
        if (this.phase == Phase.IDLE || hull == null || hull.getId() != this.hullId) return false;
        if (this.phase == Phase.RECALLING) return true;
        return originGone(driver.level()) && driver.getTarget() == null;
    }

    public boolean recalling() {
        return this.phase == Phase.RECALLING;
    }

    /** One driver tick. True while the hull must hold for the squad. */
    public boolean tick(AbstractUnit driver, VehicleEntity hull) {
        if (this.phase == Phase.IDLE) return false;
        Level level = driver.level();
        long now = level.getGameTime();
        if (hull.getId() != this.hullId) {
            abort(level);
            return false;
        }
        boolean hasTarget = driver.getTarget() != null && driver.getTarget().isAlive();
        if (this.phase == Phase.ARMED) {
            if (now - this.armedAt > MAX_ARMED_TICKS) {
                reset();
                return false;
            }
            if (!originGone(level) || hasTarget) return false;
            this.phase = Phase.RECALLING;
            this.startedAt = now;
            this.nextCheck = now;
        }
        if (hasTarget) {
            end(level);
            return false;
        }
        if (now < this.nextCheck) return true;
        this.nextCheck = now + CHECK_TICKS;

        double radius = SewvConfig.CARRIER_RECALL_RADIUS.get();
        int free = hull.getMaxPassengers() - hull.getPassengers().size();
        int stillComing = 0;
        for (int id : this.squad) {
            if (!(level.getEntity(id) instanceof AbstractUnit unit) || !unit.isAlive()) continue;
            if (unit.getVehicle() == hull) continue;
            IVehicleBoarder boarder = (IVehicleBoarder) unit;
            if (this.ordered.contains(id)) {
                if (boarder.tacz_sewv$isBoarding() && boarder.tacz_sewv$getMountTargetId() == hull.getId()) {
                    stillComing++;
                    free--;
                }
                continue;
            }
            boolean eligible = CarrierRules.recallEligible(true, unit.getVehicle() == null,
                    unit.getTarget() != null, unit.distanceToSqr(hull), radius, free > 0)
                    && !boarder.tacz_sewv$isBoarding();
            if (!eligible) continue;
            boarder.tacz_sewv$setMountTargetId(hull.getId());
            boarder.tacz_sewv$setPassengerOnly(false);
            boarder.tacz_sewv$setBoardCleared(false);
            boarder.tacz_sewv$setBoarding(true);
            this.ordered.add(id);
            stillComing++;
            free--;
        }
        int timeout = SewvConfig.CARRIER_RECALL_TIMEOUT_TICKS.get();
        if (CarrierRules.recallDone(stillComing, now, this.startedAt, timeout, false)) {
            end(level);
            return false;
        }
        return true;
    }

    /** Drop everything. Walk orders this recall wrote are cancelled. */
    public void abort(Level level) {
        if (this.phase == Phase.RECALLING) cancelOrders(level);
        reset();
    }

    /** Goal stop: a recall under way is cancelled, an armed one waits for the goal to come back. */
    public void onGoalStop(Level level) {
        if (this.phase == Phase.RECALLING) end(level);
    }

    private void end(Level level) {
        cancelOrders(level);
        reset();
    }

    private boolean originGone(Level level) {
        Entity e = level.getEntity(this.originId);
        return e == null || !e.isAlive() || e.isRemoved();
    }

    private void cancelOrders(Level level) {
        for (int id : this.ordered) {
            if (!(level.getEntity(id) instanceof AbstractUnit unit)) continue;
            if (unit.getVehicle() != null) continue;
            IVehicleBoarder boarder = (IVehicleBoarder) unit;
            if (boarder.tacz_sewv$getMountTargetId() != this.hullId) continue;
            boarder.tacz_sewv$setBoarding(false);
            boarder.tacz_sewv$setMountTargetId(-1);
        }
    }

    private void reset() {
        this.phase = Phase.IDLE;
        this.originId = -1;
        this.hullId = -1;
        this.squad.clear();
        this.ordered.clear();
    }
}
