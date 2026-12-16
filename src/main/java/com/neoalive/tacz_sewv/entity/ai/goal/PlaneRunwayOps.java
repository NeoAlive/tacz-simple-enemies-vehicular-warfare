package com.neoalive.tacz_sewv.entity.ai.goal;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.airport.AirportRegistry;
import com.neoalive.tacz_sewv.airport.RunwayTerrain;
import com.neoalive.tacz_sewv.airport.RunwayTower;
import com.neoalive.tacz_sewv.airport.RunwayTraffic;
import com.neoalive.tacz_sewv.airport.StaticCarrierAirports;
import com.neoalive.tacz_sewv.bridge.IHelicopterPilot;
import com.neoalive.tacz_sewv.compat.NeoArmsCarrierAccess;
import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.debug.SewvDiag;
import com.neoalive.tacz_sewv.entity.ai.plane.PlaneMode;
import com.neoalive.tacz_sewv.entity.ai.support.AirframeSupport;
import com.neoalive.tacz_sewv.util.LoadedTerrain;
import com.neoalive.tacz_sewv.wing.WingFlight;
import com.neoalive.tacz_sewv.wing.WingRuntime;
import com.neoalive.tacz_sewv.wing.ground.DepartureCheck;
import com.neoalive.tacz_sewv.wing.ground.FieldScan;
import com.neoalive.tacz_sewv.wing.ground.Runway;
import com.neoalive.tacz_sewv.wing.ground.RunwayProgress;
import com.neoalive.tacz_sewv.wing.ground.TaxiRoute;
import com.neoalive.tacz_sewv.wing.ground.TouchdownPlanner;
import com.neoalive.tacz_sewv.wing.guidance.GroundProcedures;
import com.neoalive.tacz_sewv.wing.guidance.LandingProcedures;
import com.neoalive.tacz_sewv.wing.guidance.WingProcedureId;
import com.neoalive.tacz_sewv.wing.guidance.WingSituation;
import com.neoalive.tacz_sewv.wing.physics.WingAirframe;
import com.neoalive.tacz_sewv.wing.physics.WingState;

/**
 * The strip side of a wing-flown aircraft: which runway it is on, whether the tower has let it onto
 * the lane, the stand it parks on and the route there, where it aims and whether the lane ahead is
 * clear, and the field search for a landing anywhere else. {@link DrivePlaneGoal#chooseMode} still
 * decides what the crew wants (take off, land, park); this turns that into a {@link WingSituation}
 * ground operation the flight stack flies, and closes the order (takeoff done, landed) when the
 * procedure says it has finished.
 */
final class PlaneRunwayOps {

    private enum Dep { NONE, WAIT, PUSHBACK, ROLL }

    private enum Arr { NONE, AIR, TAXI, TOW }

    /** Columns a field search may read per tick. */
    static final int FIELD_BUDGET = 512;
    /** Lane obstacles and the aim are re-read this often, ticks. */
    static final long REFRESH = 20;
    /** The departure hands over to free flight at this height, m. */
    static final double DEPARTED_AGL = 80.0;
    /** A departure is pushed back along the lane to this far from the threshold, m. */
    static final double LINEUP_ALONG = 6.0;
    /** Spacing between departures off one strip, ticks. */
    static final long DEPARTURE_GAP = 40;
    /** Height between holding aircraft over one spot, m (by entity id), so they never share a level. */
    static final double STACK_STEP = 15.0;
    /** An arrival with no aim point gives up after this long, ticks. */
    static final long NO_AIM_TICKS = 600;

    @Nullable private AirportRegistry.Airport airport;
    @Nullable private Runway rw;
    private long key;
    private Dep dep = Dep.NONE;
    private Arr arr = Arr.NONE;
    private double lineupX = Double.NaN, lineupZ = Double.NaN, lineupH = Double.NaN;
    /** The pushback's first leg: onto the lane beside the stand; NaN once done. */
    private double towX = Double.NaN, towZ = Double.NaN;
    @Nullable private TaxiRoute route;
    @Nullable private TouchdownPlanner.Aim aim;
    private boolean laneBlocked;
    private long refreshAt = Long.MIN_VALUE;
    @Nullable private FieldScan scan;
    @Nullable private FieldScan.Site field;
    private boolean fieldDone;
    private long noAimSince = Long.MIN_VALUE;
    /** A departure off open ground, queued with others on the same patch. */
    private boolean fieldTower;
    /** A ground reposition this close is a settle; anything further is a fallback and is logged. */
    private static final double SETTLE = 1.0;
    private final RunwayProgress progress = new RunwayProgress();
    private long blockedSince = -1, airborneSince = -1, localSince = -1, fullSince = -1, rollSince = -1;
    private double liftX, liftZ;
    private boolean released, assisted, diverted, climbRecovery;
    private long assistedAt;
    private int reserved = -1;
    private long retryAt;
    private double finalDistance;
    private RunwayTerrain terrain;

    /** A tower key for open ground: a 64 block cell, marked so it never meets a runway threshold's key. */
    private static long fieldKey(double x, double z) {
        return Long.MIN_VALUE | ((long) Math.floorDiv((int) Math.floor(x), 64) << 24) ^ (Math.floorDiv((int) Math.floor(z), 64) & 0xFFFFFFL);
    }

    void reset(VehicleEntity hull) {
        reset(hull, false);
    }

    private void reset(VehicleEntity hull, boolean keepReservation) {
        if (hull != null && (rw != null || fieldTower)) RunwayTower.release(hull.level(), key, hull.getId());
        if (hull != null && airport != null) {
            if (keepReservation) RunwayTraffic.endOperation(hull);
            else RunwayTraffic.finish(hull);
        }
        progress.reset();
        blockedSince = airborneSince = localSince = fullSince = rollSince = -1;
        released = assisted = diverted = climbRecovery = false;
        assistedAt = -1;
        lastPhase = null;
        routeIndex = 0;
        reserved = -1;
        retryAt = 0;
        terrain = null;
        finalDistance = 0;
        fieldTower = false;
        airport = null;
        rw = null;
        dep = Dep.NONE;
        arr = Arr.NONE;
        route = null;
        aim = null;
        laneBlocked = false;
        refreshAt = Long.MIN_VALUE;
        scan = null;
        field = null;
        fieldDone = false;
        noAimSince = Long.MIN_VALUE;
        lineupX = lineupZ = lineupH = Double.NaN;
        towX = towZ = Double.NaN;
    }

    /** A carrier strip stays on the legacy path this pass. */
    static boolean carrier(VehicleEntity hull, @Nullable BlockPos pad) {
        if (NeoArmsCarrierAccess.isCarrierParked(hull)) return true;
        if (pad != null && hull.level() instanceof ServerLevel level) {
            return StaticCarrierAirports.nearestCarrierStrip(level, pad, 8.0) != null;
        }
        return false;
    }

