package com.neoalive.tacz_sewv.entity.ai.core;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.debug.PathingPerf;
import com.neoalive.tacz_sewv.debug.SewvDiag;
import com.neoalive.tacz_sewv.entity.ai.maneuver.GearChoice;

/**
 * Reverse gear and range holding for one {@link VehicleDriver}: when to back up rather than turn
 * round ({@link GearChoice}), how to drive astern, and how a crew holding a standoff ring keeps its
 * bow on the threat. The driver owns it and still owns the hull; this reads the hull through it,
 * since a driver is re-attached to other hulls over its life.
 *
 * <p>A retreat or a range hold names its threat for the tick through {@link #arm}, one {@link Hold}
 * at a time. The range hold is read only on the tick it was armed; the front-arc bias also one tick
 * after, as before.
 */
final class Gearbox {

    /** What the driver was told to do about a threat on the tick it was armed. */
    enum Hold { NONE, RETREAT, OPEN_RANGE }

    private static final double GEAR_DEST_DRIFT = 4.0;
    private static final int GEAR_RESCORE_TICKS = 10;
    private static final int GEAR_LEG_HARD_CAP = 300;
    private static final double FRONT_BIAS_BASE = 0.3;
    /** A tracked hull holding bow-on starts turning past this, so a target crossing in front does not keep it hunting. */
    private static final double BOW_ON_ENTER_RAD = Math.toRadians(30.0);
    private static final double CLOSING_ALPHA = 0.3;
    /** Back off only while the threat closes slower than this share of our own top speed astern. */
    private static final double CLOSING_OUTPACE = 0.9;
    private static final double FRONT_ARC_RAD = Math.toRadians(60.0);

    private final VehicleDriver d;

    // The decision is latched per destination in both gears, so a hull turning round for 60-200
    // ticks decides once; only a reverse is re-scored.
    private GearChoice.Gear gear = GearChoice.Gear.FORWARD;
    private BlockPos gearDest;
    private long gearRescoreAt;
    private int gearLegTicks;
    private int gearLegCap;
    private int gearCooldown;
    private int sternTurn;
    private BlockPos gearGoal;

    private Hold hold = Hold.NONE;
    private BlockPos holdThreat;
    private long holdAt = Long.MIN_VALUE;
    /** Holding a range drives only to where the caller lets go, not all the way to the ring. */
    private double holdLegLimit = Double.NaN;

    private boolean bowOnTurning;
    private Entity closingTracked;
    private Vec3 closingLastPos;
    private long closingLastAt;
    private double closingSpeed;

    Gearbox(VehicleDriver d) {
        this.d = d;
    }

    void tickTimers() {
        if (this.gearCooldown > 0) this.gearCooldown--;
    }

    /** Back to forward gear with nothing latched, for a soft clear of the driver. */
    void reset() {
        this.gear = GearChoice.Gear.FORWARD;
        this.gearDest = null;
        this.gearLegTicks = 0;
        this.gearCooldown = 0;
        this.sternTurn = 0;
    }

    boolean inReverse() {
        return this.gear == GearChoice.Gear.REVERSE;
    }

    /** Where the current drive is headed; the gear choice costs the route to it. */
    void setGoal(BlockPos goal) {
        this.gearGoal = goal;
    }

    /** Name this tick's threat: a retreat, or a range hold that backs off at most {@code legLimit}. */
    void arm(Hold mode, BlockPos threat, double legLimit, long now) {
        this.hold = mode;
        this.holdThreat = threat;
        this.holdAt = now;
        if (mode == Hold.OPEN_RANGE) this.holdLegLimit = legLimit;
    }

    /** The hulls and states the gear choice applies to; outside them driving is exactly as before. */
    boolean eligible() {
        return reverseGearEnabled() && this.d.sbw() != null
                && (this.d.hull().isTracked() || this.d.hull().isWheeled()) && !this.d.vehicle().isInFluidType();
    }

    /** A range hold is steering this tick, on a hull the gear choice applies to. */
    boolean holdingRangeOnly() {
        return this.hold == Hold.OPEN_RANGE && this.holdAt == this.d.vehicle().level().getGameTime() && eligible()
                && this.holdThreat != null;
    }

    BlockPos threat() {
        return this.holdThreat;
    }

    /** The threat's speed toward this hull, smoothed, against this hull's own top speed astern. */
    boolean threatOutpacesReverse(Entity threatHull, long now) {
        if (threatHull == null || threatHull.isRemoved()) {
            this.closingTracked = null;
            return false;
        }
        Vec3 pos = threatHull.position();
        if (threatHull != this.closingTracked || this.closingLastPos == null || now - this.closingLastAt > 5
                || now <= this.closingLastAt) {
            this.closingTracked = threatHull;
            this.closingLastPos = pos;
            this.closingLastAt = now;
            this.closingSpeed = 0.0;
            return false;
        }
        double dt = now - this.closingLastAt;
        Entity vehicle = this.d.vehicle();
        double ux = vehicle.getX() - pos.x;
        double uz = vehicle.getZ() - pos.z;
        double len = Math.sqrt(ux * ux + uz * uz);
        if (len > 1.0E-3) {
            double sample = ((pos.x - this.closingLastPos.x) * ux + (pos.z - this.closingLastPos.z) * uz) / (len * dt);
            this.closingSpeed += CLOSING_ALPHA * (sample - this.closingSpeed);
        }
        this.closingLastPos = pos;
        this.closingLastAt = now;
        HullFacts hull = this.d.hull();
        double vBack = HullPace.backward(hull.pace(), hull.forwardRate(), hull.backwardRate());
        return vBack > 0.0 && this.closingSpeed >= CLOSING_OUTPACE * vBack;
    }

