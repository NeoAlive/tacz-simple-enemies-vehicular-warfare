package com.neoalive.tacz_sewv.entity.ai.support;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import com.neoalive.tacz_sewv.entity.ai.support.ArtilleryEnvelope.Kind;

/**
 * Headless checks for {@link ArtilleryEnvelope} and {@link ArtilleryProcedure}, run from
 * {@code ./gradlew selfCheckArtillery}. Gun numbers are FCP 2.0's own data files.
 */
final class ArtilleryEnvelopeSelfCheck {

    private static final Pattern NON_STRICT = Pattern.compile("(?<!Strict)\\bMath\\.");

    // fcp:ural_grad Main: Velocity 18, Gravity 0.122097, pitch 5.08..35, no yaw stop.
    private static final double V_GRAD = 18.0, G_GRAD = 0.122097, MIN_GRAD = 5.08, MAX_GRAD = 35.0;
    // fcp:toyota_hilux_rocket_pod Main: Velocity 16, Gravity 0.214011, pitch 6.63..45, yaw -45..45.
    private static final double V_POD = 16.0, G_POD = 0.214011, MIN_POD = 6.63, MAX_POD = 45.0;
    /** SBW's default yaw range when a hull declares none: the turret turns all the way round. */
    private static final double FREE_YAW = 514.0;

    private ArtilleryEnvelopeSelfCheck() {}

    static void run() throws IOException {
        procedures();
        grad();
        pod();
        guided();
        cadence();
        wrap();
        purity();
        System.out.println("ArtilleryEnvelopeSelfCheck OK");
    }

    private static void procedures() {
        check(ArtilleryProcedure.ofId("fcp:ural_grad") == ArtilleryProcedure.ROCKET_SALVO, "grad is a rocket salvo");
        check(ArtilleryProcedure.ofId("fcp:toyota_hilux_rocket_pod") == ArtilleryProcedure.ROCKET_SALVO, "hilux pod is a rocket salvo");
        check(ArtilleryProcedure.ofId("fcp:himars") == ArtilleryProcedure.GUIDED_COORD, "himars is guided");
        check(ArtilleryProcedure.ofId("superbwarfare:plz_05") == ArtilleryProcedure.TUBE, "plz is a tube");
        check(ArtilleryProcedure.ofId("dragonrise_reforge:m270") == ArtilleryProcedure.ROCKET_SALVO, "m270 is a rocket salvo");
        check(ArtilleryProcedure.ofId(null) == ArtilleryProcedure.TUBE, "null is a tube");
        check(!ArtilleryProcedure.TUBE.salvo() && ArtilleryProcedure.ROCKET_SALVO.salvo()
                && ArtilleryProcedure.GUIDED_COORD.salvo(), "only launchers salvo and scoot");
        check(ArtilleryProcedure.TUBE.ballistic() && ArtilleryProcedure.ROCKET_SALVO.ballistic()
                && !ArtilleryProcedure.GUIDED_COORD.ballistic(), "only HIMARS lays itself");
    }

    private static ArtilleryEnvelope.Verdict grad(double range, double dy) {
        return ArtilleryEnvelope.ballistic(range, dy, 0.0, V_GRAD, G_GRAD, MIN_GRAD, MAX_GRAD,
                0.0, -FREE_YAW, FREE_YAW);
    }

    private static void grad() {
        // Reach at the 5.08 stop is v^2/g * sin(2e), about 470; at the 35 stop about 2495; at 45 about 2654.
        ArtilleryEnvelope.Verdict close = grad(300.0, 0.0);
        check(close.kind() == Kind.DEPRESSION, "grad 300 is a depression dead zone, got " + close.kind());
        check(close.neededDeg() < MIN_GRAD && close.limitDeg() == MIN_GRAD, "grad 300 names the depression stop");
        check(grad(440.0, 0.0).kind() == Kind.DEPRESSION, "grad 440 still too close");
        check(grad(520.0, 0.0).kind() == Kind.OK, "grad 520 fires");
        check(grad(1000.0, 0.0).kind() == Kind.OK, "grad 1000 fires");
        ArtilleryEnvelope.Verdict far = grad(2600.0, 0.0);
        check(far.kind() == Kind.ELEVATION, "grad 2600 is an elevation dead zone, got " + far.kind());
        check(far.neededDeg() > MAX_GRAD && far.limitDeg() == MAX_GRAD, "grad 2600 names the elevation stop");
        check(grad(3000.0, 0.0).kind() == Kind.OUT_OF_RANGE, "grad 3000 out of reach");
        // A target well below the battery is reached with less elevation: a depression case at 600.
        check(grad(600.0, -200.0).kind() == Kind.DEPRESSION, "grad 600 blocks down 200 needs depression");
        // A free turret never reports traverse.
        check(ArtilleryEnvelope.ballistic(1000.0, 0.0, 0.0, V_GRAD, G_GRAD, MIN_GRAD, MAX_GRAD,
                170.0, -FREE_YAW, FREE_YAW).kind() == Kind.OK, "grad traverses all round");
    }