    /** True when the wing runtime should hold the hull this tick for a strip operation. */
    boolean wants(PlaneMode next, VehicleEntity hull, @Nullable BlockPos pad) {
        if (!WingFlight.enabled() || carrier(hull, pad)) return false;
        return switch (next) {
            case LANDED, GROUNDED -> airport != null || dep != Dep.NONE;
            case TAKEOFF, CLIMBOUT, LAND_PATTERN, LAND_FINAL, LAND_TAXI, EMERGENCY_LAND -> true;
            default -> false;
        };
    }

    /** True while a field landing is under way for an aircraft with no engine. */
    boolean deadStick() {
        return scan != null;
    }

    /**
     * Fill the situation's ground fields for this tick. {@code engineOut} starts a field landing even
     * with no order, since an aircraft with no engine is landing whether anyone asked or not.
     */
    void fill(DrivePlaneGoal goal, VehicleEntity hull, WingSituation sit, WingRuntime rt, PlaneMode next,
              @Nullable IHelicopterPilot pilot, @Nullable BlockPos pad, boolean engineOut, long now) {
        WingState s = rt.state();
        sit.wheels = s.onGround();
        sit.agl = s.p.y - sit.groundBelow;
        sit.engineOut = engineOut;
        if (engineOut && !sit.wheels) {
            if (airport != null || dep != Dep.NONE) reset(hull);
            fieldLanding(goal, hull, sit, rt, pilot, now);
            return;
        }
        if (airport != null) {
            boolean landing = next == PlaneMode.LAND_PATTERN || next == PlaneMode.LAND_FINAL || next == PlaneMode.LAND_TAXI;
            boolean departing = next == PlaneMode.TAKEOFF || next == PlaneMode.CLIMBOUT;
            boolean gone = !registered(hull);
            if (gone && landing && !sit.wheels && divert(hull, pilot)) return;
            if (gone || (arr != Arr.NONE && !landing) || (dep != Dep.NONE && !departing)) {
                if (dep == Dep.ROLL && !released && s.v.length() > 5 && !gone) {
                    departure(goal, hull, sit, rt, pilot, now);
                    return;
                }
                if (!gone && !landing && arr == Arr.AIR && sit.wheels
                        && rt.activeId() == WingProcedureId.ROLLOUT && s.v.length() > 5) {
                    arrival(goal, hull, sit, rt, airport, pilot, now);
                    return;
                }
                if (sit.wheels || dep == Dep.WAIT || dep == Dep.PUSHBACK || arr == Arr.TAXI || arr == Arr.TOW) {
                    if (gone) reset(hull);
                    finishGround(goal, hull, sit, rt, pilot, gone);
                } else {
                    if (gone) goal.clearLanding(pilot);
                    reset(hull);
                }
                return;
            }
        }
        sit.taxiStep = SewvConfig.AIRPORT_TAXI_SPEED.get();
        fillOp(goal, hull, sit, rt, next, pilot, pad, engineOut, now);
        if (airport != null && now % 20 == 0 && SewvDiag.planeVerbose()) {
            SewvDiag.plane("runway #{} strip={} dep={} arr={} queue={} stand={} local={} assisted={}",
                    hull.getId(), key, dep, arr, RunwayTower.position(hull.level(), key, hull.getId()),
                    reserved, localSince < 0 ? 0 : now - localSince, assisted);
        }
        // Strip operations hold the hull: no player hands and no AI fire until the op ends.
        // Includes the airborne climb-out while groundOp is still DEPART/LAND.
        if (sit.groundOp != WingSituation.GroundOp.NONE
                || arr == Arr.TAXI || arr == Arr.TOW || dep == Dep.PUSHBACK
                || (dep == Dep.ROLL && sit.wheels) || (sit.wheels && rt.activeId() == WingProcedureId.ROLLOUT)) {
            RunwayTraffic.markBusy(hull);
        }
    }

    private void fillOp(DrivePlaneGoal goal, VehicleEntity hull, WingSituation sit, WingRuntime rt, PlaneMode next,
                        @Nullable IHelicopterPilot pilot, @Nullable BlockPos pad, boolean engineOut, long now) {
        switch (next) {
            case TAKEOFF, CLIMBOUT -> departure(goal, hull, sit, rt, pilot, now);
            case LAND_PATTERN, LAND_FINAL, LAND_TAXI -> {
                AirportRegistry.Airport a = arrivalAirport(goal, pad);
                if (a != null) arrival(goal, hull, sit, rt, a, pilot, now);
                else fieldLanding(goal, hull, sit, rt, pilot, now);
            }
            case EMERGENCY_LAND -> fieldLanding(goal, hull, sit, rt, pilot, now);
            case LANDED, GROUNDED -> {
                if (arr == Arr.TAXI || arr == Arr.TOW) arrival(goal, hull, sit, rt, airport, pilot, now);
                else if (dep != Dep.NONE) departure(goal, hull, sit, rt, pilot, now);
            }
            default -> {
                if (engineOut && !sit.wheels) fieldLanding(goal, hull, sit, rt, pilot, now);
                else if (dep != Dep.NONE || arr != Arr.NONE || scan != null) reset(hull);
            }
        }
    }

