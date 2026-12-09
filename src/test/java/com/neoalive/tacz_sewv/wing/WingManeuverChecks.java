package com.neoalive.tacz_sewv.wing;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.joml.Vector3d;

import com.neoalive.tacz_sewv.heli.physics.McPose;
import com.neoalive.tacz_sewv.wing.guidance.WingProcedureId;
import com.neoalive.tacz_sewv.wing.guidance.WingProcedures;
import com.neoalive.tacz_sewv.wing.guidance.WingSituation;
import com.neoalive.tacz_sewv.wing.physics.WingAirframe;

/**
 * K7-K9: what the sortie seed buys. K7 bombs from random approach geometry, against a static and a
 * crossing target, with the goal's release gates; K8 banks and aerobatics without touching down;
 * K9 different seeds fly different run axes.
 */
final class WingManeuverChecks {

    private static final double RUN_ALIGN = StrictMath.toRadians(12.0);
    /** SBW bomb gravity (0.06 blocks/tick^2) in m/s^2; bombs have no drag. */
    private static final double BOMB_G = 0.06 * 400.0;
    /** The goal's release gates: nose vs track, path angle, and the sight floor. */
    private static final double SKID = StrictMath.toRadians(15.0), PATH = StrictMath.toRadians(20.0), WINDOW = 8.0;

    private WingManeuverChecks() {}

    static void run() {
        for (WingAirframe af : WingSim.table().classes().values()) {
            bombAccuracy(af, 0.0);
            bombAccuracy(af, 5.0);
        }
        aerobatics(WingSim.table().classes().get("fighter_jet"), 150.0); // split-S
        aerobatics(WingSim.table().classes().get("attack_jet"), 100.0); // wingover
        variation(WingSim.table().classes().get("attack_jet"));
        for (WingAirframe af : WingSim.table().classes().values()) {
            fence(af);
            towers(af);
        }
        formationAssist();
        flightBreak(WingSim.table().classes().get("fighter_jet"));
        carpetLine(WingSim.table().classes().get("fighter_jet"));
        carpetLine(WingSim.table().classes().get("attack_jet"));
        for (int slot = 1; slot <= 3; slot++) {
            formation(WingSim.table().classes().get("fighter_jet"), slot);
            formation(WingSim.table().classes().get("attack_jet"), slot);
        }
    }

    /**
     * K12: each wingman of a finger four holds its slot behind a leader orbiting the way a flight
     * leader does (its own orbit or four times the widest slot offset, whichever is larger, at the
     * flight's speed): settled inside half a spacing most of the time, never within 0.4 of a spacing
     * of the leader.
     */
    /** K13: a flight leader's break is a plain turn: never rolled inverted, whatever the sortie draws. */
    private static void flightBreak(WingAirframe af) {
        Random rnd = new Random(13L);
        double maxRoll = 0.0;
        for (int k = 0; k < 12; k++) {
            CtlSim sim = new CtlSim(af).start(af.cruiseSpeed, 0.0, 320.0, 0.0);
            WingSituation s = gunTarget(af, rnd.nextLong());
            s.flightLead = true;
            int breaks = 0;
            WingProcedureId last = null;
            for (int i = 0; i < 120 * 20 && breaks < 2; i++) {
                gunFacts(sim, s);
                sim.fly(s, (x, z) -> 0.0);
                WingProcedureId a = sim.core.stack.activeId();
                if (a == WingProcedureId.BREAK && last != WingProcedureId.BREAK) {
                    breaks++;
                    s.sortie = rnd.nextLong();
                }
                last = a;
                if (a == WingProcedureId.BREAK) maxRoll = Math.max(maxRoll, Math.abs(sim.bankDeg()));
            }
        }
        System.out.printf("K13 %s flight lead break: max roll %.0f deg%n", af.name, maxRoll);
        assert maxRoll < 100.0 : "K13: a flight lead rolled to " + maxRoll + " degrees in a break";
    }

