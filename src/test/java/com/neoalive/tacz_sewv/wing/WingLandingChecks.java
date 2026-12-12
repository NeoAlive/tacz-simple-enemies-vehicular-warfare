package com.neoalive.tacz_sewv.wing;

import java.util.List;
import java.util.Random;

import com.neoalive.tacz_sewv.wing.ground.Runway;
import com.neoalive.tacz_sewv.wing.ground.TouchdownPlanner;
import com.neoalive.tacz_sewv.wing.guidance.LandingProcedures;
import com.neoalive.tacz_sewv.wing.guidance.WingProcedureId;
import com.neoalive.tacz_sewv.wing.guidance.WingSituation;
import com.neoalive.tacz_sewv.wing.physics.WingAirframe;
import com.neoalive.tacz_sewv.wing.physics.WingGear;

/** L1-L7: the arrival, closed loop on a flat strip, every class. */
final class WingLandingChecks {

    static final int ENTRIES = 50;

    private WingLandingChecks() {}

    private static int touchAndGos;

    static void run() {
        for (WingAirframe af : WingSim.table().classes().values()) {
            assisted(af);
            randomEntries(af);
            unstable(af);
            overParked(af);
            blocked(af);
            touchAndGo(af);
            shortField(af);
        }
        assert touchAndGos > 0 : "L6: no class ever took a touch and go";
    }

    private static void assisted(WingAirframe af) {
        Runway rw = WingRunwayChecks.strip(240, 24);
        TouchdownPlanner.Aim aim = aim(af, rw, List.of());
        double d = LandingProcedures.assistedLength(af.approachSpeed);
        assert d >= 80 && d <= 140;
        double a = aim.along() - d;
        Result r = arrive(af, rw, aim, rw.x(a, rw.laneAcross()), rw.z(a, rw.laneAcross()),
                d * Math.tan(af.glideslope), rw.heading(), (sim, sit) -> {
                    sit.assistedRunway = true;
                    sit.finalDistance = d;
                    sit.shortField = true;
                    sit.towerCleared = true;
                    if (sim.tick == 0) {
                        sim.core.s.gear = sim.core.s.flap = 1;
                        sim.core.s.v.set(af.approachSpeed * rw.dirX(), -af.approachSpeed * Math.tan(af.glideslope),
                                af.approachSpeed * rw.dirZ());
                    }
                }, null);
        assert r.landed && r.goArounds == 0 && r.stopAlong < rw.length()
                && r.verdict == WingGear.Verdict.CLEAN : af.name + " assisted landing " + r;
    }

    /** What one arrival did. */
    record Result(boolean landed, double tdAlong, double tdLateral, double sink, double pitch, double roll,
                  WingGear.Verdict verdict, double stopAlong, int goArounds, double seconds, double minOver) {}

    /**
     * Fly an arrival from (x, z, y) heading {@code h} until the rollout hands over or the time runs
     * out. {@code during} may change the situation each tick (an obstacle, a cleared aim).
     */
    static Result arrive(WingAirframe af, Runway rw, TouchdownPlanner.Aim aim, double x, double z, double y, double h,
                         java.util.function.BiConsumer<CtlSim, WingSituation> during, double[] watch) {
        CtlSim sim = new CtlSim(af).start(af.cruiseSpeed, x, y, z);
        sim.core.s.q.identity().rotateY(h);
        sim.core.s.v.set(Math.sin(h) * af.cruiseSpeed, 0.0, Math.cos(h) * af.cruiseSpeed);
        sim.groundY = 0.0;
        WingSituation s = WingRunwayChecks.sit(rw);
        s.groundOp = WingSituation.GroundOp.LAND;
        s.landAim = aim.along();
        s.stopBy = aim.stopBy();
        double tdAlong = Double.NaN, tdLat = Double.NaN, minOver = Double.POSITIVE_INFINITY;
        int goArounds = 0, seen = 0;
        for (int i = 0; i < 20 * 600; i++) {
            if (during != null) during.accept(sim, s);
            sim.fly(s, null);
            assert sim.finite() : af.name + " went non-finite landing";
            var st = sim.core.s;
            if (sim.core.stack.active() instanceof LandingProcedures.Land l) goArounds = Math.max(goArounds, l.goArounds());
            if (watch != null && Math.abs(rw.along(st.p.x, st.p.z) - watch[0]) < 2.0) minOver = Math.min(minOver, st.p.y - watch[1]);
            if (st.touchdowns > seen) {
                seen = st.touchdowns;
                tdAlong = rw.along(st.p.x, st.p.z);
                tdLat = rw.across(st.p.x, st.p.z) - rw.laneAcross();
            }
            if (sim.core.stack.activeId() == WingProcedureId.ROLLOUT
                    && sim.core.stack.complete(st, s, sim.t(), sim.tick)) {
                return new Result(true, tdAlong, tdLat, st.tdSink, st.tdPitch, st.tdRoll, WingGear.judge(af, st),
                        rw.along(st.p.x, st.p.z), goArounds, sim.t(), minOver);
            }
        }
        var st = sim.core.s;
        return new Result(false, tdAlong, tdLat, st.tdSink, st.tdPitch, st.tdRoll, WingGear.judge(af, st),
                rw.along(st.p.x, st.p.z), goArounds, sim.t(), minOver);
    }