    /**
     * Hold still facing {@code threat}. A tracked hull pivots onto it (enters past {@link #BOW_ON_ENTER_RAD},
     * settles inside the facing deadband, so a crossing target does not keep it hunting); a wheeled hull cannot
     * turn in place and simply holds.
     */
    void bowOn(BlockPos threat) {
        Entity vehicle = this.d.vehicle();
        HullInput input = this.d.input();
        Vec3 to = new Vec3(threat.getX() + 0.5 - vehicle.getX(), 0, threat.getZ() + 0.5 - vehicle.getZ());
        if (!this.d.hull().isTracked() || to.lengthSqr() < 1.0E-4) {
            this.bowOnTurning = false;
            this.d.stop();
            return;
        }
        double angle = VehicleTargeting.signedAngleTo(input.forwardDirection().normalize(), to.normalize());
        if (!this.bowOnTurning && Math.abs(angle) > BOW_ON_ENTER_RAD) this.bowOnTurning = true;
        if (this.bowOnTurning && Math.abs(angle) < VehicleDriver.FACING_DEADBAND_RAD) this.bowOnTurning = false;
        if (this.bowOnTurning) {
            input.setInputs(false, false, angle > 0, angle < 0);
        } else {
            this.d.stop();
        }
    }

    /**
     * Drive this tick astern when {@link GearChoice} says that arrives sooner than turning round.
     * True when the inputs are set. {@code travel} is the clear bearing the fan chose, which is a
     * travel direction, not a facing, so it holds astern as well.
     */
    boolean tick(Vec3 travel) {
        if (!eligible() || this.gearGoal == null) {
            if (this.gear == GearChoice.Gear.REVERSE) drop("gated", false);
            return false;
        }
        Entity vehicle = this.d.vehicle();
        Vector3f forward = this.d.input().forwardDirection().normalize();
        double theta = VehicleTargeting.signedAngleTo(forward, travel);
        BlockPos goal = this.gearGoal;
        double toGoal = Math.sqrt(this.d.horizontalDistSq(goal));
        boolean sameDest = this.gearDest != null
                && this.gearDest.distSqr(goal) <= sq(Math.max(GEAR_DEST_DRIFT, 0.2 * toGoal));
        long now = vehicle.level().getGameTime();

        if (this.gear == GearChoice.Gear.REVERSE) {
            if (!sameDest) {
                drop("destMoved", false);
            } else if (++this.gearLegTicks > this.gearLegCap) {
                drop("legCap", true);
                return false;
            } else if (now >= this.gearRescoreAt) {
                this.gearRescoreAt = now + GEAR_RESCORE_TICKS;
                if (decide(theta, travel, goal, true).gear() != GearChoice.Gear.REVERSE) {
                    drop("rescored", false);
                    return false;
                }
            }
        }
        if (this.gear != GearChoice.Gear.REVERSE) {
            if (Math.abs(theta) <= GearChoice.CONSULT_MIN_RAD) {
                this.gearDest = null; // past the decision: a later overshoot decides afresh
                return false;
            }
            if (this.gearCooldown > 0 || sameDest) return false;
            GearChoice.Result r = decide(theta, travel, goal, false);
            this.gearDest = goal;
            if (r.gear() != GearChoice.Gear.REVERSE) return false;
            this.gear = GearChoice.Gear.REVERSE;
            this.gearLegTicks = 0;
            this.gearLegCap = Math.min(GEAR_LEG_HARD_CAP, (int) Math.ceil(1.5 * r.costReverse()) + 20);
            this.gearRescoreAt = now + GEAR_RESCORE_TICKS;
            this.sternTurn = 0;
            PathingPerf.gearReverse++;
            if (SewvDiag.groundPathingVerbose()) {
                SewvDiag.pathing("gear REVERSE unit={}#{} vehicle={}#{} thetaDeg={} d={} dStar={} cFwd={} cRev={} cap={}",
                        this.d.unit().getClass().getSimpleName(), this.d.unit().getId(),
                        vehicle.getName().getString(), vehicle.getId(),
                        Math.toDegrees(theta), this.d.remainingPathLength(goal), r.breakEven(),
                        r.costForward(), r.costReverse(), this.gearLegCap);
            }
        }

        Vec3 stern = new Vec3(-forward.x, 0, -forward.z);
        var sensor = this.d.sensor();
        if (sensor.enabled() && (!sensor.headingClear(stern, sensor.lookahead())
                || sensor.maneuverMustYield(VehicleDriver.RUN_YIELD_TICKS))) {
            drop("sternBlocked", true);
            this.d.stop();
            return true;
        }
        driveSternOnto(travel, forward);
        return true;
    }