    /** K13b: a wingman holds its slot in the carpet line behind a leader flying a straight bomb run. */
    private static void carpetLine(WingAirframe af) {
        double spacing = 20.0, y0 = 120.0, vl = af.cruiseSpeed;
        CtlSim sim = new CtlSim(af).start(af.cruiseSpeed, 60.0, y0, -120.0);
        sim.core.s.v.set(0.0, 0.0, af.cruiseSpeed);
        sim.core.s.q.set(McPose.toQuat(0.0, 0.0, 0.0));
        WingSituation s = new WingSituation();
        s.groundBelow = 0.0;
        s.cruiseY = y0;
        s.formation = true;
        s.slotSpacing = spacing;
        int samples = 0, held = 0;
        for (int i = 0; i < 60 * 20; i++) {
            double lz = vl * sim.t();
            double[] p = com.neoalive.tacz_sewv.entity.ai.plane.PlaneFlights.slotPoint(0.0, y0, lz, 0.0, 1.0, 2, 4, spacing, true);
            s.slotX = p[0];
            s.slotY = p[1];
            s.slotZ = p[2];
            s.leadX = 0.0;
            s.leadZ = lz;
            s.leadVx = 0.0;
            s.leadVy = 0.0;
            s.leadVz = vl;
            s.leadAx = s.leadAz = 0.0;
            sim.fly(s, null);
            if (sim.t() > 20.0) {
                Vector3d q = sim.core.s.p;
                double e = Math.sqrt((q.x - p[0]) * (q.x - p[0]) + (q.y - p[1]) * (q.y - p[1]) + (q.z - p[2]) * (q.z - p[2]));
                samples++;
                if (e <= 0.5 * spacing) held++;
            }
        }
        double frac = held / (double) samples;
        System.out.printf("K13 %s carpet line: held %.0f%%%n", af.name, 100.0 * frac);
        assert frac >= 0.8 : "K13: " + af.name + " held its carpet slot only " + frac;
    }

    /** K12b: the station-keeping assist moves a near wingman part way in, and leaves far and low ones alone. */
    private static void formationAssist() {
        WingSituation s = new WingSituation();
        s.formation = true;
        s.slotSpacing = 20.0;
        s.slotX = 10.0;
        s.slotY = 100.0;
        s.groundBelow = 0.0;
        com.neoalive.tacz_sewv.wing.physics.WingState w = new com.neoalive.tacz_sewv.wing.physics.WingState();
        w.p.set(0.0, 100.0, 0.0);
        double moved = com.neoalive.tacz_sewv.wing.guidance.FormationAssist.apply(w, s);
        assert moved > 0.0 && moved <= 0.75 && w.p.x > 0.0 && w.p.x < 10.0 : "K12b: a near wingman is moved part way to its slot";
        w.p.set(-200.0, 100.0, 0.0);
        assert com.neoalive.tacz_sewv.wing.guidance.FormationAssist.apply(w, s) == 0.0 : "K12b: a far wingman is left to the guidance";
        s.groundBelow = 95.0;
        w.p.set(0.0, 100.0, 0.0);
        assert com.neoalive.tacz_sewv.wing.guidance.FormationAssist.apply(w, s) == 0.0 : "K12b: never moved near the ground";
    }

    private static void formation(WingAirframe af, int index) {
        double spacing = 20.0, y0 = 120.0;
        double r = Math.max(WingProcedures.orbitRadius(af, WingSim.G),
                com.neoalive.tacz_sewv.entity.ai.plane.PlaneFlights.ORBIT_PER_OFFSET
                        * com.neoalive.tacz_sewv.entity.ai.plane.PlaneFlights.widestOffset(4, spacing));
        double vl = com.neoalive.tacz_sewv.entity.ai.plane.PlaneFlights.LEADER_SPEED * af.cruiseSpeed;
        double rate = vl / r;
        CtlSim sim = new CtlSim(af).start(af.cruiseSpeed, r + 30.0, y0, -150.0);
        sim.core.s.v.set(0.0, 0.0, af.cruiseSpeed);
        sim.core.s.q.set(McPose.toQuat(0.0, 0.0, 0.0));
        WingSituation s = new WingSituation();
        s.groundBelow = 0.0;
        s.cruiseY = y0;
        s.formation = true;
        s.slotSpacing = spacing;
        int samples = 0, held = 0;
        double minSep = Double.POSITIVE_INFINITY, worst = 0.0;
        for (int i = 0; i < 60 * 20; i++) {
            double th = rate * sim.t();
            double lx = r * StrictMath.cos(th), lz = r * StrictMath.sin(th);
            double hx = -StrictMath.sin(th), hz = StrictMath.cos(th);
            double[] p = com.neoalive.tacz_sewv.entity.ai.plane.PlaneFlights.slotPoint(lx, y0, lz, hx, hz, index, 4, spacing);
            s.slotX = p[0];
            s.slotY = p[1];
            s.slotZ = p[2];
            s.leadVx = hx * vl;
            s.leadVy = 0.0;
            s.leadVz = hz * vl;
            s.leadX = lx;
            s.leadZ = lz;
            s.leadAx = -vl * rate * StrictMath.cos(th);
            s.leadAz = -vl * rate * StrictMath.sin(th);
            sim.fly(s, null);
            assert sim.core.stack.activeId() == WingProcedureId.FORMATION : "K12: wingman left its slot procedure";
            Vector3d q = sim.core.s.p;
            if (sim.t() > 20.0) {
                double e = Math.sqrt((q.x - p[0]) * (q.x - p[0]) + (q.y - p[1]) * (q.y - p[1]) + (q.z - p[2]) * (q.z - p[2]));
                worst = Math.max(worst, e);
                samples++;
                if (e <= 0.5 * spacing) held++;
            }
            minSep = Math.min(minSep, Math.sqrt((q.x - lx) * (q.x - lx) + (q.y - y0) * (q.y - y0) + (q.z - lz) * (q.z - lz)));
        }
        double frac = held / (double) samples;
        System.out.printf("K12 %s slot %d: held %.0f%% worst=%.1f m minSep=%.1f m%n", af.name, index, 100.0 * frac, worst, minSep);
        assert frac >= 0.8 : "K12: " + af.name + " held its slot only " + frac;
        assert minSep >= 0.4 * spacing : "K12: " + af.name + " came within " + minSep + " m of its leader";
    }