    /** The SBW fallback uses the same admission, parking and recovery rules. */
    boolean legacy(DrivePlaneGoal goal, VehicleEntity hull, PlaneMode next, IHelicopterPilot pilot, BlockPos pad,
                   long now, double agl) {
        boolean arrival = next == PlaneMode.LAND_PATTERN || next == PlaneMode.LAND_FINAL || next == PlaneMode.LAND_TAXI;
        boolean departure = next == PlaneMode.TAKEOFF;
        if (!arrival && !departure && airport == null) return true;
        if (airport != null && !registered(hull)) {
            if (arrival && !hull.onGround() && divert(hull, pilot)) return false;
            report(hull, "blocked");
            if (hull.onGround()) goal.settleLanded(pilot);
            else goal.clearLanding(pilot);
            reset(hull);
            return false;
        }
        if (carrier(hull, pad)) {
            reset(hull);
            return true;
        }
        if (airport != null && ((arr != Arr.NONE && !arrival) || (dep != Dep.NONE && !departure))) {
            if (dep == Dep.ROLL && !released && hull.getDeltaMovement().length() > 0.25 && pilot != null) {
                pilot.sewv$setHeliCommand(IHelicopterPilot.HELI_CMD_TAKEOFF);
                return false;
            }
            if (hull.onGround() && (arr == Arr.TAXI || dep != Dep.NONE)) {
                legacyPark(goal, hull, pilot);
                return false;
            }
            reset(hull);
        }
        if (!arrival && !departure) return true;
        AirportRegistry.Airport target = arrival ? arrivalAirport(goal, pad)
                : airport != null ? airport : stripUnder(hull);
        if (target == null) {
            if (airport != null) reset(hull);
            return true;
        }
        if (target != airport) {
            reset(hull);
            airport = target;
            rw = airport.slots().toRunway();
            key = airport.threshold().asLong();
        }
        if (arrival) {
            RunwayTraffic.participate(hull, key);
            arr = next == PlaneMode.LAND_TAXI ? Arr.TAXI : Arr.AIR;
            if (arr == Arr.TAXI) {
                reserve(hull, now);
                updatePhase(hull, RunwayTraffic.Phase.TAXIING);
                RunwayTraffic.markBusy(hull);
                return true;
            }
            if (reserve(hull, now)) {
                updatePhase(hull, RunwayTraffic.Phase.APPROACHING);
                return true;
            }
            updatePhase(hull, RunwayTraffic.Phase.HOLDING);
            if (fullSince < 0) fullSince = now;
            if (now - fullSince >= 1200) {
                if (divert(hull, pilot)) return false;
                report(hull, "full");
                goal.clearLanding(pilot);
                reset(hull);
            }
            goal.holdRunway(target.touchdown());
            return false;
        }
        if (dep == Dep.NONE) dep = Dep.WAIT;
        double along = rw.along(hull.getX(), hull.getZ());
        if (!released && !grant(hull, now)) {
            updatePhase(hull, blockedSince < 0 ? RunwayTraffic.Phase.QUEUED : RunwayTraffic.Phase.BLOCKED);
            if (timedOut(now)) {
                legacyPark(goal, hull, pilot, true);
            }
            return false;
        }
        if (!released) {
            RunwayTraffic.participate(hull, key);
            updatePhase(hull, RunwayTraffic.Phase.DEPARTING);
        }
        if (dep == Dep.WAIT) {
            double start = rw.apron() ? LINEUP_ALONG : along;
            double x = rw.x(start, rw.laneAcross()), z = rw.z(start, rw.laneAcross());
            if (!RunwayTraffic.safe(hull, x, rw.y(), z, true)) {
                legacyPark(goal, hull, pilot, true);
                return false;
            }
            goal.standAt(x, rw.y(), z, -airport.headingDeg());
            along = start;
            DrivePlaneGoal.clearPark(hull);
            RunwayTraffic.release(hull);
            dep = Dep.ROLL;
        }
        if (hull.onGround()) {
            RunwayTraffic.markBusy(hull);
            airborneSince = -1;
            if (progress.update("ROLL", now, rw.length() - along, 0.3) == RunwayProgress.Action.RECOVER) {
                legacyPark(goal, hull, pilot, true);
                return false;
            }
        } else {
            if (airborneSince < 0) airborneSince = now;
            if (!released && now - airborneSince >= 400) {
                report(hull, "climb");
                if (pilot != null) pilot.sewv$setHeliCommand(IHelicopterPilot.HELI_CMD_NONE);
                reset(hull);
                return false;
            }
            if (!released && RunwayProgress.clear(now - airborneSince, Math.min(agl, hull.getY() - rw.y()),
                    along >= rw.length(), hull.getDeltaMovement().dot(legacyHeading()))) {
                RunwayTower.release(hull.level(), key, hull.getId(), DEPARTURE_GAP);
                released = true;
                RunwayTraffic.finish(hull);
            }
        }
        return true;
    }

    Vec3 legacyHeading() {
        return dep == Dep.ROLL && rw != null ? new Vec3(rw.dirX(), 0, rw.dirZ()) : null;
    }

    boolean canHandOver() {
        return airport == null || released;
    }

    void legacyPark(DrivePlaneGoal goal, VehicleEntity hull, IHelicopterPilot pilot) {
        legacyPark(goal, hull, pilot, false);
    }

    private void legacyPark(DrivePlaneGoal goal, VehicleEntity hull, IHelicopterPilot pilot, boolean failed) {
        var stand = airport == null ? null : RunwayTraffic.safeStand(hull, airport.slots());
        if (stand != null) {
            var p = stand.center();
            goal.standAt(p.getX() + 0.5, p.getY(), p.getZ() + 0.5, -airport.headingDeg());
            RunwayTraffic.assign(hull, airport.slots(), stand.index());
        } else {
            RunwayTraffic.release(hull);
        }
        if (stand == null) report(hull, "outside_stand");
        else if (failed) report(hull, "blocked");
        if (stand != null || RunwayTraffic.safe(hull, hull.getX(), hull.getY(), hull.getZ(), true, key)) {
            goal.park(-hull.getYRot());
        } else {
            DrivePlaneGoal.clearPark(hull);
        }
        goal.settleLanded(pilot);
        reset(hull);
    }

    // --- Departure --------------------------------------------------------------------------------

