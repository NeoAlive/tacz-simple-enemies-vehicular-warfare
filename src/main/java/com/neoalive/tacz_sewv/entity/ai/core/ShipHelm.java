package com.neoalive.tacz_sewv.entity.ai.core;

import java.util.Set;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.compat.NeoArmsShipAccess;
import com.neoalive.tacz_sewv.config.EasyMode;
import com.neoalive.tacz_sewv.debug.SewvDiag;
import com.neoalive.tacz_sewv.entity.ai.navigation.ShipFootprint;
import com.neoalive.tacz_sewv.entity.ai.navigation.ShipVehicleNodeEvaluator;
import com.neoalive.tacz_sewv.entity.ai.sensor.ShipTerrainSensor;
import com.neoalive.tacz_sewv.entity.ai.support.WaterSupport;

/** Follows water routes with a short-horizon rollout of executable helm inputs. */
public final class ShipHelm {

    private static final ShipMotion.Control[] CONTROLS = {
            new ShipMotion.Control(1, 0, 1),
            new ShipMotion.Control(1, -1, 1),
            new ShipMotion.Control(1, 1, 1),
            new ShipMotion.Control(1, -1, 2),
            new ShipMotion.Control(1, 1, 2),
            new ShipMotion.Control(1, 0, 2),
            new ShipMotion.Control(-1, 0, 1),
            new ShipMotion.Control(-1, -1, 1),
            new ShipMotion.Control(-1, 1, 1),
            ShipMotion.Control.COAST
    };

    private static final int DRIVE_COMMIT_TICKS = 24;
    private static final int HOLD_COMMIT_TICKS = 5;
    /** The rollout is the costly part. Must stay under both commit times. */
    private static final int REPLAN_TICKS = 3;

    private static final int PATH_RECALC_COOLDOWN = 20;
    private static final int PATH_FAIL_COOLDOWN = 60;
    private static final int MAX_PATH_AGE_TICKS = 100;
    private static final double PATH_TARGET_DRIFT_SQ = 16.0;
    private static final double NODE_REACHED_SQ = 16.0;
    private static final int PATH_SEARCH_RANGE = 96;
    private static final int ROUTE_LEG = 64;
    private static final int PATH_SEARCH_VERTICAL = 8;

    private static final int STUCK_TICKS_THRESHOLD = 30;
    private static final double STUCK_MOVE_EPSILON_SQ = 0.01;
    private static final float STUCK_YAW_EPSILON_DEG = 1.0F;

    private final AbstractUnit unit;
    private final ShipTerrainSensor sensor;
    private final ShipVehicleNodeEvaluator nodeEvaluator = new ShipVehicleNodeEvaluator();
    private final PathFinder pathFinder = new PathFinder(this.nodeEvaluator, 512);

    private Entity vehicle;
    private VehicleEntity sbw;
    private HullInput input;

    private Path currentPath;
    private int pathRecalcCooldown;
    private int pathAge;
    private long pathWaitingSince = Long.MIN_VALUE;
    private BlockPos lastPathTarget;
    private BlockPos routeTarget;

    private ShipMotion.Control lastControl = ShipMotion.Control.COAST;
    private long planTick = Long.MIN_VALUE;
    private boolean planHold;

    private Vec3 lastStuckPos;
    private float lastStuckYaw;
    private int stuckTicks;

    public ShipHelm(AbstractUnit unit) {
        this.unit = unit;
        this.sensor = new ShipTerrainSensor();
    }

    public void attach(VehicleEntity v) {
        if (this.vehicle != v) clear();
        if (this.input == null) this.input = new SbwHullInput(v);
        this.vehicle = v;
        this.sbw = v;
    }

    /** A boat that is not an SBW hull: steering through {@code in}, size from {@code p}. */
    public void attach(Entity hull, HullInput in) {
        if (this.vehicle != hull) clear();
        this.vehicle = hull;
        this.sbw = null;
        this.input = in;
    }

    /** Age the path throttles. Call once per game tick before any steering. */
    public void tickTimers() {
        if (this.pathRecalcCooldown > 0) this.pathRecalcCooldown--;
        this.pathAge++;
    }

