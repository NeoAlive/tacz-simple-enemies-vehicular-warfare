package com.neoalive.tacz_sewv.wing;

import java.util.List;

import com.neoalive.tacz_sewv.wing.ground.Runway;
import com.neoalive.tacz_sewv.wing.ground.TaxiRoute;
import com.neoalive.tacz_sewv.wing.guidance.WingProcedureId;
import com.neoalive.tacz_sewv.wing.guidance.WingSituation;
import com.neoalive.tacz_sewv.wing.physics.WingAirframe;
import com.neoalive.tacz_sewv.wing.physics.WingGear;

/** T1-T3: taxi, pushback and the takeoff, closed loop on a flat strip, every class. */
final class WingRunwayChecks {

    private WingRunwayChecks() {}

    static void run() {
        for (WingAirframe af : WingSim.table().classes().values()) {
            taxiAndPushback(af);
            takeoff(af);
            reject(af);
        }
    }

    static Runway strip(int length, int width) {
        return RunwayOpsSelfCheck.strip(length, width);
    }

    static WingSituation sit(Runway rw) {
        WingSituation s = new WingSituation();
        s.runway = rw;
        s.floor = new double[0];
        s.cruiseY = 120.0;
        return s;
    }

    static double heading(CtlSim sim) {
        return com.neoalive.tacz_sewv.wing.guidance.GroundProcedures.heading(sim.core.s);
    }

    static double wrap(double a) {
        while (a > Math.PI) a -= 2.0 * Math.PI;
        while (a < -Math.PI) a += 2.0 * Math.PI;
        return a;
    }

    /** T1: from the end of a rollout, round in the clear run, back down the lane, into the stand; then pushed back onto the lane. */
    private static void taxiAndPushback(WingAirframe af) {
        Runway rw = strip(240, 24);
        int own = 2;
        double[] stand = rw.slots().get(own);
        double sx = rw.x(stand[0], stand[1]), sz = rw.z(stand[0], stand[1]);
        double lane = rw.laneAcross();
        double end = rw.length() - 3.0 * TaxiRoute.noseRadius(af);
        double half = 0.5 * Math.min(af.span, 9.0);
        CtlSim sim = new CtlSim(af).park(rw.x(end, lane), rw.z(end, lane), rw.heading());
        WingSituation s = sit(rw);
        s.groundOp = WingSituation.GroundOp.TAXI;
        s.taxiRoute = TaxiRoute.build(rw, af, WingSim.G, half, rw.standsBut(own), sim.core.s.p.x, sim.core.s.p.z,
                rw.heading(), sx, sz, rw.parkHeading());
        List<double[]> others = rw.standsBut(own);
        double worstTrack = 0.0;
        int i = 0;
        for (; i < 20 * 240; i++) {
            sim.fly(s, null);
            assert sim.finite() : "T1: " + af.name + " went non-finite taxiing";
            var p = sim.core.s.p;
            double a = rw.along(p.x, p.z), c = rw.across(p.x, p.z);
            assert rw.inside(a, c, 0.0) : "T1: " + af.name + " left the strip at " + a + "," + c;
            for (double[] b : others) {
                assert !(a > b[0] && a < b[1] && c > b[2] && c < b[3]) : "T1: " + af.name + " drove into a stand at " + a + "," + c;
            }
            double near = Double.POSITIVE_INFINITY;
            for (int k = 0; k < s.taxiRoute.size(); k++) {
                near = Math.min(near, Math.hypot(s.taxiRoute.x[k] - p.x, s.taxiRoute.z[k] - p.z));
            }
            worstTrack = Math.max(worstTrack, near);
            if (sim.core.stack.complete(sim.core.s, s, sim.t(), sim.tick)) break;
        }
        double miss = Math.hypot(sx - sim.core.s.p.x, sz - sim.core.s.p.z);
        double yaw = Math.toDegrees(Math.abs(wrap(rw.parkHeading() - heading(sim))));
        System.out.printf("T1 %s taxi in %.0f s, worst track %.2f, stand miss %.2f, yaw %.1f%n", af.name, i / 20.0,
                worstTrack, miss, yaw);
        assert worstTrack < Math.max(1.5, 0.2 * af.wheelbase) : "T1: " + af.name + " strayed " + worstTrack + " off the route";
        assert miss < 0.6 && yaw < 5.0 : "T1: " + af.name + " parked " + miss + " m / " + yaw + " deg off its stand";

        // Park, then push back onto the lane, facing down the strip.
        s.groundOp = WingSituation.GroundOp.PARK;
        s.standX = sx;
        s.standZ = sz;
        s.standHeading = rw.parkHeading();
        for (int t = 0; t < 40; t++) sim.fly(s, null);
        s.groundOp = WingSituation.GroundOp.PUSHBACK;
        s.taxiStep = 0.30;
        s.lineupX = rw.x(stand[0] + 4.0, lane);
        s.lineupZ = rw.z(stand[0] + 4.0, lane);
        s.lineupHeading = rw.heading();
        int t = 0;
        for (; t < 20 * 120; t++) {
            sim.fly(s, null);
            if (sim.core.stack.activeId() == WingProcedureId.PUSHBACK && sim.core.stack.complete(sim.core.s, s, sim.t(), sim.tick)) break;
        }
        double off = Math.hypot(s.lineupX - sim.core.s.p.x, s.lineupZ - sim.core.s.p.z);
        System.out.printf("T1 %s pushback %.0f s, off lineup %.2f%n", af.name, t / 20.0, off);
        assert t < 120 : "default towing speed too slow";
        assert off < 0.3 && Math.abs(wrap(s.lineupHeading - heading(sim))) < Math.toRadians(2.0)
                : "T1: " + af.name + " pushback ended " + off + " m off";
    }