    private GearChoice.Result decide(double theta, Vec3 travel, BlockPos goal, boolean latched) {
        long t0 = System.nanoTime();
        HullFacts hull = this.d.hull();
        double s = hull.turnSteeringSpeed();
        double speed = this.d.vehicle().getDeltaMovement().horizontalDistance();
        HullPace.Rec pace = hull.pace();
        double leg = this.d.remainingPathLength(goal);
        if (holdingRangeThisTick() && this.holdLegLimit >= 0.0) {
            leg = Math.min(leg, this.holdLegLimit);
        }
        GearChoice.Result r = GearChoice.decide(new GearChoice.Input(theta, leg,
                HullPace.forward(pace, hull.forwardRate()),
                HullPace.backward(pace, hull.forwardRate(), hull.backwardRate()),
                Double.NaN, Double.NaN, hull.isTracked(), s, false, speed, reverseMaxBlocks(), latched,
                frontBias(travel)));
        PathingPerf.gearNanos += System.nanoTime() - t0;
        PathingPerf.gearCalls++;
        return r;
    }

    private boolean holdingRangeThisTick() {
        return this.hold == Hold.OPEN_RANGE && this.holdAt == this.d.vehicle().level().getGameTime();
    }

    /**
     * Share of the astern cost forgiven for keeping the bow on a retreat's threat: only while a retreat is
     * running this tick, and only when the leg astern keeps the threat within the frontal arc. Neutral
     * doctrine gets {@link #FRONT_BIAS_BASE}; preserving crews more, bold ones less.
     */
    private double frontBias(Vec3 travel) {
        BlockPos threat = this.holdThreat;
        Entity vehicle = this.d.vehicle();
        if (this.hold == Hold.NONE || threat == null || vehicle.level().getGameTime() - this.holdAt > 1) return 0.0;
        Vec3 toThreat = new Vec3(threat.getX() + 0.5 - vehicle.getX(), 0, threat.getZ() + 0.5 - vehicle.getZ());
        if (toThreat.lengthSqr() < 1.0E-6) return 0.0;
        Vector3f bowAstern = new Vector3f((float) -travel.x, 0, (float) -travel.z);
        if (Math.abs(VehicleTargeting.signedAngleTo(bowAstern, toThreat.normalize())) > FRONT_ARC_RAD) return 0.0;
        return FRONT_BIAS_BASE * com.neoalive.tacz_sewv.entity.ai.utility.DoctrineKnobs.frontBiasScale(
                com.neoalive.tacz_sewv.entity.ai.utility.Doctrine.forCrew(this.d.unit()));
    }

    /** Hold the back key and turn the stern onto {@code travel}. Astern the bow swing inverts against the key. */
    private void driveSternOnto(Vec3 travel, Vector3f forward) {
        Vector3f stern = new Vector3f(-forward.x, 0, -forward.z);
        double phi = VehicleTargeting.signedAngleTo(stern, travel);
        boolean aligned = Math.abs(phi) < VehicleDriver.FACING_DEADBAND_RAD;
        boolean swingLeft;
        if (this.sternTurn > 0) {
            swingLeft = phi > -VehicleDriver.REVERSE_FACE_HYSTERESIS_RAD;
        } else if (this.sternTurn < 0) {
            swingLeft = phi > VehicleDriver.REVERSE_FACE_HYSTERESIS_RAD;
        } else {
            swingLeft = phi > 0;
        }
        this.sternTurn = aligned ? 0 : (swingLeft ? 1 : -1);
        boolean keyLeft = !aligned && !swingLeft;
        boolean keyRight = !aligned && swingLeft;
        this.d.input().setInputs(false, this.d.underSpeedCap(), keyLeft, keyRight);
    }

    /** Back to forward gear, with a cooldown before the gear is consulted again when {@code cooldown}. */
    void drop(String why, boolean cooldown) {
        if (this.gear == GearChoice.Gear.REVERSE && SewvDiag.groundPathingVerbose()) {
            Entity vehicle = this.d.vehicle();
            SewvDiag.pathing("gear FORWARD unit={}#{} vehicle={}#{} why={} legTicks={} pos={}",
                    this.d.unit().getClass().getSimpleName(), this.d.unit().getId(),
                    vehicle.getName().getString(), vehicle.getId(), why, this.gearLegTicks,
                    vehicle.blockPosition());
        }
        this.gear = GearChoice.Gear.FORWARD;
        this.gearLegTicks = 0;
        this.sternTurn = 0;
        if (cooldown) this.gearCooldown = VehicleDriver.pathFailCooldown();
    }

    private static boolean reverseGearEnabled() {
        try {
            return SewvConfig.REVERSE_GEAR_ENABLED.get();
        } catch (Throwable unbaked) {
            return false;
        }
    }

    private static int reverseMaxBlocks() {
        try {
            return SewvConfig.REVERSE_MAX_BLOCKS.get();
        } catch (Throwable unbaked) {
            return 24;
        }
    }

    private static double sq(double v) {
        return v * v;
    }
}