    private static void pod() {
        ArtilleryEnvelope.Verdict ahead = ArtilleryEnvelope.ballistic(0.0, 0.0, 600.0, V_POD, G_POD,
                MIN_POD, MAX_POD, 0.0, -45.0, 45.0);
        check(ahead.kind() == Kind.OK, "pod 600 dead ahead fires");
        ArtilleryEnvelope.Verdict side = ArtilleryEnvelope.ballistic(600.0, 0.0, 0.0, V_POD, G_POD,
                MIN_POD, MAX_POD, 90.0, -45.0, 45.0);
        check(side.kind() == Kind.TRAVERSE, "pod 90 off the bow is a traverse dead zone");
        check(side.neededDeg() == 90.0 && side.limitDeg() == 45.0, "traverse names bearing and stop");
        check(ArtilleryEnvelope.ballistic(600.0, 0.0, 0.0, V_POD, G_POD, MIN_POD, MAX_POD,
                -120.0, -45.0, 45.0).limitDeg() == -45.0, "left side names the left stop");
        // Range beats traverse: turning the hull cannot fix a target inside minimum range.
        check(ArtilleryEnvelope.ballistic(150.0, 0.0, 0.0, V_POD, G_POD, MIN_POD, MAX_POD,
                90.0, -45.0, 45.0).kind() == Kind.DEPRESSION, "pod 150 reports depression before traverse");
    }

    private static void guided() {
        check(ArtilleryEnvelope.guided(30.0, 0.0, 64.0, 4000.0).kind() == Kind.MIN_RANGE, "himars 30 inside min range");
        check(ArtilleryEnvelope.guided(600.0, 800.0, 64.0, 4000.0).kind() == Kind.OK, "himars 1000 fires");
        ArtilleryEnvelope.Verdict far = ArtilleryEnvelope.guided(5000.0, 0.0, 64.0, 4000.0);
        check(far.kind() == Kind.MAX_RANGE && far.limitDeg() == 4000.0, "himars 5000 past max range");
    }

    private static void cadence() {
        check(ArtilleryEnvelope.salvoIntervalTicks(120.0, 40) == 10, "grad 120 rpm is 10 ticks");
        check(ArtilleryEnvelope.salvoIntervalTicks(20.0, 40) == 60, "himars 20 rpm is 60 ticks");
        check(ArtilleryEnvelope.salvoIntervalTicks(400.0, 40) == 3, "pod 400 rpm is 3 ticks");
        check(ArtilleryEnvelope.salvoIntervalTicks(0.0, 40) == 40, "unknown rpm falls back");
        check(ArtilleryEnvelope.salvoIntervalTicks(Double.NaN, 40) == 40, "nan rpm falls back");
        check(ArtilleryEnvelope.salvoIntervalTicks(5000.0, 40) == 1, "never under one tick");
    }

    private static void wrap() {
        check(ArtilleryEnvelope.wrap(270.0) == -90.0, "270 wraps to -90");
        check(ArtilleryEnvelope.wrap(-190.0) == 170.0, "-190 wraps to 170");
        check(ArtilleryEnvelope.wrap(45.0) == 45.0, "45 stays");
    }

    private static void purity() throws IOException {
        for (String name : new String[]{"ArtilleryEnvelope.java", "ArtilleryProcedure.java"}) {
            String src = Files.readString(Path.of("src/main/java/com/neoalive/tacz_sewv/entity/ai/support/" + name));
            check(!src.contains("import net.minecraft") && !src.contains("import com.atsuishio"), name + " names no game type");
            check(!NON_STRICT.matcher(src).find(), name + " uses StrictMath only");
        }
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError("ArtilleryEnvelopeSelfCheck failed: " + what);
    }
}