    static TouchdownPlanner.Aim aim(WingAirframe af, Runway rw, List<double[]> obstacles) {
        TouchdownPlanner.Aim a = TouchdownPlanner.plan(rw, af, WingSim.G, WingSim.RHO, obstacles, 1.0);
        assert a != null : af.name + " cannot land on the test strip";
        return a;
    }

    static void clean(WingAirframe af, Runway rw, TouchdownPlanner.Aim aim, Result r, String tag) {
        assert r.landed() : tag + ": " + af.name + " never finished the rollout";
        assert r.verdict() == WingGear.Verdict.CLEAN : tag + ": " + af.name + " touchdown " + r.verdict() + " sink " + r.sink();
        assert r.sink() < 2.0 : tag + ": " + af.name + " sank " + r.sink() + " m/s onto the strip";
        assert Math.abs(r.roll()) < Math.toRadians(5.0) : tag + ": " + af.name + " touched down banked " + Math.toDegrees(r.roll());
        assert r.pitch() > Math.toRadians(-1.0) && r.pitch() < Math.toRadians(12.0)
                : tag + ": " + af.name + " touched down at pitch " + Math.toDegrees(r.pitch());
        assert Math.abs(r.tdLateral()) < 1.5 : tag + ": " + af.name + " touched down " + r.tdLateral() + " off the centre line";
        assert r.tdAlong() > aim.along() - 10.0 && r.tdAlong() < aim.stopBy()
                : tag + ": " + af.name + " touched down at " + r.tdAlong() + " (aim " + aim.along() + ")";
        double rollout = TouchdownPlanner.STOP_MARGIN * WingGear.stopDistance(af, WingSim.G, WingSim.RHO, af.approachSpeed, 1.0, 1.0);
        assert r.stopAlong() < Math.min(Math.max(aim.stopBy(), r.tdAlong() + rollout) + 20.0, rw.length())
                : tag + ": " + af.name + " touched down at " + r.tdAlong() + " and rolled to " + r.stopAlong();
    }

    /** L1: from anywhere within 2 km, at any heading, a circuit and a clean landing. */
    private static void randomEntries(WingAirframe af) {
        Runway rw = WingRunwayChecks.strip(400, 24);
        TouchdownPlanner.Aim aim = aim(af, rw, List.of());
        Random rnd = new Random(0x1A2D1L ^ af.name.hashCode());
        double worstSink = 0.0, worstLat = 0.0, worstTime = 0.0;
        int arounds = 0;
        for (int k = 0; k < ENTRIES; k++) {
            double ang = rnd.nextDouble() * 2.0 * Math.PI, dist = 600.0 + rnd.nextDouble() * 1400.0;
            double x = rw.x(rw.length() * 0.5, 0.0) + Math.sin(ang) * dist, z = rw.z(rw.length() * 0.5, 0.0) + Math.cos(ang) * dist;
            Result r = arrive(af, rw, aim, x, z, 100.0 + rnd.nextDouble() * 100.0, rnd.nextDouble() * 2.0 * Math.PI, null, null);
            clean(af, rw, aim, r, "L1 #" + k);
            assert r.goArounds() <= 1 : "L1 #" + k + ": " + af.name + " went around " + r.goArounds() + " times";
            worstSink = Math.max(worstSink, r.sink());
            worstLat = Math.max(worstLat, Math.abs(r.tdLateral()));
            worstTime = Math.max(worstTime, r.seconds());
            arounds += r.goArounds();
        }
        System.out.printf("L1 %s %d arrivals: worst sink %.2f m/s, worst lateral %.2f, slowest %.0f s, go-arounds %d%n",
                af.name, ENTRIES, worstSink, worstLat, worstTime, arounds);
    }