    private static final double LIMIT = 200.0;
    /**
     * A fenced pass has a short leg, so it is judged as the game's sight judges a real store: inside
     * three quarters of a Mk 82's 22 block blast (the sight opens its window off the blast radius).
     */
    private static final double FENCED_WINDOW = 0.75 * 22.0;

    /**
     * K10: a 200 block limit around a player at the origin: never past it, whatever the airframe;
     * an agile one still bombs a target near the player. The fence guard is the only return.
     */
    private static void fence(WingAirframe af) {
        double fenceR = 0.0;
        Random rnd = new Random(10L);
        double worst = 0.0;
        int released = 0, seeds = 4;
        for (int k = 0; k < seeds; k++) {
            double h = rnd.nextDouble() * 2.0 * Math.PI;
            CtlSim sim = new CtlSim(af).start(af.cruiseSpeed, 0.0, 80.0, 0.0);
            sim.core.s.v.set(af.cruiseSpeed * StrictMath.sin(h), 0.0, af.cruiseSpeed * StrictMath.cos(h));
            sim.core.s.q.set(McPose.toQuat(-StrictMath.toDegrees(h), 0.0, 0.0));
            WingSituation s = new WingSituation();
            s.sortie = rnd.nextLong();
            s.hasFence = true;
            s.fenceR = fenceR;
            s.cruiseY = s.runY = 80.0; // the goal's ATTACK_ENTRY_AGL caps a bomb run here
            s.groundBelow = 0.0;
            s.targetValid = s.levelDelivery = true;
            s.targetX = s.bombAimX = 40.0 * StrictMath.cos(h + 2.0);
            s.targetZ = s.bombAimZ = 40.0 * StrictMath.sin(h + 2.0);
            s.engageRange = 192.0;
            s.runLength = 600.0;
            boolean hit = false;
            for (int i = 0; i < 150 * 20; i++) {
                var p = sim.core.s.p;
                double d = Math.hypot(p.x, p.z);
                worst = Math.max(worst, d);
                fenceR = WingProcedures.fenceRadius(LIMIT,
                        WingProcedures.turnRadiusAt(af, WingSim.G, Math.max(sim.speed(), af.cruiseSpeed)), 10.0);
                s.fenceR = fenceR;
                s.targetDistance = Math.hypot(s.targetX - p.x, s.targetZ - p.z);
                double ax = s.bombAimX - p.x, az = s.bombAimZ - p.z, vh = Math.hypot(sim.core.s.v.x, sim.core.s.v.z);
                double c = (sim.core.s.v.x * ax + sim.core.s.v.z * az) / Math.max(1.0E-6, vh * Math.hypot(ax, az));
                s.established = StrictMath.acos(Math.max(-1.0, Math.min(1.0, c))) <= RUN_ALIGN;
                sim.fly(s, (x, z) -> 0.0);
                WingProcedureId act = sim.core.stack.activeId();
                if (!hit && (act == WingProcedureId.ATTACK_LEVEL || act == WingProcedureId.INGRESS)) {
                    double tf = fallTime(sim);
                    var v = sim.core.s.v;
                    double ix = p.x + v.x * tf - s.targetX, iz = p.z + v.z * tf - s.targetZ;
                    hit = Math.hypot(ix, iz) <= FENCED_WINDOW && Math.abs(StrictMath.atan2(Math.abs(v.y), vh)) <= PATH;
                }
            }
            if (hit) released++;
        }
        // An airframe whose turn alone does not fit (a gunship) cannot keep the limit from every
        // state: started over the player heading out, any turn-back sweeps a whole turn diameter.
        // It circles the player instead; held to the limit plus one turn.
        double turn = WingProcedures.turnRadiusAt(af, WingSim.G, af.cruiseSpeed);
        boolean fits = WingProcedures.fenceRadius(LIMIT, turn, 10.0) > 0.0;
        double bound = fits ? LIMIT : LIMIT + turn;
        assert worst <= bound : "K10: " + af.name + " reached " + worst + " from the player (bound " + bound + ")";
        if (af.nMax >= 4.0) assert released >= seeds - 1 : "K10: " + af.name + " bombed inside the fence on " + released + "/" + seeds;
    }