    /** Open the range: drive to a standoff point on water rather than backing away blindly. */
    public void openDistance(BlockPos from, double radius) {
        BlockPos out = VehicleTargeting.computeStandoffPoint(this.vehicle, this.input::forwardDirection,
                from, radius, 0.0);
        BlockPos wet = WaterSupport.projectToWater(this.unit.level(), out);
        navigateTo(wet != null ? wet : out);
    }

    public void navigateTo(BlockPos dest) {
        navigateTo(dest, Double.NaN);
    }

    /** Desired heading is vanilla yaw in radians, applied during the final approach. */
    public void navigateTo(BlockPos dest, double heading) {
        if (updateStuck() && this.sbw != null && this.vehicle.onGround()
                && !this.vehicle.isInWater() && !this.vehicle.isUnderWater()) {
            com.neoalive.tacz_sewv.entity.ai.support.TowRecoverySupport.onBeachedStuck(this.sbw);
        }

        BlockPos steer = getSteerTarget(dest);
        if (steer == null) {
            stopEngines();
            return;
        }
        steer(steer.getX() + 0.5, steer.getZ() + 0.5, steer.equals(dest) ? heading : Double.NaN, false);
    }

    private void steer(double x, double z, double terminalHeading, boolean hold) {
        if (this.sbw != null && NeoArmsShipAccess.isStaticMode(this.sbw)) {
            this.sensor.clear();
            this.input.release();
            this.planTick = Long.MIN_VALUE;
            return;
        }

        long now = this.vehicle.level().getGameTime();
        if (this.planTick != Long.MIN_VALUE && this.planHold == hold
                && now >= this.planTick && now < this.planTick + REPLAN_TICKS) {
            applyControl(now);
            return;
        }
        this.planTick = now;
        this.planHold = hold;

        ShipMotion motion = ShipMotion.of(this.vehicle);
        ShipMotion.State start = motion.observe(this.vehicle);
        double drift = motion.driftDistance(start);
        ShipFootprint footprint = ShipFootprint.of(this.vehicle);
        int horizon = Mth.clamp((int) Math.ceil(34 + footprint.radius() * 0.35 + drift), 34, 64);
        boolean avoid = this.sensor.enabled();
        if (avoid) {
            this.sensor.begin(this.vehicle, horizon, Math.max(drift, horizon * motion.ahead()));
            if (!hold) {
                Vec3 passing = this.sensor.passingTarget(x, z);
                if (passing.x != x || passing.z != z) terminalHeading = Double.NaN;
                x = passing.x;
                z = passing.z;
            }
        }
        double distance = Math.hypot(x - start.x(), z - start.z());

        ShipMotion.Control best = ShipMotion.Control.COAST;
        int longestClear = -1;
        double bestScore = -Double.MAX_VALUE;
        for (ShipMotion.Control command : CONTROLS) {
            ShipMotion.State next = start;
            int clear = 0;
            double preference = 0;
            for (int tick = 0; tick < horizon; tick++) {
                // Commit briefly and account for residual thrust after releasing the keys.
                ShipMotion.Control input = tick < (hold ? HOLD_COMMIT_TICKS : DRIVE_COMMIT_TICKS) ? command : ShipMotion.Control.COAST;
                ShipMotion.State previous = next;
                next = motion.advance(previous, input, now + tick);
                if (avoid && !sweepClear(previous, next, footprint.radius(), tick)) break;
                clear++;
                if (avoid && tick == 6) preference = this.sensor.reciprocalCost(next.vx(), next.vz());
            }
            double score = distance - Math.hypot(x - next.x(), z - next.z());
            double bearing = Math.atan2(start.x() - x, z - start.z());
            if (Double.isFinite(terminalHeading)) {
                double blend = Mth.clamp(1.0 - distance / Math.max(12, footprint.radius()), 0, 1);
                bearing += wrap(terminalHeading - bearing) * blend;
            }
            if (!hold) score -= Math.abs(wrap(bearing - next.yaw())) * (command.gear() < 0 ? 1.8 : 2.5);
            if (hold) score -= Math.hypot(next.vx(), next.vz()) * 4 + Math.abs(next.power()) * 3;
            score -= preference * 6;
            if (command.gear() < 0) score -= 0.35;
            if (command.rudder() != 0) score -= 0.12;
            if (command.equals(this.lastControl)) score += 0.18;
            if (clear > longestClear || (clear == longestClear && score > bestScore)) {
                best = command;
                longestClear = clear;
                bestScore = score;
            }
        }
        if (longestClear == 0) best = ShipMotion.Control.COAST;
        this.lastControl = best;
        int gear = applyControl(now);
        if (avoid && now % 20 == 0 && SewvDiag.shipPathingVerbose()
                && this.vehicle.level() instanceof ServerLevel level) {
            this.sensor.showFootprint(level);
            drawTrajectory(level, motion, start, best, now, longestClear, hold);
            SewvDiag.ship("helm vehicle={} clear={}/{} gear={} rudder={} beam={} bow={} stern={}",
                    this.vehicle.getId(), longestClear, horizon, gear, best.rudder(),
                    footprint.halfBeam() * 2, footprint.bow(), footprint.stern());
        }
    }