    private void departure(DrivePlaneGoal goal, VehicleEntity hull, WingSituation sit, WingRuntime rt,
                           @Nullable IHelicopterPilot pilot, long now) {
        WingState s = rt.state();
        if (dep == Dep.NONE) {
            if (!sit.wheels && !RunwayTraffic.atStand(hull)
                    && !(sit.agl < 2 && stripUnder(hull) != null)) {
                // Already flying with a takeoff order (an air spawn, a goal rebuild): climb out from here.
                lineupX = s.p.x;
                lineupZ = s.p.z;
                lineupH = GroundProcedures.heading(s);
                dep = Dep.ROLL;
            } else if (!beginDeparture(goal, hull, rt, pilot)) {
                park(sit, s);
                return;
            }
        }
        sit.runway = rw;
        sit.lineupX = lineupX;
        sit.lineupZ = lineupZ;
        sit.lineupHeading = lineupH;
        sit.towerCleared = released || (rw == null && !fieldTower) || grant(hull, now);
        if (!sit.towerCleared) {
            updatePhase(hull, blockedSince < 0 ? RunwayTraffic.Phase.QUEUED : RunwayTraffic.Phase.BLOCKED);
            if (timedOut(now)) finishGround(goal, hull, sit, rt, pilot, true);
            else park(sit, s);
            return;
        }
        if (airport != null && !released) {
            RunwayTraffic.participate(hull, key);
            updatePhase(hull, dep == Dep.PUSHBACK ? RunwayTraffic.Phase.TAXIING : RunwayTraffic.Phase.DEPARTING);
        }
        if (dep == Dep.PUSHBACK) {
            double tx = Double.isNaN(towX) ? lineupX : towX;
            double tz = Double.isNaN(towZ) ? lineupZ : towZ;
            if (stuck(hull, sit, now, dep.name() + (Double.isNaN(towX) ? "" : "1"), tx, tz, lineupH)) {
                dep = Dep.ROLL;
            }
        }
        switch (dep) {
            case WAIT -> {
                DrivePlaneGoal.clearPark(hull);
                RunwayTraffic.release(hull);
                if (rw != null && !Double.isNaN(towX)) rt.alignDeparture(hull, lineupH, sit);
                // A single lane stand short of roll room backs down the lane to its lineup.
                boolean back = rw != null && Double.isNaN(towX)
                        && Math.hypot(lineupX - hull.getX(), lineupZ - hull.getZ()) > SETTLE
                        && RunwayTraffic.safe(hull, lineupX, rw.y(), lineupZ, true, key);
                dep = Double.isNaN(towX) && !back ? Dep.ROLL : Dep.PUSHBACK;
                departure(goal, hull, sit, rt, pilot, now);
            }
            case PUSHBACK -> {
                sit.groundOp = WingSituation.GroundOp.PUSHBACK;
                boolean firstLeg = !Double.isNaN(towX);
                if (firstLeg) {
                    sit.lineupX = towX;
                    sit.lineupZ = towZ;
                }
                if (rt.activeId() == WingProcedureId.PUSHBACK && rt.activeComplete(now)) {
                    if (firstLeg) {
                        towX = towZ = Double.NaN;
                        sit.lineupX = lineupX;
                        sit.lineupZ = lineupZ;
                    } else {
                        dep = Dep.ROLL;
                    }
                }
            }
            case ROLL -> {
                if (rollSince < 0) {
                    if (rw != null && !lineUp(goal, hull, sit, rt)) {
                        finishGround(goal, hull, sit, rt, pilot, true);
                        return;
                    }
                    rollSince = now;
                }
                sit.groundOp = WingSituation.GroundOp.DEPART;
                if (sit.wheels) {
                    airborneSince = -1;
                    if ((rt.activeId() == WingProcedureId.TAKEOFF_ROLL && rt.activeComplete(now))
                            || now - rollSince >= 600 || (rw != null && stuck(hull, sit, now, "ROLL",
                            rw.x(rw.length(), rw.laneAcross()), rw.z(rw.length(), rw.laneAcross()), lineupH))) {
                        finishGround(goal, hull, sit, rt, pilot, true);
                    }
                    return;
                }
                if (airborneSince < 0) {
                    airborneSince = now;
                    liftX = s.p.x;
                    liftZ = s.p.z;
                }
                if (rw != null) {
                    assistClimb(goal, hull, sit, rt, now);
                    if (!released && (now - airborneSince >= 400 || rollSince >= 0 && now - rollSince >= 600)) {
                        report(hull, "climb");
                        if (pilot != null) pilot.sewv$setHeliCommand(IHelicopterPilot.HELI_CMD_NONE);
                        reset(hull);
                        sit.groundOp = WingSituation.GroundOp.NONE;
                        return;
                    }
                    double forward = s.v.x * rw.dirX() + s.v.z * rw.dirZ();
                    if (!released && RunwayProgress.clear(now - airborneSince, Math.min(sit.agl, s.p.y - rw.y()),
                            rw.along(s.p.x, s.p.z) >= rw.length(), forward)) {
                        RunwayTower.release(hull.level(), key, hull.getId(), DEPARTURE_GAP);
                        RunwayTraffic.finish(hull);
                        released = true;
                    }
                }
                if ((rw == null || released) && (sit.agl >= DEPARTED_AGL || goal.climbOutCapped()
                        || now - airborneSince >= 400 || Math.hypot(s.p.x - liftX, s.p.z - liftZ) >= 256)) {
                    if (fieldTower) RunwayTower.release(hull.level(), key, hull.getId(), 200);
                    if (pilot != null && pilot.sewv$getHeliCommand() == IHelicopterPilot.HELI_CMD_TAKEOFF)
                        pilot.sewv$setHeliCommand(IHelicopterPilot.HELI_CMD_NONE);
                    SewvDiag.plane("departed #{}", hull.getId());
                    reset(hull);
                }
            }
            default -> { }
        }
    }

    /** Off the stand: which strip, where the roll starts, and whether it is long enough. */
    private boolean beginDeparture(DrivePlaneGoal goal, VehicleEntity hull, WingRuntime rt, @Nullable IHelicopterPilot pilot) {
        WingState s = rt.state();
        WingAirframe af = rt.airframe();
        airport = stripUnder(hull);
        route = null;
        if (airport == null) {
            Vec3 dir = goal.pickRunwayHeading();
            if (dir == null) {
                goal.abortTakeoff(pilot);
                return false;
            }
            rw = null;
            lineupX = s.p.x;
            lineupZ = s.p.z;
            lineupH = Math.atan2(dir.x, dir.z);
            // No strip, but aircraft on the same patch of ground still go one at a time.
            key = fieldKey(s.p.x, s.p.z);
            fieldTower = true;
            dep = Dep.WAIT;
            return true;
        }
        rw = airport.slots().toRunway();
        key = airport.threshold().asLong();
        double along = rw.along(s.p.x, s.p.z), across = rw.across(s.p.x, s.p.z);
        double lane = rw.laneAcross();
        if (rw.apron() && across < lane - 2.0) {
            // Pushed back: out onto the lane beside the stand, then tail first down to the threshold end,
            // so the roll has the whole strip. The first leg's end waits in the tow point.
            towX = rw.x(along, lane);
            towZ = rw.z(along, lane);
            lineupX = rw.x(LINEUP_ALONG, lane);
            lineupZ = rw.z(LINEUP_ALONG, lane);
        } else {
            double start = DepartureCheck.lineup(rw, af, rt.gravity(), WingAirframe.RHO0, along);
            lineupX = rw.x(start, lane);
            lineupZ = rw.z(start, lane);
        }
        lineupH = rw.heading();
        DepartureCheck.Verdict go = DepartureCheck.check(rw, af, rt.gravity(), WingAirframe.RHO0,
                rw.along(lineupX, lineupZ), terrainPastEnd(hull));
        if (go == DepartureCheck.Verdict.SHORT || (go == DepartureCheck.Verdict.TERRAIN
                && terrain.top(hull.level(), rw.length(), rw.length() + 200) + 12 + hull.getBbHeight() >= hull.level().getMaxBuildHeight())) {
            SewvDiag.plane("departure refused #{}: {}", hull.getId(), go);
            report(hull, go == DepartureCheck.Verdict.SHORT ? "short" : "terrain");
            goal.abortTakeoff(pilot);
            reset(hull);
            return false;
        }
        dep = Dep.WAIT;
        return true;
    }

    /** The strip this hull stands on: its slot's tag, or one whose area it is inside. */
    @Nullable
    private static AirportRegistry.Airport stripUnder(VehicleEntity hull) {
        if (!(hull.level() instanceof ServerLevel level)) return null;
        var tag = hull.getPersistentData();
        AirportRegistry registry = AirportRegistry.get(level);
        if (tag.contains(RunwayTraffic.TAG_RUNWAY)) {
            long threshold = tag.getLong(RunwayTraffic.TAG_RUNWAY);
            for (AirportRegistry.Airport a : registry.entries().values()) {
                if (a.threshold().asLong() == threshold && a.slots().area().inflate(2).contains(hull.position())) return a;
            }
        }
        for (AirportRegistry.Airport a : registry.entries().values()) {
            if (a.slots().area().inflate(1.0, 2.0, 1.0).contains(hull.position())) return a;
        }
        return null;
    }