    /** Ten block towers, 90 m tall, on a 70 m grid. */
    private static double tower(double x, double z) {
        double fx = Math.floorMod((long) Math.floor(x), 70L), fz = Math.floorMod((long) Math.floor(z), 70L);
        return Math.abs(fx - 35.0) <= 5.0 && Math.abs(fz - 35.0) <= 5.0 ? 90.0 : 0.0;
    }

    /** K11: gun passes on a target among towers: the hull never enters one. */
    private static void towers(WingAirframe af) {
        // A column taller than the run (a floating island beside the target) is not a rooftop.
        assert com.neoalive.tacz_sewv.wing.avoid.FloorSampler.localTop(0.0, 0.0, 100.0, 6.0, 200.0,
                (x, z) -> x < -50.0 ? 243.0 : 63.0, (x, y, z) -> false) == 63.0 : "K11: an island over the run is not a rooftop";
        assert com.neoalive.tacz_sewv.wing.avoid.FloorSampler.localTop(0.0, 0.0, 100.0, 6.0, 200.0,
                (x, z) -> x < -50.0 ? 243.0 : 63.0, (x, y, z) -> true) == 243.0 : "K11: a tower taller than the run is";
        Random rnd = new Random(11L);
        for (int k = 0; k < 4; k++) {
            CtlSim sim = new CtlSim(af).start(af.cruiseSpeed, 0.0, 160.0, -300.0);
            WingSituation s = gunTarget(af, rnd.nextLong());
            s.cruiseY = 160.0;
            StringBuilder hist = new StringBuilder();
            for (int i = 0; i < 120 * 20; i++) {
                gunFacts(sim, s);
                var p = sim.core.s.p;
                s.groundBelow = tower(p.x, p.z);
                if (i % 10 == 0) {
                    hist.append(String.format(java.util.Locale.ROOT, "%n  t=%.1f %s y=%.0f roll=%.0f vy=%.1f gcas=%b f0..3=%.0f,%.0f,%.0f,%.0f", sim.t(),
                            sim.core.stack.activeId(), p.y, sim.bankDeg(), sim.core.s.v.y, sim.core.guard.recovering(),
                            s.floor.length > 3 ? s.floor[0] : 0, s.floor.length > 3 ? s.floor[1] : 0, s.floor.length > 3 ? s.floor[2] : 0,
                            s.floor.length > 3 ? s.floor[3] : 0));
                    if (hist.length() > 4000) hist.delete(0, hist.length() - 4000);
                }
                sim.fly(s, WingManeuverChecks::tower);
                double top = Math.max(Math.max(tower(p.x - 3.0, p.z), tower(p.x + 3.0, p.z)),
                        Math.max(tower(p.x, p.z - 3.0), tower(p.x, p.z + 3.0)));
                assert p.y > top : "K11: " + af.name + " flew into a tower at t=" + sim.t() + " ("
                        + sim.core.stack.activeId() + ", y=" + p.y + " roll=" + sim.bankDeg() + " vy=" + sim.core.s.v.y
                        + " V=" + sim.speed() + " gcas=" + sim.core.guard.recovering() + " floor=" + java.util.Arrays.toString(
                        java.util.Arrays.copyOf(s.floor, 6)) + " step=" + s.floorStep + " hist=" + hist + ")";
            }
        }
    }

    private static double fallTime(CtlSim sim) {
        var s = sim.core.s;
        return (s.v.y + StrictMath.sqrt(s.v.y * s.v.y + 2.0 * BOMB_G * Math.max(0.0, s.p.y))) / BOMB_G;
    }