    private int applyControl(long now) {
        int gear = this.lastControl.gearAt(now);
        this.input.setInputs(gear > 0, gear < 0, this.lastControl.rudder() > 0, this.lastControl.rudder() < 0);
        return gear;
    }

    private void drawTrajectory(ServerLevel level, ShipMotion motion, ShipMotion.State state,
                                ShipMotion.Control command, long now, int clear, boolean hold) {
        for (int step = 0; step < Math.min(clear, 24); step++) {
            state = motion.advance(state, step < (hold ? HOLD_COMMIT_TICKS : DRIVE_COMMIT_TICKS) ? command : ShipMotion.Control.COAST, now + step);
            if (step % 4 == 3) {
                level.sendParticles(ParticleTypes.END_ROD, state.x(), this.vehicle.getY() + 0.6,
                        state.z(), 1, 0, 0, 0, 0);
            }
        }
    }

    private boolean sweepClear(ShipMotion.State from, ShipMotion.State to, double radius, int tick) {
        double tipTravel = Math.hypot(to.x() - from.x(), to.z() - from.z())
                + Math.abs(to.yaw() - from.yaw()) * radius;
        int steps = Math.max(1, (int) Math.ceil(tipTravel / 0.5));
        for (int step = 1; step <= steps; step++) {
            double t = (double) step / steps;
            if (!this.sensor.clear(Mth.lerp(t, from.x(), to.x()), Mth.lerp(t, from.z(), to.z()),
                    Mth.lerp(t, from.yaw(), to.yaw()), tick + t)) return false;
        }
        return true;
    }

    private static double wrap(double radians) {
        return Math.IEEEremainder(radians, Math.PI * 2);
    }

    private BlockPos getSteerTarget(BlockPos dest) {
        double drift = this.lastPathTarget == null ? Double.MAX_VALUE : this.lastPathTarget.distSqr(dest);
        boolean stale = this.currentPath == null
                || this.currentPath.isDone()
                || this.pathAge > EasyMode.pathCadence(this.unit, MAX_PATH_AGE_TICKS)
                || drift > PATH_TARGET_DRIFT_SQ;

        if (stale && this.pathRecalcCooldown <= 0) refreshRoute(dest);

        int half = ShipVehicleNodeEvaluator.halfFootprint(this.vehicle);
        while (this.currentPath != null && !this.currentPath.isDone()) {
            BlockPos node = this.currentPath.getNextNodePos().offset(half, 0, half);
            double distSq = this.vehicle.distanceToSqr(
                    node.getX() + 0.5, this.vehicle.getY(), node.getZ() + 0.5);
            if (distSq >= NODE_REACHED_SQ) return lookAheadOnStraight(half);
            this.currentPath.advance();
        }
        return this.currentPath != null && this.currentPath.canReach()
                && dest.equals(this.lastPathTarget) && dest.atY(this.routeTarget.getY()).closerThan(this.routeTarget, 3) ? dest : null;
    }

    private void refreshRoute(BlockPos dest) {
        if (!PathBudget.tryAcquire(this.unit.level(), this.pathWaitingSince, false)) {
            if (this.pathWaitingSince == Long.MIN_VALUE) this.pathWaitingSince = this.unit.level().getGameTime();
            return;
        }
        this.pathWaitingSince = Long.MIN_VALUE;
        recomputePath(dest);
        this.lastPathTarget = dest;
        this.pathAge = 0;
        this.pathRecalcCooldown = EasyMode.pathCadence(this.unit,
                this.currentPath == null ? PATH_FAIL_COOLDOWN : PATH_RECALC_COOLDOWN);
    }