    /** Heights past the far end, {distance, height over the strip}, for the climb check. */
    private List<double[]> terrainPastEnd(VehicleEntity hull) {
        List<double[]> out = new ArrayList<>();
        if (rw == null) return out;
        terrain = RunwayTerrain.read(hull.level(), rw);
        for (double d = 4; d <= 200; d += 4) {
            int y = terrain.top(hull.level(), rw.length() + d - 4, rw.length() + d);
            if (y != Integer.MIN_VALUE) out.add(new double[] {d, y - rw.y()});
        }
        return out;
    }

    private boolean registered(VehicleEntity hull) {
        if (!(hull.level() instanceof ServerLevel level)) return false;
        for (var current : AirportRegistry.get(level).entries().values()) {
            if (current == airport) return true;
            if (current.threshold().equals(airport.threshold()) && current.headingDeg() == airport.headingDeg()
                    && current.length() == airport.length() && current.width() == airport.width()
                    && current.slots().slotLength() == airport.slots().slotLength()
                    && current.slots().bufferLength() == airport.slots().bufferLength()
                    && current.slots().capacity() == airport.slots().capacity()) {
                airport = current;
                return true;
            }
        }
        return false;
    }

    private boolean timedOut(long now) {
        return blockedSince >= 0 && now - blockedSince >= 200;
    }

    private boolean grant(VehicleEntity hull, long now) {
        boolean narrow = rw != null && !rw.apron();
        double here = rw != null ? rw.along(hull.getX(), hull.getZ()) : 0;
        double along = narrow ? here : 0;
        if (!RunwayTower.request(hull.level(), key, hull.getId(), here)) {
            blockedSince = -1;
            return false;
        }
        if (rw != null && dep == Dep.WAIT) {
            for (VehicleEntity other : hull.level().getEntitiesOfClass(VehicleEntity.class, airport.slots().area(),
                    v -> v != hull && v.isAlive())) {
                if (Math.abs(rw.across(other.getX(), other.getZ()) - rw.laneAcross()) > rw.laneHalf()
                        || rw.along(other.getX(), other.getZ()) <= along + 2) continue;
                if (RunwayTraffic.participating(other, key)) continue;
                if (other.getFirstPassenger() instanceof IHelicopterPilot pilot
                        && pilot.sewv$getHeliCommand() == IHelicopterPilot.HELI_CMD_TAKEOFF && narrow
                        && RunwayTower.position(hull.level(), key, other.getId()) >= 0) {
                    RunwayTower.release(hull.level(), key, hull.getId());
                    blockedSince = -1;
                    return false;
                }
                if (RunwayTraffic.peer(other, key)) continue;
                if (blockedSince < 0) blockedSince = now;
                return false;
            }
        }
        blockedSince = -1;
        return true;
    }

    // --- Arrival ----------------------------------------------------------------------------------

    private void arrival(DrivePlaneGoal goal, VehicleEntity hull, WingSituation sit, WingRuntime rt,
                         @Nullable AirportRegistry.Airport a, @Nullable IHelicopterPilot pilot, long now) {
        if (a == null) {
            arr = Arr.NONE;
            return;
        }
        WingState s = rt.state();
        WingAirframe af = rt.airframe();
        if (airport != a) {
            if (airport != null) reset(hull);
            airport = a;
            rw = a.slots().toRunway();
            key = a.threshold().asLong();
            aim = null;
            refreshAt = Long.MIN_VALUE;
        }
        sit.runway = rw;
        RunwayTraffic.participate(hull, key);
        if (arr == Arr.TAXI || arr == Arr.TOW) {
            taxiIn(goal, hull, sit, rt, pilot, now);
            return;
        }
        arr = Arr.AIR;
        double distance = Math.hypot(s.p.x - rw.thrX(), s.p.z - rw.thrZ());
        boolean space = reserve(hull, now);
        if (space && (lastPhase == null || lastPhase == RunwayTraffic.Phase.HOLDING)) {
            updatePhase(hull, RunwayTraffic.Phase.APPROACHING);
        }
        if (lastPhase != null) RunwayTraffic.notePhase(hull, key, lastPhase);
        if (distance > (space ? 1000 : Math.max(256, rw.length())) && !sit.wheels && fullSince < 0 && localSince < 0) {
            sit.groundOp = WingSituation.GroundOp.NONE;
            sit.hasDestination = true;
            sit.destDistance = distance;
            sit.destX = rw.thrX();
            sit.destZ = rw.thrZ();
            sit.destY = rw.y();
            sit.underOrders = true;
            sit.leash = WingSituation.Leash.FREE;
            return;
        }
        if (!space) {
            if (sit.wheels) {
                finishGround(goal, hull, sit, rt, pilot, true);
                return;
            }
            updatePhase(hull, RunwayTraffic.Phase.HOLDING);
            if (fullSince < 0) fullSince = now;
            if (now - fullSince >= 1200) {
                cancelArrival(goal, hull, sit, pilot, "full");
                return;
            }
            hold(hull, sit, af);
            return;
        }
        if (distance <= Math.max(384, rw.length()) && localSince < 0) localSince = now;
        if (now >= refreshAt) {
            refreshAt = now + REFRESH;
            List<double[]> lane = laneHulls(hull);
            TouchdownPlanner.Aim fresh = TouchdownPlanner.plan(rw, af, rt.gravity(), WingAirframe.RHO0, lane,
                    af.reverseThrust > 0.0 ? 1.0 : 0.0);
            if (fresh != null) aim = fresh;
            laneBlocked = fresh == null;
            if (aim != null) {
                for (double[] o : lane) {
                    if (o[0] > aim.along() - 5.0 && o[0] < aim.stopBy()) laneBlocked = true;
                }
            }
        }
        boolean rolling = sit.wheels || rt.activeId() == WingProcedureId.ROLLOUT;
        if (rolling && rt.activeId() == WingProcedureId.ROLLOUT && rt.activeComplete(now)) {
            beginTaxiIn(hull, rt);
            taxiIn(goal, hull, sit, rt, pilot, now);
            return;
        }
        if (sit.wheels && aim == null) {
            finishGround(goal, hull, sit, rt, pilot, false);
            return;
        }
        if (aim == null || laneBlocked && !rolling) {
            updatePhase(hull, RunwayTraffic.Phase.BLOCKED);
            if (noAimSince == Long.MIN_VALUE) noAimSince = now;
            if (now - noAimSince >= NO_AIM_TICKS) {
                cancelArrival(goal, hull, sit, pilot, "blocked");
                return;
            }
            hold(hull, sit, af);
            return;
        }
        noAimSince = Long.MIN_VALUE;
        sit.groundOp = WingSituation.GroundOp.LAND;
        sit.landAim = aim.along();
        sit.stopBy = aim.stopBy();
        sit.shortField = aim.shortField() || assisted;
        sit.towerCleared = true;
        sit.assistedRunway = true;
        if (rolling) {
            if (sit.wheels && stuck(hull, sit, now, "ROLLOUT", rw.x(aim.stopBy(), rw.laneAcross()),
                    rw.z(aim.stopBy(), rw.laneAcross()), rw.heading())) finishGround(goal, hull, sit, rt, pilot, false);
            return;
        }
        if (terrain == null || now % REFRESH == 0) {
            terrain = RunwayTerrain.read(hull.level(), rw);
            finalDistance = terrain.clearFinal(hull.level(), aim.along(), Math.tan(af.glideslope),
                    LandingProcedures.assistedLength(af.approachSpeed));
        }
        sit.finalDistance = finalDistance;
        if (localSince < 0 && distance < 1000 && rt.activeProcedure() instanceof LandingProcedures.Land l
                && l.phase() == LandingProcedures.Phase.FINAL) localSince = now;
        if (localSince < 0) return;
        if (!(rt.activeProcedure() instanceof LandingProcedures.Land land)) return;
        if (!assisted) {
            updatePhase(hull, land.phase() == LandingProcedures.Phase.GO_AROUND
                    ? RunwayTraffic.Phase.GO_AROUND : RunwayTraffic.Phase.APPROACHING);
        }
        boolean recover = assisted ? now - assistedAt >= 200
                : RunwayProgress.recoverLanding(now - localSince, land.goArounds(),
                        land.phase() == LandingProcedures.Phase.FLARE);
        if (recover) {
            SewvDiag.plane("landing recovery #{} elapsed={} attempts={} final={}",
                    hull.getId(), now - localSince, land.goArounds(), finalDistance);
            sit.shortField = true;
            if (!assisted && finalDistance >= 40 && shortFinal(goal, hull, sit, rt)) {
                assisted = true;
                assistedAt = now;
                updatePhase(hull, RunwayTraffic.Phase.RECOVERING);
            } else if (reserved < 0 || !rollout(goal, hull, sit, rt)) {
                cancelArrival(goal, hull, sit, pilot, "blocked");
            }
        }
    }