    /** T2: full power from the lineup, rotation at Vr, liftoff within the estimate, gear up, out to 80 m. */
    private static void takeoff(WingAirframe af) {
        Runway rw = strip(400, 24);
        double lane = rw.laneAcross();
        CtlSim sim = new CtlSim(af).park(rw.x(5.0, lane), rw.z(5.0, lane), rw.heading());
        WingSituation s = sit(rw);
        s.groundOp = WingSituation.GroundOp.DEPART;
        s.lineupX = sim.core.s.p.x;
        s.lineupZ = sim.core.s.p.z;
        s.lineupHeading = rw.heading();
        sim.core.s.q.rotateY(1.7).rotateX(0.13).rotateZ(-0.4);
        sim.core.s.w.set(0.1, -0.5, 0.3);
        sim.core.s.wow = 7;
        double liftoff = Double.NaN, worstLine = 0.0, maxPitch = 0.0, gearAt = Double.NaN, vLof = Double.NaN;
        boolean airborne = false;
        int clear = 0;
        double firstClear = Double.NaN, firstV = Double.NaN;
        for (int i = 0; i < 20 * 90 && sim.core.s.p.y < 80.0; i++) {
            sim.fly(s, null);
            if (i == 0) {
                assert Math.abs(wrap(heading(sim) - rw.heading())) < 0.01 : af.name + " did not align";
                assert Math.abs(WingGear.roll(sim.core.s)) < 0.01 : af.name + " rolled at lineup";
                assert Math.abs(WingGear.pitch(sim.core.s)) < 0.03 : af.name + " pitched at lineup";
            }
            assert sim.finite() : "T2: " + af.name + " went non-finite";
            var p = sim.core.s.p;
            if (sim.core.s.onGround()) {
                assert !airborne : "T2: " + af.name + " settled back onto the strip after liftoff";
                worstLine = Math.max(worstLine, Math.abs(rw.across(p.x, p.z) - lane));
                maxPitch = Math.max(maxPitch, WingGear.pitch(sim.core.s));
                clear = 0;
            } else {
                if (clear++ == 0) {
                    firstClear = rw.along(p.x, p.z) - 5.0;
                    firstV = sim.speed();
                }
                if (clear >= 20 && !airborne) {
                    airborne = true;
                    liftoff = firstClear;
                    vLof = firstV;
                }
            }
            if (airborne && Double.isNaN(gearAt) && !sim.core.u.gearDown) gearAt = p.y;
            if (airborne && sim.t() > 0.0) assert p.y > -0.1 : "T2: " + af.name + " sank to " + p.y + " after liftoff";
        }
        double est = WingGear.liftoffRoll(af, WingSim.G, WingSim.RHO);
        System.out.printf("T2 %s liftoff at %.0f m/s (Vr %.0f) after %.0f m (estimate %.0f), line %.2f, max pitch on wheels %.1f, gear up at %.0f m, %.0f m at %.0f s%n",
                af.name, vLof, af.vRotate, liftoff, est, worstLine, Math.toDegrees(maxPitch), gearAt, sim.core.s.p.y, sim.t());
        assert airborne : "T2: " + af.name + " never lifted off";
        assert Math.abs(liftoff - est) < 0.25 * est + 5.0 : "T2: " + af.name + " lifted off after " + liftoff + " m, estimate " + est;
        assert worstLine < 1.0 : "T2: " + af.name + " wandered " + worstLine + " off the centre line";
        assert maxPitch < af.rotatePitch + Math.toRadians(3.0) : "T2: " + af.name + " over-rotated on the wheels";
        assert gearAt < 20.0 : "T2: " + af.name + " gear still down at " + gearAt + " m";
        assert sim.core.s.p.y >= 80.0 : "T2: " + af.name + " reached only " + sim.core.s.p.y + " m";
    }

    /** T3: a strip too short for the roll: the takeoff is rejected and the hull stops on it. */
    private static void reject(WingAirframe af) {
        double est = WingGear.groundRoll(af, WingSim.G, WingSim.RHO, af.flapTakeoff, af.vRotate);
        int length = (int) Math.ceil(1.05 * est) + 10;
        Runway rw = strip(Math.max(length, 64), 24);
        double lane = rw.laneAcross();
        double start = rw.length() - 1.05 * est;
        CtlSim sim = new CtlSim(af).park(rw.x(start, lane), rw.z(start, lane), rw.heading());
        WingSituation s = sit(rw);
        s.groundOp = WingSituation.GroundOp.DEPART;
        s.lineupX = sim.core.s.p.x;
        s.lineupZ = sim.core.s.p.z;
        s.lineupHeading = rw.heading();
        int i = 0;
        for (; i < 20 * 60; i++) {
            sim.fly(s, null);
            assert sim.core.s.onGround() : "T3: " + af.name + " lifted off a strip it should have rejected";
            if (sim.core.stack.complete(sim.core.s, s, sim.t(), sim.tick)) break;
        }
        double a = rw.along(sim.core.s.p.x, sim.core.s.p.z);
        System.out.printf("T3 %s rejected, stopped %.0f m from the end%n", af.name, rw.length() - a);
        assert a < rw.length() : "T3: " + af.name + " overran by " + (a - rw.length());
    }
}