    private BlockPos lookAheadOnStraight(int shift) {
        Path path = this.currentPath;
        int first = path.getNextNodeIndex();
        BlockPos head = path.getNodePos(first);
        if (first + 1 >= path.getNodeCount()) return head.offset(shift, 0, shift);
        BlockPos direction = path.getNodePos(first + 1).subtract(head);
        int limit = Mth.clamp((int) Math.ceil(ShipFootprint.of(this.vehicle).radius()), 4, 12);
        BlockPos end = head;
        for (int i = first + 1; i < path.getNodeCount() && i <= first + limit; i++) {
            BlockPos next = path.getNodePos(i);
            if (!next.subtract(end).equals(direction)) break;
            end = next;
        }
        return end.offset(shift, 0, shift);
    }

    private void recomputePath(BlockPos target) {
        BlockPos origin = this.vehicle.blockPosition();
        double dx = target.getX() - origin.getX();
        double dz = target.getZ() - origin.getZ();
        double scale = Math.min(1.0, ROUTE_LEG / Math.max(1, Math.hypot(dx, dz)));
        int half = ShipVehicleNodeEvaluator.halfFootprint(this.vehicle);
        this.routeTarget = BlockPos.containing(origin.getX() + dx * scale + 0.5,
                origin.getY(), origin.getZ() + dz * scale + 0.5);
        Integer surface = WaterSupport.navigationY(this.unit.level(), origin);
        BlockPos corner = this.routeTarget.atY(surface == null ? origin.getY() - 1 : surface).offset(-half, 0, -half);
        PathNavigationRegion region = new PathNavigationRegion(
                this.unit.level(),
                origin.offset(-PATH_SEARCH_RANGE, -PATH_SEARCH_VERTICAL, -PATH_SEARCH_RANGE),
                origin.offset(PATH_SEARCH_RANGE, PATH_SEARCH_VERTICAL, PATH_SEARCH_RANGE));
        this.currentPath = this.pathFinder.findPath(
                region, this.unit, Set.of(corner), PATH_SEARCH_RANGE, 1, 1.0F);
    }

    /** No headway and no swing while under power — aground or fouled. */
    private boolean updateStuck() {
        Vec3 pos = this.vehicle.position();
        float yaw = this.vehicle.getYRot();
        boolean moved = this.lastStuckPos == null
                || pos.distanceToSqr(this.lastStuckPos) > STUCK_MOVE_EPSILON_SQ
                || Math.abs(Mth.degreesDifference(yaw, this.lastStuckYaw)) > STUCK_YAW_EPSILON_DEG;
        if (moved) {
            this.lastStuckPos = pos;
            this.lastStuckYaw = yaw;
            this.stuckTicks = 0;
            return false;
        }
        return ++this.stuckTicks > STUCK_TICKS_THRESHOLD;
    }

    public void clearRecovery() {
        this.stuckTicks = 0;
        this.lastStuckPos = null;
    }

    /** Bleed residual way before releasing the helm. */
    public void stopEngines() {
        ShipMotion motion = ShipMotion.of(this.vehicle);
        if (!this.sensor.enabled()) {
            this.sensor.clear();
            this.input.release();
            return;
        }
        if (motion.driftDistance(motion.observe(this.vehicle)) < 0.2) {
            this.input.release();
            return;
        }
        steer(this.vehicle.getX(), this.vehicle.getZ(), Double.NaN, true);
    }

    public void releaseInputs() {
        this.input.release();
    }

    /** Forget the hull entirely, for a crew leaving its seat. */
    public void clear() {
        this.vehicle = null;
        this.sbw = null;
        this.input = null;
        this.currentPath = null;
        this.lastPathTarget = null;
        this.routeTarget = null;
        this.pathRecalcCooldown = 0;
        this.pathWaitingSince = Long.MIN_VALUE;
        this.pathAge = 0;
        this.stuckTicks = 0;
        this.lastStuckPos = null;
        this.lastControl = ShipMotion.Control.COAST;
        this.planTick = Long.MIN_VALUE;
        this.sensor.clear();
    }
}