    private void cancelArrival(DrivePlaneGoal goal, VehicleEntity hull, WingSituation sit,
                               @Nullable IHelicopterPilot pilot, String reason) {
        sit.groundOp = WingSituation.GroundOp.NONE;
        if (divert(hull, pilot)) return;
        report(hull, reason);
        goal.clearLanding(pilot);
        reset(hull);
    }

    @Nullable
    private AirportRegistry.Airport arrivalAirport(DrivePlaneGoal goal, @Nullable BlockPos pad) {
        if (pad == null) return null;
        if (diverted && airport != null && airport.touchdown().equals(pad)) return airport;
        return goal.airportOf(pad);
    }

    private boolean divert(VehicleEntity hull, @Nullable IHelicopterPilot pilot) {
        if (diverted || airport == null || !(pilot instanceof PmcUnitEntity)
                || !(hull.level() instanceof ServerLevel level)) return false;
        double radius = SewvConfig.AIRPORT_LANDING_SEARCH_RADIUS.get();
        if (radius <= 0) return false;
        var candidates = AirportRegistry.get(level).entries().values().stream()
                .filter(a -> a.threshold().asLong() != key)
                .filter(a -> a.touchdown().distToCenterSqr(hull.getX(), hull.getY(), hull.getZ()) <= radius * radius)
                .sorted(java.util.Comparator.comparingDouble((AirportRegistry.Airport a) ->
                        a.touchdown().distToCenterSqr(hull.getX(), hull.getY(), hull.getZ()))
                        .thenComparingLong(a -> a.threshold().asLong()))
                .toList();
        for (var alternate : candidates) {
            BlockPos touchdown = alternate.touchdown();
            if (!RunwayTraffic.safe(hull, touchdown.getX() + 0.5, touchdown.getY(), touchdown.getZ() + 0.5,
                    true, alternate.threshold().asLong())) continue;
            int stand = RunwayTraffic.reserveSafe(hull, alternate.slots());
            if (stand < 0) continue;
            reset(hull, true);
            airport = alternate;
            rw = alternate.slots().toRunway();
            key = alternate.threshold().asLong();
            reserved = stand;
            diverted = true;
            arr = Arr.AIR;
            pilot.sewv$setHeliLandPos(alternate.touchdown());
            DrivePlaneGoal.setForcedLand(hull, alternate.touchdown(), alternate.headingDeg());
            updatePhase(hull, RunwayTraffic.Phase.DIVERTING);
            return true;
        }
        return false;
    }

    private RunwayTraffic.Phase lastPhase;

    private void updatePhase(VehicleEntity hull, RunwayTraffic.Phase phase) {
        if (airport == null) return;
        RunwayTraffic.notePhase(hull, key, phase);
        if (lastPhase == phase) return;
        lastPhase = phase;
        message(hull, phase, true);
    }

    private static ChatFormatting phaseTint(RunwayTraffic.Phase phase) {
        return switch (phase) {
            case BLOCKED, DIVERTING -> ChatFormatting.RED;
            case GO_AROUND, RECOVERING, QUEUED, HOLDING -> ChatFormatting.YELLOW;
            case DEPARTING, TAXIING, APPROACHING -> ChatFormatting.GREEN;
            case PARKED -> ChatFormatting.GRAY;
        };
    }

    private static void message(VehicleEntity hull, RunwayTraffic.Phase phase, boolean overlay) {
        bar(hull, Component.translatable(phase.translationKey()).withStyle(phaseTint(phase)), overlay);
    }

    private static void message(VehicleEntity hull, String translation, boolean overlay) {
        bar(hull, Component.translatable(translation).withStyle(ChatFormatting.RED), overlay);
    }

    private static void bar(VehicleEntity hull, Component detail, boolean overlay) {
        if (!(hull.getFirstPassenger() instanceof PmcUnitEntity pmc) || pmc.getOwnerUUID() == null) return;
        var owner = hull.level().getPlayerByUUID(pmc.getOwnerUUID());
        if (owner == null) return;
        owner.displayClientMessage(Component.empty()
                .append(hull.getDisplayName().copy().withStyle(ChatFormatting.WHITE))
                .append(Component.literal(" | ").withStyle(ChatFormatting.DARK_GRAY))
                .append(detail), overlay);
    }

    private boolean reserve(VehicleEntity hull, long now) {
        if (reserved >= 0 || now >= retryAt) {
            reserved = RunwayTraffic.reserve(hull, airport.slots());
            retryAt = now + REFRESH;
        }
        if (reserved >= 0) fullSince = -1;
        return reserved >= 0;
    }

    private void hold(VehicleEntity hull, WingSituation sit, WingAirframe af) {
        sit.groundOp = WingSituation.GroundOp.HOLDING;
        sit.holdX = rw.x(0.5 * rw.length(), 0.0);
        sit.holdZ = rw.z(0.5 * rw.length(), 0.0);
        sit.hasDestination = false;
        sit.cruiseY = Math.max(sit.cruiseY, rw.y() + af.patternAgl + 40 + STACK_STEP * Math.floorMod(hull.getId(), 3));
    }

