package com.neoalive.tacz_sewv.entity.ai.goal;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import com.neoalive.tacz_sewv.airport.AirportRegistry;
import com.neoalive.tacz_sewv.airport.RunwayTower;
import com.neoalive.tacz_sewv.airport.RunwayTraffic;
import com.neoalive.tacz_sewv.airport.StaticCarrierAirports;
import com.neoalive.tacz_sewv.bridge.IHelicopterPilot;
import com.neoalive.tacz_sewv.compat.NeoArmsCarrierAccess;
import com.neoalive.tacz_sewv.debug.SewvDiag;
import com.neoalive.tacz_sewv.entity.ai.plane.PlaneMode;
import com.neoalive.tacz_sewv.entity.ai.support.AirframeSupport;
import com.neoalive.tacz_sewv.util.LoadedTerrain;
import com.neoalive.tacz_sewv.wing.WingFlight;
import com.neoalive.tacz_sewv.wing.WingRuntime;
import com.neoalive.tacz_sewv.wing.ground.DepartureCheck;
import com.neoalive.tacz_sewv.wing.ground.FieldScan;
import com.neoalive.tacz_sewv.wing.ground.Runway;
import com.neoalive.tacz_sewv.wing.ground.TaxiRoute;
import com.neoalive.tacz_sewv.wing.ground.TouchdownPlanner;
import com.neoalive.tacz_sewv.wing.ground.TowerQueue;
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

    private enum Dep { NONE, WAIT, PUSHBACK, TAXI, ROLL }

    private enum Arr { NONE, AIR, TAXI, TOW }

    /** An arrival asks the tower for the lane inside this distance of the strip, m. */
    static final double TOWER_RANGE = 2500.0;
    /** Columns a field search may read per tick. */
    static final int FIELD_BUDGET = 512;
    /** Lane obstacles and the aim are re-read this often, ticks. */
    static final long REFRESH = 20;
    /** The departure hands over to free flight at this height, m. */
    static final double DEPARTED_AGL = 80.0;
    /** A departure is pushed back along the lane to this far from the threshold, m. */
    static final double LINEUP_ALONG = 6.0;
    /** Spacing between departures off one strip, ticks. */
    static final long DEPARTURE_GAP = 200;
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

    /** A tower key for open ground: a 64 block cell, marked so it never meets a runway threshold's key. */
    private static long fieldKey(double x, double z) {
        return Long.MIN_VALUE | ((long) Math.floorDiv((int) Math.floor(x), 64) << 24) ^ (Math.floorDiv((int) Math.floor(z), 64) & 0xFFFFFFL);
    }

    void reset(VehicleEntity hull) {
        if (hull != null && (rw != null || fieldTower)) RunwayTower.release(hull.level(), key, hull.getId());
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
            case LANDED, GROUNDED -> arr == Arr.TAXI || arr == Arr.TOW || dep != Dep.NONE;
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
        fillOp(goal, hull, sit, rt, next, pilot, pad, engineOut, now);
        // Moving on the ground under a strip operation: no player orders or hands on the hull until it stops.
        boolean busy = arr == Arr.TAXI || arr == Arr.TOW || dep == Dep.PUSHBACK || dep == Dep.TAXI
                || (dep == Dep.ROLL && sit.wheels) || (sit.wheels && rt.activeId() == WingProcedureId.ROLLOUT);
        if (busy) RunwayTraffic.markBusy(hull);
    }

    private void fillOp(DrivePlaneGoal goal, VehicleEntity hull, WingSituation sit, WingRuntime rt, PlaneMode next,
                        @Nullable IHelicopterPilot pilot, @Nullable BlockPos pad, boolean engineOut, long now) {
        switch (next) {
            case TAKEOFF, CLIMBOUT -> departure(goal, hull, sit, rt, pilot, now);
            case LAND_PATTERN, LAND_FINAL, LAND_TAXI -> {
                AirportRegistry.Airport a = pad == null ? null : goal.airportOf(pad);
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

    // --- Departure --------------------------------------------------------------------------------

    private void departure(DrivePlaneGoal goal, VehicleEntity hull, WingSituation sit, WingRuntime rt,
                           @Nullable IHelicopterPilot pilot, long now) {
        WingState s = rt.state();
        if (dep == Dep.NONE) {
            if (!sit.wheels) {
                // Already flying with a takeoff order (an air spawn, a goal rebuild): climb out from here.
                lineupX = s.p.x;
                lineupZ = s.p.z;
                lineupH = GroundProcedures.heading(s);
                dep = Dep.ROLL;
            } else if (!beginDeparture(goal, hull, rt, pilot)) {
                return;
            }
        }
        sit.runway = rw;
        sit.lineupX = lineupX;
        sit.lineupZ = lineupZ;
        sit.lineupHeading = lineupH;
        boolean towered = rw != null || fieldTower;
        boolean cleared = !towered || RunwayTower.request(hull.level(), key, hull.getId(), TowerQueue.Kind.DEPARTURE);
        sit.towerCleared = cleared;
        switch (dep) {
            case WAIT -> {
                if (!cleared || !laneClearAhead(hull)) {
                    park(sit, s);
                    return;
                }
                dep = route != null ? Dep.TAXI : rw != null && rw.apron() && rw.across(s.p.x, s.p.z) < rw.laneAcross() - 2.0
                        ? Dep.PUSHBACK : Dep.ROLL;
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
            case TAXI -> {
                sit.groundOp = WingSituation.GroundOp.TAXI;
                sit.taxiRoute = route;
                if (rt.activeId() == WingProcedureId.TAXI && rt.activeComplete(now)) {
                    route = null;
                    dep = Dep.ROLL;
                }
            }
            case ROLL -> {
                sit.groundOp = WingSituation.GroundOp.DEPART;
                if (sit.wheels && rt.activeId() == WingProcedureId.TAKEOFF_ROLL && rt.activeComplete(now)) {
                    // Rejected and stopped: think again from where it stands.
                    SewvDiag.plane("takeoff rejected #{}", hull.getId());
                    if (towered) RunwayTower.release(hull.level(), key, hull.getId());
                    dep = Dep.NONE;
                    return;
                }
                if (!sit.wheels && (sit.agl >= DEPARTED_AGL || goal.climbOutCapped())) {
                    // Clear of the circuit: the next departure follows after its spacing, not on top of it.
                    if (towered) RunwayTower.release(hull.level(), key, hull.getId(), DEPARTURE_GAP);
                    if (pilot != null && pilot.sewv$getHeliCommand() == IHelicopterPilot.HELI_CMD_TAKEOFF) {
                        pilot.sewv$setHeliCommand(IHelicopterPilot.HELI_CMD_NONE);
                    }
                    SewvDiag.plane("departed #{}", hull.getId());
                    reset(hull);
                }
            }
            default -> { }
        }
    }

    /** Off the stand: which strip, where the roll starts, and whether it is long enough. */
    private boolean beginDeparture(DrivePlaneGoal goal, VehicleEntity hull, WingRuntime rt, @Nullable IHelicopterPilot pilot) {
        DrivePlaneGoal.clearPark(hull);
        RunwayTraffic.release(hull);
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
        double h = GroundProcedures.heading(s);
        if (rw.apron() && across < lane - 2.0) {
            // Pushed back: out onto the lane beside the stand, then tail first down to the threshold end,
            // so the roll has the whole strip. The first leg's end waits in the tow point.
            towX = rw.x(along, lane);
            towZ = rw.z(along, lane);
            lineupX = rw.x(LINEUP_ALONG, lane);
            lineupZ = rw.z(LINEUP_ALONG, lane);
        } else {
            lineupX = rw.x(along, lane);
            lineupZ = rw.z(along, lane);
            boolean aligned = Math.cos(h - rw.heading()) > Math.cos(Math.toRadians(20.0)) && Math.abs(across - lane) < 2.0;
            if (!aligned) {
                route = TaxiRoute.build(rw, af, rt.gravity(), 0.5 * hull.getBbWidth(), List.of(), s.p.x, s.p.z, h,
                        lineupX, lineupZ, rw.heading());
            }
        }
        lineupH = rw.heading();
        DepartureCheck.Verdict go = DepartureCheck.check(rw, af, rt.gravity(), WingAirframe.RHO0,
                rw.along(lineupX, lineupZ), terrainPastEnd(hull));
        if (go != DepartureCheck.Verdict.GO) {
            SewvDiag.plane("departure refused #{}: {}", hull.getId(), go);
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
                if (a.threshold().asLong() == threshold) return a;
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
        for (double d = 20.0; d <= 200.0; d += 20.0) {
            int y = AirframeSupport.surfaceAtLoaded(hull.level(), (int) Math.floor(rw.x(rw.length() + d, rw.laneAcross())),
                    (int) Math.floor(rw.z(rw.length() + d, rw.laneAcross())));
            if (y != Integer.MIN_VALUE) out.add(new double[] {d, y - rw.y()});
        }
        return out;
    }

    /** No other hull on the lane between here and the far end (a single lane runs in strict order). */
    private boolean laneClearAhead(VehicleEntity hull) {
        if (rw == null) return true;
        double from = rw.along(hull.getX(), hull.getZ());
        for (double[] o : laneHulls(hull)) {
            if (o[0] > from + 2.0) return false;
        }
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
            airport = a;
            rw = a.slots().toRunway();
            key = a.threshold().asLong();
            aim = null;
            refreshAt = Long.MIN_VALUE;
        }
        sit.runway = rw;
        if (arr == Arr.TAXI || arr == Arr.TOW) {
            taxiIn(goal, hull, sit, rt, pilot, now);
            return;
        }
        arr = Arr.AIR;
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
        double toStrip = Math.hypot(rw.x(0.0, 0.0) - s.p.x, rw.z(0.0, 0.0) - s.p.z);
        boolean cleared = rolling || (toStrip < TOWER_RANGE
                && RunwayTower.request(hull.level(), key, hull.getId(), TowerQueue.Kind.ARRIVAL));
        if (aim == null) {
            if (noAimSince == Long.MIN_VALUE) noAimSince = now;
            if (now - noAimSince > NO_AIM_TICKS) {
                // Nowhere on this strip to put it down: give the landing up rather than circle forever.
                SewvDiag.plane("landing given up #{}: strip too short or blocked", hull.getId());
                if (pilot != null) {
                    pilot.sewv$setHeliCommand(IHelicopterPilot.HELI_CMD_NONE);
                    pilot.sewv$setHeliLandPos(null);
                }
                DrivePlaneGoal.clearForcedLand(hull);
                reset(hull);
                return;
            }
        } else {
            noAimSince = Long.MIN_VALUE;
        }
        if (aim == null || (!cleared && !inFinal(rt))) {
            // Hold over the field at circuit height until the lane is ours.
            sit.groundOp = WingSituation.GroundOp.HOLDING;
            sit.holdX = rw.x(0.5 * rw.length(), 0.0);
            sit.holdZ = rw.z(0.5 * rw.length(), 0.0);
            sit.hasDestination = false;
            sit.cruiseY = rw.y() + af.patternAgl + 40.0 + STACK_STEP * Math.floorMod(hull.getId(), 3);
            return;
        }
        sit.groundOp = WingSituation.GroundOp.LAND;
        sit.landAim = aim.along();
        sit.stopBy = aim.stopBy();
        sit.shortField = aim.shortField();
        sit.towerCleared = cleared;
        sit.laneBlocked = laneBlocked;
    }

    private static boolean inFinal(WingRuntime rt) {
        return rt.activeProcedure() instanceof LandingProcedures.Land l && l.phase() != LandingProcedures.Phase.PATTERN
                && l.phase() != LandingProcedures.Phase.SPIRAL;
    }

    /** Off the runway: claim a stand and build the way to the lane abeam it; a tug puts it on the stand. */
    private void beginTaxiIn(VehicleEntity hull, WingRuntime rt) {
        WingState s = rt.state();
        arr = Arr.TAXI;
        route = null;
        standX = standZ = Double.NaN;
        if (rw == null || airport == null) return;
        int stand = RunwayTraffic.claim(hull.level(), airport.slots(), hull);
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
        WingState s = rt.state();
        if (arr == Arr.TAXI && route != null && rt.activeId() == WingProcedureId.TAXI && rt.activeComplete(now)) {
            // Abeam the stand: off the lane; the tug takes it from here.
            RunwayTower.release(hull.level(), key, hull.getId());
            arr = Arr.TOW;
        }
        boolean towed = arr == Arr.TOW && rt.activeId() == WingProcedureId.PUSHBACK && rt.activeComplete(now);
        if (route == null || towed) {
            RunwayTower.release(hull.level(), key, hull.getId());
            double heading = rw != null && route != null ? rw.parkHeading() : GroundProcedures.heading(s);
            goal.park((float) Math.toDegrees(heading));
            goal.settleLanded(pilot);
            SewvDiag.plane("parked #{}", hull.getId());
            park(sit, s);
            reset(hull);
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
    private List<double[]> laneHulls(VehicleEntity self) {
        List<double[]> out = new ArrayList<>();
        if (rw == null || airport == null) return out;
        AABB area = airport.slots().area().inflate(0.0, 16.0, 0.0);
        for (VehicleEntity v : self.level().getEntitiesOfClass(VehicleEntity.class, area, v -> v != self && v.isAlive())) {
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