    /** L2: a gust on short final throws the speed out of the gate: it goes around and lands on the next circuit. */
    private static void unstable(WingAirframe af) {
        Runway rw = WingRunwayChecks.strip(400, 24);
        TouchdownPlanner.Aim aim = aim(af, rw, List.of());
        boolean[] gust = {false};
        double gate = Math.max(5.0, Math.min(60.0, 0.5 * LandingProcedures.finalLength(af, WingSim.G) * Math.tan(af.glideslope)));
        Result r = arrive(af, rw, aim, rw.x(-1200.0, rw.laneAcross()), rw.z(-1200.0, rw.laneAcross()), 100.0, rw.heading(),
                (sim, s) -> {
                    if (!gust[0] && sim.core.s.p.y < gate - 0.5 && sim.core.stack.active() instanceof LandingProcedures.Land l
                            && l.phase() == LandingProcedures.Phase.FINAL) {
                        sim.core.s.v.mul(1.35);
                        gust[0] = true;
                    }
                }, null);
        assert gust[0] : "L2: " + af.name + " never reached short final";
        clean(af, rw, aim, r, "L2");
        assert r.goArounds() >= 1 : "L2: " + af.name + " landed off an unstable approach";
        System.out.printf("L2 %s gust on final: %d go-around, landed after %.0f s%n", af.name, r.goArounds(), r.seconds());
    }

    /** L3: a single lane with a hull parked on it: the path clears it by the planner's margin. */
    private static void overParked(WingAirframe af) {
        Runway rw = WingRunwayChecks.strip(400, 15);
        double[] hull = {40.0, 5.0};
        TouchdownPlanner.Aim aim = TouchdownPlanner.plan(rw, af, WingSim.G, WingSim.RHO, List.of(hull), 1.0);
        if (aim == null) {
            System.out.printf("L3 %s refused a single lane with a hull on it (too short to clear it)%n", af.name);
            return;
        }
        Result r = arrive(af, rw, aim, rw.x(-1200.0, 0.0), rw.z(-1200.0, 0.0), 120.0, rw.heading(), null, hull);
        clean(af, rw, aim, r, "L3");
        System.out.printf("L3 %s over a parked hull with %.1f m to spare%n", af.name, r.minOver());
        assert r.minOver() >= TouchdownPlanner.CLEARANCE - 1.0 : "L3: " + af.name + " passed " + r.minOver() + " m over a parked hull";
    }

    /** L4/L5: the lane fouled, or no clearance, on short final: a go-around, then a landing once clear. */
    private static void blocked(WingAirframe af) {
        Runway rw = WingRunwayChecks.strip(400, 24);
        TouchdownPlanner.Aim aim = aim(af, rw, List.of());
        int[] phase = {0};
        double lowAt = Math.max(5.0, 0.8 * LandingProcedures.finalLength(af, WingSim.G) * Math.tan(af.glideslope));
        double highAt = 0.6 * af.patternAgl;
        Result r = arrive(af, rw, aim, rw.x(-1200.0, rw.laneAcross()), rw.z(-1200.0, rw.laneAcross()), 100.0, rw.heading(),
                (sim, s) -> {
                    boolean low = sim.core.s.p.y < lowAt && sim.core.stack.active() instanceof LandingProcedures.Land l
                            && l.phase() == LandingProcedures.Phase.FINAL;
                    if (phase[0] == 0 && low) {
                        s.laneBlocked = true;
                        phase[0] = 1;
                    } else if (phase[0] == 1 && sim.core.s.p.y > highAt) {
                        s.laneBlocked = false;
                        s.towerCleared = false;
                        phase[0] = 2;
                    } else if (phase[0] == 2 && sim.core.stack.active() instanceof LandingProcedures.Land l
                            && l.goArounds() >= 2) {
                        s.towerCleared = true;
                        phase[0] = 3;
                    }
                }, null);
        clean(af, rw, aim, r, "L4/L5");
        assert r.goArounds() >= 2 : "L4/L5: " + af.name + " went around only " + r.goArounds() + " times";
        System.out.printf("L4/L5 %s fouled lane and no clearance: %d go-arounds, landed after %.0f s%n", af.name,
                r.goArounds(), r.seconds());
    }