    /** Off the runway: claim a stand and build the way to the lane abeam it; a tug puts it on the stand. */
    private void beginTaxiIn(VehicleEntity hull, WingRuntime rt) {
        WingState s = rt.state();
        arr = Arr.TAXI;
        route = null;
        standX = standZ = Double.NaN;
        if (rw == null || airport == null) return;
        int stand = RunwayTraffic.reserveSafe(hull, airport.slots());
        reserved = stand;
        if (stand < 0 || stand >= rw.slots().size()) return; // full: it parks where it stopped
        double[] spot = rw.slots().get(stand);
        standX = rw.x(spot[0], spot[1]);
        standZ = rw.z(spot[0], spot[1]);
        double lane = rw.laneAcross();
        double along = rw.along(s.p.x, s.p.z);
        double travel = spot[0] >= along ? 1.0 : -1.0;
        double h = Math.atan2(rw.dirX() * travel, rw.dirZ() * travel);
        route = TaxiRoute.build(rw, rt.airframe(), rt.gravity(), 0.5 * hull.getBbWidth(), List.of(), s.p.x, s.p.z,
                GroundProcedures.heading(s), rw.x(spot[0], lane), rw.z(spot[0], lane), h);
    }

    private double standX = Double.NaN, standZ = Double.NaN;

    private void taxiIn(DrivePlaneGoal goal, VehicleEntity hull, WingSituation sit, WingRuntime rt,
                        @Nullable IHelicopterPilot pilot, long now) {
        updatePhase(hull, RunwayTraffic.Phase.TAXIING);
        if (route != null && now >= retryAt) {
            int target = reserved;
            if (!reserve(hull, now) || reserved != target) {
                finishGround(goal, hull, sit, rt, pilot, false);
                return;
            }
        }
        WingState s = rt.state();
        if (arr == Arr.TAXI && route != null && rt.activeId() == WingProcedureId.TAXI && rt.activeComplete(now)) {
            arr = Arr.TOW;
        }
        boolean towed = arr == Arr.TOW && rt.activeId() == WingProcedureId.PUSHBACK && rt.activeComplete(now);
        if (route == null || towed || stuck(hull, sit, now, arr.name(), standX, standZ, rw.parkHeading())) {
            finishGround(goal, hull, sit, rt, pilot, false);
            return;
        }
        if (arr == Arr.TOW) {
            sit.groundOp = WingSituation.GroundOp.PUSHBACK;
            sit.lineupX = standX;
            sit.lineupZ = standZ;
            sit.lineupHeading = rw.parkHeading();
            return;
        }
        sit.groundOp = WingSituation.GroundOp.TAXI;
        sit.taxiRoute = route;
    }

    /** Hulls standing on the lane: {along, height over the strip}. */
    private int routeIndex;

    private boolean stuck(VehicleEntity hull, WingSituation sit, long now, String phase,
                          double x, double z, double heading) {
        double remaining = Math.hypot(hull.getX() - x, hull.getZ() - z);
        if (phase.equals("TAXI") && route != null && route.size() > 0) {
            routeIndex = route.nearest(hull.getX(), hull.getZ(), Math.min(routeIndex, route.size() - 1));
            remaining = (route.size() - 1 - routeIndex) * TaxiRoute.STEP
                    + Math.hypot(hull.getX() - route.x[routeIndex], hull.getZ() - route.z[routeIndex]);
        }
        if (remaining < 2) remaining += 2 * (1 - Math.cos(Math.toRadians(hull.getYRot()) + heading));
        var action = progress.update(phase, now, remaining, sit.taxiStep);
        if (action == RunwayProgress.Action.ACCELERATE) {
            sit.acceleratedTaxi = true;
            sit.taxiStep = Math.max(0.5, sit.taxiStep);
        }
        if (action != RunwayProgress.Action.RECOVER) return false;
        SewvDiag.plane("runway recovery #{} {} remaining={}", hull.getId(), phase, remaining);
        return true;
    }

    private boolean lineUp(DrivePlaneGoal goal, VehicleEntity hull, WingSituation sit, WingRuntime rt) {
        double start = rw.along(lineupX, lineupZ);
        for (double d = start; d < start + 24 && d < rw.length(); d += 4) {
            if (DepartureCheck.check(rw, rt.airframe(), rt.gravity(), WingAirframe.RHO0, d, List.of())
                    != DepartureCheck.Verdict.GO) break;
            double x = rw.x(d, rw.laneAcross()), z = rw.z(d, rw.laneAcross());
            if (!move(goal, hull, sit, rt, x, rw.y(), z, 0, 0)) continue;
            sit.lineupX = lineupX = x;
            sit.lineupZ = lineupZ = z;
            progress.reset();
            return true;
        }
        return false;
    }

    private boolean shortFinal(DrivePlaneGoal goal, VehicleEntity hull, WingSituation sit, WingRuntime rt) {
        double d = finalDistance;
        double along = aim.along() - d;
        double slope = Math.tan(rt.airframe().glideslope);
        double speed = rt.airframe().approachSpeed;
        return move(goal, hull, sit, rt, rw.x(along, rw.laneAcross()), rw.y() + d * slope,
                rw.z(along, rw.laneAcross()), speed, -speed * slope);
    }

    private boolean rollout(DrivePlaneGoal goal, VehicleEntity hull, WingSituation sit, WingRuntime rt) {
        for (double a = aim.touchdown(); a <= aim.stopBy(); a += 6) {
            if (move(goal, hull, sit, rt, rw.x(a, rw.laneAcross()), rw.y(), rw.z(a, rw.laneAcross()), 0, 0)) return true;
        }
        return false;
    }

    private void assistClimb(DrivePlaneGoal goal, VehicleEntity hull, WingSituation sit, WingRuntime rt, long now) {
        WingState s = rt.state();
        double a = rw.along(s.p.x, s.p.z);
        if (terrain == null || now % REFRESH == 0) terrain = RunwayTerrain.read(hull.level(), rw);
        int y = terrain.top(hull.level(), a, a + 96);
        if (y <= rw.y() || y + 8 <= s.p.y) return;
        s.v.y = Math.max(s.v.y, Math.min(12, (y + 8 - s.p.y) * 0.5));
        int near = terrain.top(hull.level(), a, a + 32);
        if (!climbRecovery && near > rw.y() && near + 4 > s.p.y && s.v.length() >= rt.airframe().vRotate * 0.8) {
            climbRecovery = true;
            assisted = move(goal, hull, sit, rt, hull.getX(), near + 10, hull.getZ(),
                    Math.max(rt.airframe().vRotate, Math.hypot(s.v.x, s.v.z)), 6);
        }
    }

