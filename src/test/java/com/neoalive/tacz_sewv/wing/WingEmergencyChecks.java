package com.neoalive.tacz_sewv.wing;

import java.util.List;
import java.util.function.DoubleBinaryOperator;

import com.neoalive.tacz_sewv.wing.ground.FieldScan;
import com.neoalive.tacz_sewv.wing.ground.Runway;
import com.neoalive.tacz_sewv.wing.ground.TouchdownPlanner;
import com.neoalive.tacz_sewv.wing.guidance.WingProcedureId;
import com.neoalive.tacz_sewv.wing.guidance.WingSituation;
import com.neoalive.tacz_sewv.wing.physics.WingAirframe;
import com.neoalive.tacz_sewv.wing.physics.WingGear;
import com.neoalive.tacz_sewv.wing.physics.WingState;

/** E1-E3: engine out, a field found by the search, a dead-stick landing on it. */
final class WingEmergencyChecks {

    static final int BUDGET = 64;

    private WingEmergencyChecks() {}

    static void run() {
        for (WingAirframe af : WingSim.table().classes().values()) {
            deadStick(af, true);
            deadStick(af, false);
        }
    }

    /** Rough ground everywhere but one flat field (or, without {@code full}, a patch too short). */
    static DoubleBinaryOperator terrain(double fx, double fz, double length, boolean full) {
        double len = full ? length + 140.0 : 0.6 * length;
        return (x, z) -> {
            if (Math.abs(x - fx) < 0.5 * len && Math.abs(z - fz) < 30.0) return 0.0;
            return 4.0 + 3.0 * Math.sin(x / 7.0) * Math.cos(z / 5.0) + 2.0 * Math.sin((x + z) / 3.0);
        };
    }

    private static void deadStick(WingAirframe af, boolean full) {
        String tag = full ? "E1" : "E2";
        double need = FieldScan.requiredLength(af, WingSim.G, WingSim.RHO);
        double fx = 300.0, fz = 100.0;
        DoubleBinaryOperator ground = terrain(fx, fz, need, full);
        FieldScan scan = new FieldScan(af, WingSim.G, WingSim.RHO, 0.0, 0.0, 300.0, ground, (x, z) -> true);
        int steps = 0, worst = 0, line = (int) Math.ceil(3.0 * (need + 16.0) / 2.0 + need / 8.0) + 12;
        while (!scan.done()) {
            int before = scan.reads();
            scan.step(BUDGET);
            worst = Math.max(worst, scan.reads() - before);
            steps++;
            assert steps < 100000 : tag + ": " + af.name + " search never ends";
        }
        assert worst <= BUDGET + line : "E3: " + af.name + " read " + worst + " columns in one step";
        FieldScan.Site site = scan.result();
        assert site != null : tag + ": " + af.name + " found nowhere at all to land";
        Runway rw = site.runway();
        if (full) {
            assert site.full() : "E1: " + af.name + " missed the full-length field";
            double mx = rw.x(0.5 * rw.length(), 0.0), mz = rw.z(0.5 * rw.length(), 0.0);
            assert Math.abs(mz - fz) < 30.0 && Math.abs(mx - fx) < 0.5 * (need + 140.0) : "E1: " + af.name + " picked rough ground";
        }
        TouchdownPlanner.Aim aim = TouchdownPlanner.plan(rw, af, WingSim.G, WingSim.RHO, List.of(), 0.0, false);
        if (aim == null) aim = new TouchdownPlanner.Aim(0.1 * rw.length(), 0.2 * rw.length(), rw.length());

        CtlSim sim = new CtlSim(af).start(af.cruiseSpeed, 0.0, 300.0, 0.0);
        sim.groundY = 0.0;
        sim.core.s.fuel = 0.0;
        sim.core.s.engine = WingState.Engine.OFF;
        WingSituation s = WingRunwayChecks.sit(rw);
        s.groundOp = WingSituation.GroundOp.LAND;
        s.engineOut = true;
        s.landAim = aim.along();
        s.stopBy = aim.stopBy();
        s.cruiseY = Double.NaN;
        double tdAlong = Double.NaN, tdLat = Double.NaN;
        boolean done = false;
        for (int i = 0; i < 20 * 600 && !done; i++) {
            sim.fly(s, ground);
            assert sim.finite() : tag + ": " + af.name + " went non-finite";
            var st = sim.core.s;
            if (st.touchdowns > 0 && Double.isNaN(tdAlong)) {
                tdAlong = rw.along(st.p.x, st.p.z);
                tdLat = rw.across(st.p.x, st.p.z);
            }
            if (st.touchdowns > 0 && st.onGround() && Math.abs(sim.speed()) < af.taxiSpeed) done = true;
            if (sim.core.stack.activeId() == WingProcedureId.ROLLOUT && sim.core.stack.complete(st, s, sim.t(), sim.tick)) done = true;
        }
        var st = sim.core.s;
        assert !Double.isNaN(tdAlong) : tag + ": " + af.name + " never came down";
        System.out.printf("%s %s dead stick from 300 m: down at %.0f of %.0f (aim %.0f), lateral %.1f, sink %.2f, pitch %.1f, roll %.1f, %s, %.0f s%n",
                tag, af.name, tdAlong, rw.length(), aim.along(), tdLat, st.tdSink, Math.toDegrees(st.tdPitch),
                Math.toDegrees(st.tdRoll), WingGear.judge(af, st), sim.t());
        assert Math.abs(st.tdRoll) < Math.toRadians(20.0) && Math.abs(st.tdPitch) < Math.toRadians(30.0)
                : tag + ": " + af.name + " came down out of control";
        if (full) {
            assert tdAlong > -5.0 && tdAlong < rw.length() : "E1: " + af.name + " missed the field: " + tdAlong;
            assert Math.abs(tdLat) < 0.5 * rw.width() + 1.0 : "E1: " + af.name + " came down " + tdLat + " off the field's line";
            assert st.tdSink < 3.0 && WingGear.judge(af, st) != WingGear.Verdict.BELLY : "E1: " + af.name + " struck the field";
        }
    }
}
