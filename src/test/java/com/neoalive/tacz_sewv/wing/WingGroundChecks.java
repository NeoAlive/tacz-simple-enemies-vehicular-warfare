package com.neoalive.tacz_sewv.wing;

import org.joml.Vector3d;

import com.neoalive.tacz_sewv.heli.physics.McPose;
import com.neoalive.tacz_sewv.wing.physics.WingAirframe;
import com.neoalive.tacz_sewv.wing.physics.WingGear;

/** W11-W15: the wheels, open loop, every class. */
final class WingGroundChecks {

    private WingGroundChecks() {}

    static void run() {
        for (WingAirframe af : WingSim.table().classes().values()) {
            rests(af);
            brakes(af);
            pivots(af);
            groundRoll(af);
            touchdowns(af);
        }
    }

    private static double heading(WingSim sim) {
        Vector3d f = sim.s.q.transform(new Vector3d(0.0, 0.0, 1.0));
        return StrictMath.atan2(f.x, f.z);
    }

    private static double ground(WingSim sim) {
        return StrictMath.sqrt(sim.s.v.x * sim.s.v.x + sim.s.v.z * sim.s.v.z);
    }

    /** W11: parked on its gear for 30 s it neither creeps nor rocks. */
    private static void rests(WingAirframe af) {
        WingSim sim = new WingSim(af).park();
        sim.run(2.0);
        Vector3d settled = new Vector3d(sim.s.p);
        sim.run(30.0);
        assert sim.finite() : "W11: " + af.name + " went non-finite parked";
        assert sim.s.wow == 7 : "W11: " + af.name + " not on all three wheels: " + sim.s.wow;
        assert sim.s.p.distance(settled) < 0.05 : "W11: " + af.name + " crept " + sim.s.p.distance(settled);
        assert sim.s.w.length() < 1.0E-3 : "W11: " + af.name + " still rocking " + sim.s.w;
        assert sim.s.p.y > -2.0 * 0.05 && sim.s.p.y <= 0.0 : "W11: " + af.name + " rests at y " + sim.s.p.y;
    }

    /** W12: full wheel brakes from approach speed stop within the planners' estimate. */
    private static void brakes(WingAirframe af) {
        WingSim sim = new WingSim(af).park();
        sim.run(1.0);
        double v0 = 0.9 * af.approachSpeed;
        sim.s.v.set(0.0, 0.0, v0);
        sim.s.flap = sim.u.flap = 1.0;
        sim.s.brake = sim.u.brake = 1.0;
        sim.u.elevator = -0.3;
        double z0 = sim.s.p.z;
        for (int i = 0; i < 20 * 60 && ground(sim) > 0.2; i++) {
            sim.tick();
            assert sim.s.onGround() : "W12: " + af.name + " left the ground braking at " + ground(sim);
        }
        double got = sim.s.p.z - z0;
        double want = WingGear.stopDistance(af, WingSim.G, WingSim.RHO, v0, 1.0, 0.0);
        System.out.printf("W12 %s stop from %.0f m/s: %.0f m (estimate %.0f)%n", af.name, v0, got, want);
        assert Math.abs(got - want) < 0.15 * want : "W12: " + af.name + " stopped in " + got + " m, estimate " + want;
    }

    /** W13: a locked port main pivots the hull about that wheel. */
    private static void pivots(WingAirframe af) {
        WingSim sim = new WingSim(af).park();
        sim.run(1.0);
        sim.u.brakeL = 1.0;
        sim.u.brakeR = 0.0;
        sim.u.caster = true;
        sim.s.throttle = sim.u.throttle = 0.25;
        double psi0 = heading(sim), path = 0.0;
        Vector3d prev = new Vector3d(sim.s.p);
        for (int i = 0; i < 20 * 60 && Math.abs(heading(sim) - psi0) < StrictMath.toRadians(90.0); i++) {
            sim.tick();
            path += sim.s.p.distance(prev);
            prev.set(sim.s.p);
            if (ground(sim) > 3.0) sim.u.throttle = 0.0;
            else if (ground(sim) < 1.0) sim.u.throttle = 0.25;
        }
        double turned = Math.abs(heading(sim) - psi0);
        assert turned >= StrictMath.toRadians(89.0) : "W13: " + af.name + " pivoted only " + StrictMath.toDegrees(turned);
        double radius = path / turned;
        double back = af.wheelbase * af.mainFraction;
        double want = StrictMath.sqrt(0.25 * af.track * af.track + back * back);
        System.out.printf("W13 %s pivot radius %.1f (wheel offset %.1f)%n", af.name, radius, want);
        assert radius < 1.2 * want + 0.5 : "W13: " + af.name + " pivot radius " + radius + " for wheel offset " + want;
    }

    /** W14: a full-thrust roll reaches rotation speed in the distance the planners estimate. */
    private static void groundRoll(WingAirframe af) {
        WingSim sim = new WingSim(af).park();
        sim.run(1.0);
        sim.u.brakeL = sim.u.brakeR = 0.0;
        sim.s.flap = sim.u.flap = af.flapTakeoff;
        sim.s.throttle = sim.u.throttle = 1.0;
        double z0 = sim.s.p.z;
        for (int i = 0; i < 20 * 120 && sim.speed() < af.vRotate; i++) sim.tick();
        double got = sim.s.p.z - z0;
        double want = WingGear.groundRoll(af, WingSim.G, WingSim.RHO, af.flapTakeoff, af.vRotate);
        System.out.printf("W14 %s roll to %.0f m/s: %.0f m (estimate %.0f)%n", af.name, af.vRotate, got, want);
        assert sim.speed() >= af.vRotate : "W14: " + af.name + " never reached rotation speed";
        assert Math.abs(got - want) < 0.15 * want : "W14: " + af.name + " rolled " + got + " m, estimate " + want;
    }

    /** W15: belly and hard contacts are strikes; a normal flare is not. */
    private static void touchdowns(WingAirframe af) {
        assert drop(af, false, af.approachSpeed, 1.0, 6.0) == WingGear.Verdict.BELLY : "W15: " + af.name + " belly landing not judged";
        assert drop(af, true, af.approachSpeed, af.maxSink + 2.0, 6.0) == WingGear.Verdict.HARD : "W15: " + af.name + " hard landing not judged";
        WingGear.Verdict soft = drop(af, true, af.approachSpeed, 1.5, 8.0);
        assert soft == WingGear.Verdict.CLEAN : "W15: " + af.name + " normal touchdown judged " + soft;
    }

    private static WingGear.Verdict drop(WingAirframe af, boolean gear, double v, double sink, double pitchDeg) {
        WingSim sim = new WingSim(af);
        sim.groundY = 0.0;
        // The lowest wheel a hair above the ground, so gravity adds nothing to the sink.
        double tail = af.tailWheel ? af.wheelbase * (1.0 - af.mainFraction) : af.wheelbase * af.mainFraction;
        sim.s.p.set(0.0, 0.01 + tail * StrictMath.sin(StrictMath.toRadians(pitchDeg)), 0.0);
        sim.s.v.set(0.0, -sink, v);
        sim.s.q.set(McPose.toQuat(0.0, -pitchDeg, 0.0));
        sim.s.w.zero();
        sim.s.gear = gear ? 1.0 : 0.0;
        sim.u.gearDown = gear;
        sim.s.throttle = sim.u.throttle = 0.0;
        for (int i = 0; i < 40 && sim.s.touchdowns == 0; i++) sim.tick();
        assert sim.s.touchdowns > 0 : "W15: " + af.name + " never touched down";
        return WingGear.judge(af, sim.s);
    }
}