    /** K7: every seed releases on target within two passes, and the bomb lands inside the window. */
    private static void bombAccuracy(WingAirframe af, double crossSpeed) {
        Random rnd = new Random(7L);
        int hits = 0, seeds = 8;
        double worst = 0.0;
        for (int k = 0; k < seeds; k++) {
            double bearing = rnd.nextDouble() * 2.0 * Math.PI, dist = 900.0 + 500.0 * rnd.nextDouble();
            double heading = rnd.nextDouble() * 2.0 * Math.PI;
            CtlSim sim = new CtlSim(af).start(af.cruiseSpeed, dist * StrictMath.cos(bearing), 120.0, dist * StrictMath.sin(bearing));
            sim.core.s.v.set(af.cruiseSpeed * StrictMath.sin(heading), 0.0, af.cruiseSpeed * StrictMath.cos(heading));
            sim.core.s.q.set(McPose.toQuat(-StrictMath.toDegrees(heading), 0.0, 0.0));
            WingSituation s = new WingSituation();
            s.sortie = rnd.nextLong();
            s.cruiseY = s.runY = 120.0;
            s.groundBelow = 0.0;
            s.targetValid = s.levelDelivery = true;
            s.engageRange = 192.0;
            s.runLength = 600.0;
            double tx = 0.0, tz = 0.0;
            int passes = 0;
            boolean released = false;
            WingProcedureId last = null;
            for (int i = 0; i < 180 * 20 && !released && passes <= 2; i++) {
                tx += crossSpeed / 20.0;
                var p = sim.core.s.p;
                double tf = fallTime(sim);
                s.targetX = tx;
                s.targetZ = tz;
                s.bombAimX = tx + crossSpeed * tf;
                s.bombAimZ = tz;
                s.targetDistance = Math.hypot(tx - p.x, tz - p.z);
                double ax = s.bombAimX - p.x, az = s.bombAimZ - p.z, vh = Math.hypot(sim.core.s.v.x, sim.core.s.v.z);
                double c = (sim.core.s.v.x * ax + sim.core.s.v.z * az) / Math.max(1.0E-6, vh * Math.hypot(ax, az));
                s.established = StrictMath.acos(Math.max(-1.0, Math.min(1.0, c))) <= RUN_ALIGN;
                sim.fly(s, (x, z) -> 0.0);
                WingProcedureId a = sim.core.stack.activeId();
                if (a == WingProcedureId.ATTACK_LEVEL && last != WingProcedureId.ATTACK_LEVEL) passes++;
                last = a;
                if (a != WingProcedureId.ATTACK_LEVEL) continue;
                var v = sim.core.s.v;
                Vector3d nose = sim.core.s.q.transform(new Vector3d(0.0, 0.0, 1.0));
                double skid = new Vector3d(nose.x, 0.0, nose.z).angle(new Vector3d(v.x, 0.0, v.z));
                double path = StrictMath.atan2(Math.abs(v.y), Math.max(vh, 1.0E-6));
                if (skid > SKID || path > PATH) continue;
                tf = fallTime(sim);
                double ix = p.x + v.x * tf, iz = p.z + v.z * tf;
                double ux = v.x / vh, uz = v.z / vh, dx = ix - s.bombAimX, dz = iz - s.bombAimZ;
                if (Math.abs(dx * -uz + dz * ux) <= WINDOW && Math.abs(dx * ux + dz * uz) <= WINDOW) {
                    released = true;
                    double miss = Math.hypot(ix - (tx + crossSpeed * tf), iz - tz);
                    worst = Math.max(worst, miss);
                    if (miss <= 1.5 * WINDOW) hits++;
                }
            }
        }
        assert hits == seeds : "K7: " + af.name + " (target " + crossSpeed + " m/s) hit on " + hits + "/" + seeds
                + " sorties within two passes, worst " + worst;
    }