    /** L6: aimed too deep to stop: a touch and go, then a landing on the proper aim. */
    private static void touchAndGo(WingAirframe af) {
        Runway rw = WingRunwayChecks.strip(400, 24);
        TouchdownPlanner.Aim good = aim(af, rw, List.of());
        double stop = WingGear.stopDistance(af, WingSim.G, WingSim.RHO, af.approachSpeed, 1.0, 1.0);
        double floatBy = 0.6 * af.flareHeight / Math.tan(af.glideslope);
        double td = rw.length() - 0.4 * stop;
        TouchdownPlanner.Aim deep = new TouchdownPlanner.Aim(td - floatBy, td, rw.length());
        boolean[] went = {false};
        Result r = arrive(af, rw, deep, rw.x(-1200.0, rw.laneAcross()), rw.z(-1200.0, rw.laneAcross()), 100.0, rw.heading(),
                (sim, s) -> {
                    if (sim.core.stack.active() instanceof LandingProcedures.Rollout ro && ro.goingAround()) went[0] = true;
                    if (went[0] && !sim.core.s.onGround()) {
                        s.landAim = good.along();
                        s.stopBy = good.stopBy();
                    }
                }, null);
        if (!went[0]) {
            // Brakes and reverse were enough: a pilot stops rather than goes. It must stop on the strip.
            assert r.landed() && r.stopAlong() <= rw.length() : "L6: " + af.name + " neither went around nor stopped";
            System.out.printf("L6 %s stopped on the strip from a deep touchdown at %.0f, %.0f m left%n", af.name,
                    r.tdAlong(), rw.length() - r.stopAlong());
            return;
        }
        touchAndGos++;
        clean(af, rw, good, r, "L6");
        System.out.printf("L6 %s touch and go, landed after %.0f s at %.0f (aim %.0f), stopped %.0f%n", af.name, r.seconds(),
                r.tdAlong(), good.along(), r.stopAlong());
    }

    /** L7: a strip built short (83 blocks, as players build them): in at the threshold, stopped before the end. */
    private static void shortField(WingAirframe af) {
        Runway rw = WingRunwayChecks.strip(83, 26);
        TouchdownPlanner.Aim aim = TouchdownPlanner.plan(rw, af, WingSim.G, WingSim.RHO, List.of(), af.reverseThrust > 0.0 ? 1.0 : 0.0);
        assert aim != null : "L7: " + af.name + " refused an 83 block strip";
        Result r = arrive(af, rw, aim, rw.x(-1200.0, rw.laneAcross()), rw.z(-1200.0, rw.laneAcross()), 100.0, rw.heading(),
                (sim, s) -> s.shortField = aim.shortField(), null);
        assert r.landed() : "L7: " + af.name + " never finished the rollout";
        assert r.verdict() == WingGear.Verdict.CLEAN : "L7: " + af.name + " touchdown " + r.verdict();
        assert r.tdAlong() > 0.0 : "L7: " + af.name + " touched down short at " + r.tdAlong();
        assert r.stopAlong() <= rw.length() : "L7: " + af.name + " ran off the end to " + r.stopAlong();
        System.out.printf("L7 %s short field %s: down at %.0f, stopped at %.0f of %.0f%n", af.name,
                aim.shortField() ? "(assisted)" : "(normal)", r.tdAlong(), r.stopAlong(), rw.length());
    }
}