    private boolean move(DrivePlaneGoal goal, VehicleEntity hull, WingSituation sit, WingRuntime rt,
                         double x, double y, double z, double speed, double vertical) {
        boolean ground = speed == 0;
        double off = Math.hypot(x - hull.getX(), z - hull.getZ());
        if (ground && hull.onGround() && off <= SETTLE
                && RunwayTraffic.safe(hull, hull.getX(), hull.getY(), hull.getZ(), true, key)) {
            // Already there: settle in place, no jump.
            x = hull.getX();
            y = hull.getY();
            z = hull.getZ();
        } else if (!RunwayTraffic.safe(hull, x, y, z, ground, key)) {
            return false;
        }
        goal.standAt(x, y, z, (float) -Math.toDegrees(rw.heading()));
        hull.setOnGround(ground);
        hull.setDeltaMovement(speed * rw.dirX() / 20, vertical / 20, speed * rw.dirZ() / 20);
        hull.setOldPosAndRot();
        hull.hurtMarked = true;
        rt.reposition(hull, ground, sit);
        if (off > SETTLE) SewvDiag.plane("runway fallback #{} strip={} ground={} dist={}", hull.getId(), key, ground, off);
        else if (SewvDiag.planeVerbose()) SewvDiag.plane("runway reposition #{} strip={} dist={}", hull.getId(), key, off);
        return true;
    }

    private void finishGround(DrivePlaneGoal goal, VehicleEntity hull, WingSituation sit, WingRuntime rt,
                              @Nullable IHelicopterPilot pilot, boolean failed) {
        var slot = airport == null ? null : RunwayTraffic.safeStand(hull, airport.slots());
        if (slot != null) {
            BlockPos p = slot.center();
            if (move(goal, hull, sit, rt, p.getX() + 0.5, p.getY(), p.getZ() + 0.5, 0, 0)) {
                RunwayTraffic.assign(hull, airport.slots(), slot.index());
            } else {
                slot = null;
            }
        }
        if (slot == null) {
            RunwayTraffic.release(hull);
            failed = true;
            if (rw != null && !RunwayTraffic.safe(hull, hull.getX(), hull.getY(), hull.getZ(), true, key)) {
                double from = rw.along(hull.getX(), hull.getZ());
                for (int step = 0; step < 9; step++) {
                    double a = from + (step % 2 == 0 ? 1 : -1) * ((step + 1) / 2) * 6;
                    if (a < 0 || a >= rw.length()) continue;
                    if (move(goal, hull, sit, rt, rw.x(a, rw.laneAcross()), rw.y(), rw.z(a, rw.laneAcross()), 0, 0)) break;
                }
            }
        }
        boolean safeStop = slot != null || RunwayTraffic.safe(hull, hull.getX(), hull.getY(), hull.getZ(), true, key);
        if (slot == null && safeStop) {
            goal.standAt(hull.getX(), hull.getY(), hull.getZ(), hull.getYRot());
            rt.reposition(hull, true, sit);
        }
        if (failed) report(hull, slot == null ? "outside_stand" : "blocked");
        if (safeStop) goal.park(-hull.getYRot());
        else DrivePlaneGoal.clearPark(hull);
        goal.settleLanded(pilot);
        park(sit, rt.state());
        RunwayTraffic.finish(hull);
        reset(hull);
    }

    static void report(VehicleEntity hull, String reason) {
        message(hull, "message.tacz_sewv.runway." + reason, false);
    }

    private List<double[]> laneHulls(VehicleEntity self) {
        List<double[]> out = new ArrayList<>();
        if (rw == null || airport == null) return out;
        AABB area = airport.slots().area().inflate(0.0, 16.0, 0.0);
        for (VehicleEntity v : self.level().getEntitiesOfClass(VehicleEntity.class, area, v -> v != self && v.isAlive())) {
            if (RunwayTraffic.peer(v, key)) continue;
            double across = rw.across(v.getX(), v.getZ());
            if (Math.abs(across - rw.laneAcross()) > rw.laneHalf() + 0.5 * v.getBbWidth()) continue;
            out.add(new double[] {rw.along(v.getX(), v.getZ()), v.getBoundingBox().maxY - rw.y()});
        }
        return out;
    }

    // --- Field landings ---------------------------------------------------------------------------

    private void fieldLanding(DrivePlaneGoal goal, VehicleEntity hull, WingSituation sit, WingRuntime rt,
                              @Nullable IHelicopterPilot pilot, long now) {
        WingState s = rt.state();
        WingAirframe af = rt.airframe();
        if (sit.wheels && rt.activeId() == WingProcedureId.ROLLOUT && rt.activeComplete(now)) {
            goal.settleLanded(pilot);
            SewvDiag.plane("landed in a field #{}", hull.getId());
            park(sit, s);
            reset(hull);
            return;
        }
        if (scan == null) {
            ServerLevel level = (ServerLevel) hull.level();
            AirframeSupport.SurfaceSweep sweep = new AirframeSupport.SurfaceSweep(level);
            scan = new FieldScan(af, rt.gravity(), WingAirframe.RHO0, s.p.x, s.p.z, Math.max(10.0, sit.agl), sweep,
                    (x, z) -> dry(level, x, z));
            field = null;
            fieldDone = false;
        }
        if (!fieldDone) {
            fieldDone = scan.step(FIELD_BUDGET);
            if (fieldDone) {
                field = scan.result();
                SewvDiag.plane("field search #{}: {} after {} reads", hull.getId(),
                        field == null ? "nothing" : field.full() ? "a field" : "a short patch", scan.reads());
            }
        }
        if (field == null) {
            // Still looking, or nowhere: circle where it is and keep looking.
            sit.groundOp = WingSituation.GroundOp.HOLDING;
            sit.holdX = s.p.x;
            sit.holdZ = s.p.z;
            sit.hasDestination = false;
            if (fieldDone && !sit.wheels) {
                scan = null;
            }
            return;
        }
        Runway strip = field.runway();
        if (aim == null || rw != strip) {
            rw = strip;
            aim = TouchdownPlanner.plan(strip, af, rt.gravity(), WingAirframe.RHO0, List.of(), 0.0, false);
            if (aim == null) aim = new TouchdownPlanner.Aim(0.1 * strip.length(), 0.25 * strip.length(), strip.length());
        }
        sit.runway = strip;
        sit.groundOp = WingSituation.GroundOp.LAND;
        sit.landAim = aim.along();
        sit.stopBy = aim.stopBy();
        sit.shortField = aim.shortField();
        sit.towerCleared = true;
    }

    /** The surface at (x, z) is not water or lava. Loaded chunks only; an unloaded one is not dry. */
    private static boolean dry(ServerLevel level, double x, double z) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        LevelChunk chunk = LoadedTerrain.chunk(level, bx >> 4, bz >> 4);
        if (chunk == null) return false;
        int top = chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, bx & 15, bz & 15);
        return chunk.getFluidState(new BlockPos(bx, top, bz)).isEmpty();
    }

    /** Brakes on where it stands. */
    private static void park(WingSituation sit, WingState s) {
        sit.groundOp = WingSituation.GroundOp.PARK;
        sit.standX = s.p.x;
        sit.standZ = s.p.z;
        sit.standHeading = GroundProcedures.heading(s);
    }
}