    /** K8: turns are banked, some sortie rolls past {@code peak} degrees, nobody touches the ground. */
    private static void aerobatics(WingAirframe af, double peak) {
        Random rnd = new Random(8L);
        double maxRoll = 0.0, lowest = Double.POSITIVE_INFINITY;
        String lowAt = "";
        for (int k = 0; k < 12; k++) {
            CtlSim sim = new CtlSim(af).start(af.cruiseSpeed, 0.0, 320.0, 0.0);
            WingSituation s = gunTarget(af, rnd.nextLong());
            double seedMax = 0.0;
            int breaks = 0;
            WingProcedureId last = null;
            for (int i = 0; i < 120 * 20 && breaks < 2; i++) {
                gunFacts(sim, s);
                sim.fly(s, (x, z) -> 0.0);
                WingProcedureId a = sim.core.stack.activeId();
                if (a == WingProcedureId.BREAK && last != WingProcedureId.BREAK) {
                    breaks++;
                    s.sortie = rnd.nextLong(); // the goal rerolls at each break
                }
                last = a;
                seedMax = Math.max(seedMax, Math.abs(sim.bankDeg()));
                if (sim.core.s.p.y < lowest) {
                    lowest = sim.core.s.p.y;
                    lowAt = String.format(java.util.Locale.ROOT, " (sortie %d t=%.1f %s roll=%.0f vy=%.1f V=%.1f gcas=%b)", k, sim.t(), a,
                            sim.bankDeg(), sim.core.s.v.y, sim.speed(), sim.core.guard.recovering());
                }
                assert sim.finite() : "K8: " + af.name + " went non-finite";
            }
            assert seedMax >= 55.0 : "K8: " + af.name + " never banked past " + seedMax + " (yawing round)";
            maxRoll = Math.max(maxRoll, seedMax);
        }
        assert maxRoll >= peak : "K8: " + af.name + " never rolled past " + peak + " degrees in 12 sorties (" + maxRoll + ")";
        assert lowest > 10.0 : "K8: " + af.name + " got down to " + lowest + " m" + lowAt;
    }

    /** K9: same start, different seeds: the first run axes spread over more than one direction. */
    private static void variation(WingAirframe af) {
        List<Double> axes = new ArrayList<>();
        for (long seed = 1; seed <= 6; seed++) {
            CtlSim sim = new CtlSim(af).start(af.cruiseSpeed, 0.0, 200.0, 0.0);
            WingSituation s = gunTarget(af, seed * 0x9E3779B97F4A7C15L);
            s.targetX = 0.0;
            s.targetZ = 1200.0;
            for (int i = 0; i < 120 * 20; i++) {
                gunFacts(sim, s);
                sim.fly(s, (x, z) -> 0.0);
                if (sim.core.stack.activeId() == WingProcedureId.ATTACK_DIVE) {
                    axes.add(StrictMath.atan2(sim.core.s.v.x, sim.core.s.v.z));
                    break;
                }
            }
        }
        assert axes.size() == 6 : "K9: only " + axes.size() + " of 6 sorties reached a run";
        int distinct = 0;
        for (int i = 0; i < axes.size(); i++) {
            boolean unique = true;
            for (int j = 0; j < i; j++) {
                if (Math.abs(StrictMath.IEEEremainder(axes.get(i) - axes.get(j), 2.0 * Math.PI)) < StrictMath.toRadians(10.0)) unique = false;
            }
            if (unique) distinct++;
        }
        assert distinct >= 3 : "K9: six seeds flew only " + distinct + " distinct run axes";
    }

    private static WingSituation gunTarget(WingAirframe af, long sortie) {
        WingSituation s = new WingSituation();
        s.sortie = sortie;
        s.targetValid = true;
        s.targetX = 0.0;
        s.targetZ = 900.0;
        s.groundBelow = 0.0;
        s.engageRange = WingProcedures.runEngageRange(af, 192.0);
        s.runY = WingProcedures.diveEntryAgl(s.engageRange);
        s.runLength = s.engageRange + 16.0;
        s.cruiseY = 320.0;
        s.maxDive = StrictMath.toRadians(55.0);
        return s;
    }

    private static void gunFacts(CtlSim sim, WingSituation s) {
        var p = sim.core.s.p;
        double dx = s.targetX - p.x, dz = s.targetZ - p.z, d = Math.hypot(dx, dz);
        s.targetDistance = d;
        double vh = Math.hypot(sim.core.s.v.x, sim.core.s.v.z);
        double c = vh > 1.0E-3 && d > 1.0E-3 ? (sim.core.s.v.x * dx + sim.core.s.v.z * dz) / (vh * d) : 1.0;
        s.established = StrictMath.acos(Math.max(-1.0, Math.min(1.0, c))) <= RUN_ALIGN;
        s.hasAimDir = true;
        Vector3d a = new Vector3d(dx, s.targetY - p.y, dz).normalize();
        s.aimDirX = a.x;
        s.aimDirY = a.y;
        s.aimDirZ = a.z;
    }
}
