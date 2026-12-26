package com.neoalive.tacz_sewv.entity.ai.plane;

import java.util.List;

import net.minecraft.world.phys.Vec3;

import com.neoalive.tacz_sewv.item.PlaneAttackMode;

/**
 * Headless check for the fixed-wing guidance geometry. Run via {@code ./gradlew selfCheckPlane}.
 *
 * <p>Everything asserted here is a pure function of its arguments, which is the point: the flying
 * is only as good as this maths, and a mistake in it is invisible in-game — a plane that misses,
 * wanders or lands badly looks identical whether the geometry was wrong or the throttle was. The
 * properties pinned below are the ones whose violation produced an actual reported bug.
 */
public final class PlaneGuidanceSelfCheck {

    private static final double EPS = 1.0E-6;

    public static void main(String[] args) {
        boolean assertionsOn = false;
        assert assertionsOn = true;
        if (!assertionsOn) throw new IllegalStateException("run with -ea, or this checks nothing");

        checkIntercept();
        checkGunLine();
        checkFireCone();
        checkConeFloorStillHits();
        checkBallisticLead();
        checkBombLead();
        checkBombTrack();
        checkBombWindow();
        checkOrbit();
        checkApproachAxis();
        checkYawConvention();
        checkLandingPredicates();
        checkDiveProfile();
        checkLeash();
        checkKinematics();
        checkProbe();
        checkPitchSign();
        checkModes();
        checkDubins();
        checkHoldRadius();
        checkFlights();
        checkSuperHornetStores();

        System.out.println("plane guidance self-check: OK");
    }

    private static void checkSuperHornetStores() {
        var missileCues = List.of("missile", "agm");
        var bombCues = List.of("aerial_bomb");
        var rocketCues = List.of("rocket");
        var cannon = PlaneWeapons.classify("Cannon", "superbwarfare:small_shell_ap",
                missileCues, bombCues, rocketCues);
        var airMissile = PlaneWeapons.classify("Missile", "superbwarfare:medium_anti_air_missile",
                missileCues, bombCues, rocketCues);
        var groundMissile = PlaneWeapons.classify("Missile2", "superbwarfare:large_anti_ground_missile",
                missileCues, bombCues, rocketCues);
        var bomb = PlaneWeapons.classify("Missile3", "superbwarfare:medium_aerial_bomb",
                missileCues, bombCues, rocketCues);

        assert cannon == PlaneWeapons.Kind.CANNON && cannon.supportsTarget(true) && cannon.supportsTarget(false);
        assert airMissile == PlaneWeapons.Kind.AIR_MISSILE && airMissile.guided();
        assert airMissile.supportsTarget(true) && !airMissile.supportsTarget(false);
        assert groundMissile == PlaneWeapons.Kind.GUIDED && !groundMissile.supportsTarget(true);
        assert bomb == PlaneWeapons.Kind.BOMB && bomb.levelDelivery() && !bomb.supportsTarget(true);

        var airLoadout = List.of(new PlaneWeapons.Weapon(0, cannon, "Cannon"),
                new PlaneWeapons.Weapon(1, airMissile, "Missile"),
                new PlaneWeapons.Weapon(2, airMissile, "Missile2"),
                new PlaneWeapons.Weapon(3, airMissile, "Missile3"),
                new PlaneWeapons.Weapon(4, airMissile, "Missile4"));
        assert PlaneWeapons.drawWeapon(airLoadout, 0.66, PlaneWeapons::defaultShare).slot() == 0;
        assert PlaneWeapons.drawWeapon(airLoadout, 0.70, PlaneWeapons::defaultShare).slot() == 1;
        assert PlaneWeapons.drawWeapon(airLoadout, 0.79, PlaneWeapons::defaultShare).slot() == 2;
        assert PlaneWeapons.drawWeapon(airLoadout, 0.87, PlaneWeapons::defaultShare).slot() == 3;
        assert PlaneWeapons.drawWeapon(airLoadout, 0.95, PlaneWeapons::defaultShare).slot() == 4;
        assert PlaneWeapons.drawWeapon(List.of(), 0.55, PlaneWeapons::defaultShare) == null;

        assert PlaneWeapons.drawWeapon(airLoadout, 0.0, k -> k.guided() ? 5 : 0).slot() == 1 : "weight 0 is never drawn";
        assert PlaneWeapons.drawWeapon(airLoadout, 0.99, k -> k.guided() ? 0 : 5).slot() == 0;
        assert PlaneWeapons.drawWeapon(airLoadout, 0.99, k -> 0) != null : "all weights 0 still flies something";
        assert PlaneNav.stickLead(1, 10, 1.9) == 1.9 : "one bomb is aimed at the target, not a blast radius short";
        assert Math.abs(PlaneNav.stickLead(3, 10, 2.0) - 22.0) < 1.0E-9 : "three are centred on it";

        var cannonW = new PlaneWeapons.Weapon(0, cannon, "Cannon", 0, 0);
        var aam = new PlaneWeapons.Weapon(1, airMissile, "Missile", 0, 0);
        var agm = new PlaneWeapons.Weapon(2, groundMissile, "Missile2", 1, 0);
        var jdam = new PlaneWeapons.Weapon(3, bomb, "Missile3", 1, 0);
        var hornet = List.of(cannonW, aam, agm, jdam);
        int heavy = PlaneWeapons.Kind.BOMB.tier();
        assert PlaneWeapons.pickStore(hornet, false, true, PlaneAttackMode.AUTO, heavy).kind() == PlaneWeapons.Kind.BOMB
                : "a grid mark takes the bomb when the hull carries one";
        assert PlaneWeapons.pickStore(hornet, true, false, PlaneAttackMode.AUTO, heavy).kind() == PlaneWeapons.Kind.AIR_MISSILE
                : "an airborne target takes the air-to-air missile";
        assert PlaneWeapons.pickStore(hornet, false, false, PlaneAttackMode.AUTO, heavy).kind() == PlaneWeapons.Kind.GUIDED
                : "a ground target at long range takes the AGM";
        assert PlaneWeapons.pickStore(List.of(cannonW), false, true, PlaneAttackMode.AUTO, heavy).kind() == PlaneWeapons.Kind.CANNON
                : "a grid mark with only a gun still attacks";
        assert PlaneWeapons.pickStore(List.of(cannonW), false, false, PlaneAttackMode.AUTO, PlaneWeapons.Kind.CANNON.tier()).kind()
                == PlaneWeapons.Kind.CANNON;
        assert PlaneWeapons.pickStore(List.of(aam), false, true, PlaneAttackMode.AUTO, heavy) == null
                : "air-to-air only is not a point strike";
        assert PlaneWeapons.pickStore(List.of(), false, true, PlaneAttackMode.AUTO, heavy) == null;
    }

    /**
     * A plane flying its hold circle shows exactly that circle's turn rate, so each lap feeds the
     * last circle back as the next "demonstrated" radius. Uncapped at factor 2 that doubles per lap
     * (measured live: 521-540 blocks against a 384 range limit, HOLD/RTB every 8-11 s). The cap must
     * hold the circle inside the range limit no matter how many laps run.
     */
    private static void checkHoldRadius() {
        double maxRange = 384.0;
        double r = 96.0;
        for (int lap = 0; lap < 20; lap++) {
            r = PlaneNav.holdRadius(r, 2.0, 96.0, maxRange);
            assert r <= maxRange * PlaneNav.HOLD_RANGE_SHARE + 1.0E-9 : "hold radius grew to " + r;
        }
        assert r < 0.8 * maxRange : "orbit about the anchor must sit inside the RTB release ring";
        assert PlaneNav.holdRadius(10.0, 2.0, 96.0, maxRange) == 96.0 : "floor";
        assert PlaneNav.holdRadius(300.0, 2.0, 96.0, 0.0) == 600.0 : "no range limit, no cap";
        assert PlaneNav.holdRadius(300.0, 2.0, 96.0, 100.0) == 96.0 : "cap never undercuts the floor";
    }

    /**
     * Yaw is the negation of a compass bearing, and the two agree on a north-south runway — so an
     * east-west strip is the only place the mistake shows. Pinned by reconstructing SBW's own
     * {@code getForwardDirection()}, {@code (-sin(yaw), 0, cos(yaw))}, from the answer.
     */
    private static void checkYawConvention() {
        for (double bearing : new double[] {0.0, 90.0, 180.0, -90.0, 37.0}) {
            Vec3 dir = PlaneNav.directionFromBearingDeg(bearing);
            float yaw = PlaneNav.yawFromDirection(dir);
            double rad = Math.toRadians(yaw);
            Vec3 forward = new Vec3(-Math.sin(rad), 0.0, Math.cos(rad));
            assert forward.subtract(dir).length() < 1.0E-6
                    : "bearing " + bearing + " -> yaw " + yaw + " points " + forward;
            assert Math.abs(PlaneNav.yawFromBearingDeg(bearing) - yaw) < 1.0E-3
                    : "bearing and direction forms disagree at " + bearing;
        }
        // The case that hid the bug, spelled out: +X is bearing +90 but yaw -90.
        assert Math.abs(PlaneNav.yawFromDirection(new Vec3(1.0, 0.0, 0.0)) + 90.0F) < 1.0E-3;
        assert Math.abs(PlaneNav.yawFromDirection(new Vec3(0.0, 0.0, 1.0))) < 1.0E-3;
    }

    // --- Aiming ---------------------------------------------------------------------------------

    /**
     * The gun line, not the nose. Pinned because the error it removes is silent: an aircraft aimed
     * by hull geometry flies and looks exactly right and misses low on every single shot.
     */
    private static void checkGunLine() {
        // SBW pitch convention: positive is nose DOWN, so a direction with negative y is a
        // depression. Getting this backwards would command a climb at a ground target.
        assert PlaneNav.pitchOfDeg(new Vec3(0.0, -1.0, 0.0)) > 0.0
                : "straight down must be positive pitch";
        assert Math.abs(PlaneNav.pitchOfDeg(new Vec3(1.0, 0.0, 0.0))) < EPS
                : "level must be zero pitch";

        // The A-10's cannon fires 1.7 degrees below the hull axis. With the nose exactly on a level
        // target the gun is therefore already low, and the correction must ask for MORE nose up.
        Vec3 cantedGun = new Vec3(0.0, -0.03, 1.0);
        Vec3 levelTarget = new Vec3(0.0, 0.0, 100.0);
        double err = PlaneNav.gunPitchErrorDeg(cantedGun, levelTarget);
        assert err < 0.0 : "a low-canted gun must be corrected upward, got " + err;
        assert Math.abs(err + Math.toDegrees(Math.atan(0.03))) < 1.0E-6
                : "correction must equal the cant exactly, got " + err;

        // And the loop is a fixed point: apply the correction, and the error is gone. This is the
        // property that makes barrel geometry cancel rather than accumulate.
        Vec3 corrected = new Vec3(0.0, 0.0, 1.0);
        assert Math.abs(PlaneNav.gunPitchErrorDeg(corrected, levelTarget)) < 1.0E-9
                : "corrected gun line must have zero error";

        // Total error is unsigned and agrees with the pitch error when the offset is purely
        // vertical — the fire gate and the steering must be measuring the same thing.
        double total = PlaneNav.gunErrorDeg(cantedGun, levelTarget);
        assert Math.abs(total - Math.abs(err)) < 1.0E-6
                : "gun error and pitch error disagree: " + total + " vs " + err;
    }

    /**
     * The derived fire cone. Both directions of the old bug are pinned here: a cone that stays wide
     * at range is the "fires 50 blocks from the target" report, and one that stays tight up close
     * is the "engages but never shoots" one.
     */
    private static void checkFireCone() {
        double min = 3.0;
        double max = 12.0;

        // Far out, the tolerance tightens toward the geometric answer rather than staying at the
        // ceiling: a 4-block burst radius at 90 blocks is about 2.5 degrees, so the floor governs.
        double far = PlaneNav.fireConeDeg(4.0, 90.0, min, max);
        assert far <= max : "far cone must not exceed the ceiling: " + far;
        assert far >= min : "far cone must not go under the floor: " + far;

        // Up close the same weapon earns a much wider cone, because the same angle is a much
        // smaller miss. Monotonicity in range is the property, not the numbers.
        double near = PlaneNav.fireConeDeg(4.0, 20.0, min, max);
        assert near > far : "cone must open as the range closes: " + near + " vs " + far;

        // A bigger blast earns a bigger cone at the same range — a 22-block bomb does not need
        // cannon accuracy, and demanding it is why bombs never went.
        double bomb = PlaneNav.fireConeDeg(22.0, 60.0, min, max);
        double gun = PlaneNav.fireConeDeg(4.0, 60.0, min, max);
        assert bomb > gun : "blast radius must widen the cone: " + bomb + " vs " + gun;

        // The angle actually means what it claims: a shot at exactly the cone edge lands at about
        // the lethal radius. This is the whole justification for deriving it.
        double range = 60.0;
        double lethal = 5.0;
        double cone = PlaneNav.fireConeDeg(lethal, range, 0.1, 89.0);
        double miss = range * Math.tan(Math.toRadians(cone));
        assert Math.abs(miss - lethal) < 1.0E-6
                : "cone does not correspond to the lethal radius: miss=" + miss;

        // Degenerate inputs must not produce a cone of zero (never fires) or of 180 (fires at the
        // horizon): unreadable gun data has to degrade to the bounds.
        assert PlaneNav.fireConeDeg(0.0, 100.0, min, max) >= min : "zero blast must floor, not zero";
        assert PlaneNav.fireConeDeg(1000.0, 1.0, min, max) <= max : "huge blast must respect the cap";
    }

    /**
     * The cone is only worth having if the shot it permits still lands, and at the shipped floor
     * it does. This is the invariant an eight-degree floor broke: raised to make reluctant planes
     * shoot, it let an A-10 open up from 96 blocks and miss by thirteen against a four-block blast,
     * because the miss a given angle buys grows with range while a floor does not. The floor may
     * only ever be a guard against demanding sub-degree accuracy at absurd range.
     *
     * <p>Swept to the <b>engage radius</b>, not to a fixed distance, because the floor is only
     * harmless relative to how far out the aircraft is allowed to shoot from. Widening the bubble
     * is therefore a change to this invariant even though it touches nothing in this file — which
     * is exactly how a 2-degree floor that had been safe for a 96-block bubble became a 13-block
     * miss when the bubble grew to 384.
     */
    private static void checkConeFloorStillHits() {
        double floor = 0.5;    // SewvConfig.PLANE_MIN_CONE_DEG default
        double ceiling = 12.0; // SewvConfig.PLANE_GUN_CONE_DEG default
        double lethal = 4.0;   // A-10 cannon ExplosionRadius
        double engage = 384.0; // SewvConfig.PLANE_ENGAGE_RADIUS default

        for (double range = 10.0; range <= engage; range += 2.0) {
            double cone = PlaneNav.fireConeDeg(lethal, range, floor, ceiling);
            double miss = range * Math.tan(Math.toRadians(cone));
            assert miss <= lethal + EPS
                    : "cone permits a miss outside the blast at " + range + ": " + miss;
        }

        // And the floor genuinely does not bind anywhere a plane engages, so geometry is what
        // governs. If this fails the floor has been raised into the engagement band again, or the
        // band has been widened out past the floor.
        assert PlaneNav.fireConeDeg(lethal, engage, floor, ceiling) > floor
                : "the floor must not be the gate at the engage radius";
    }

    /**
     * The bomb release distance. Pinned because it is the number that decides whether a bombing
     * run is <em>offered</em> a release at all: sizing the run off a fixed 96-block bubble while
     * the store needs 87 blocks of fall is not a mistimed drop, it is a drop that can never happen,
     * and it looks from the ground exactly like an aircraft that overflies and forgets to pickle.
     */
    private static void checkBallisticLead() {
        // A-10 numbers: 40 blocks up, Mk 82 at gravity 0.06. Roughly 36 ticks of fall, so the lead
        // is about 35 times the ground speed and is well outside the engage bubble at jet speed.
        double slow = PlaneNav.ballisticLead(40.0, 1.0, 0.06);
        double fast = PlaneNav.ballisticLead(40.0, 2.5, 0.06);
        assert Math.abs(slow - Math.sqrt(2.0 * 40.0 / 0.06)) < 1.0E-9 : "lead at unit speed is the fall time";
        assert fast > 80.0 : "a fast aircraft must release from well outside the bubble: " + fast;
        assert Math.abs(fast - slow * 2.5) < 1.0E-9 : "lead must be linear in speed";

        // Higher release, longer fall, longer lead — the property the run altitude depends on.
        assert PlaneNav.ballisticLead(64.0, 2.0, 0.06) > PlaneNav.ballisticLead(40.0, 2.0, 0.06)
                : "a higher release must carry further";

        // Degenerate inputs answer zero rather than NaN or infinity: a stationary or climbing
        // aircraft must simply not be offered a bombing envelope.
        assert PlaneNav.ballisticLead(0.0, 2.0, 0.06) == 0.0 : "no height, no lead";
        assert PlaneNav.ballisticLead(40.0, 0.0, 0.06) == 0.0 : "no speed, no lead";
        assert PlaneNav.ballisticLead(40.0, 2.0, 0.0) == 0.0 : "no gravity, no lead";
    }

    /**
     * The bomb's time of fall and the lead it buys. Pinned because getting the lead wrong is the
     * one bombing error that <em>looks</em> like everything working: the run is flown, the release
     * fires, the bomb lands neatly — just behind whatever it was aimed at, by an amount nobody can
     * eyeball because it is the target's speed times a fall time nobody sees.
     */
    private static void checkBombLead() {
        Vec3 release = new Vec3(0.0, 80.0, 0.0);
        Vec3 level = new Vec3(0.0, 0.0, 2.5); // level run, 2.5 blocks/tick

        PlaneNav.Impact hit = PlaneNav.freefallImpact(release, level, 0.06, 0.0, 200);
        assert hit != null : "a level release from 80 blocks must come down";

        // Stepped, so it agrees with the closed form to within the half-tick the two conventions
        // differ by — but never exactly, and asserting equality here would be asserting that the
        // game integrates continuously, which is the error this function exists to avoid.
        double closedForm = Math.sqrt(2.0 * 80.0 / 0.06);
        assert Math.abs(hit.ticks() - closedForm) < 1.5
                : "stepped fall time must track the closed form: " + hit.ticks() + " vs " + closedForm;
        assert Math.abs(hit.z() - hit.ticks() * 2.5) < EPS : "horizontal travel is speed x fall time";
        assert Math.abs(hit.x()) < EPS : "a straight run must not drift sideways";

        // Higher is longer, which is the whole reason the lead grew when the envelope did.
        PlaneNav.Impact high = PlaneNav.freefallImpact(new Vec3(0.0, 160.0, 0.0), level, 0.06,
                0.0, 200);
        assert high != null && high.ticks() > hit.ticks() : "a higher release must fall longer";

        // Released off a climb steep enough never to come down inside the window: answer null
        // rather than a bogus impact far away, so the release is held instead of thrown away.
        assert PlaneNav.freefallImpact(release, new Vec3(0.0, 4.0, 2.5), 0.06, 0.0, 20) == null
                : "a store that has not landed yet must not report an impact";

        // The lead itself. A target crossing at 0.15 blocks/tick — an ordinary tank — is displaced
        // by more than the release tolerance over this fall, which is exactly why it is not
        // optional: at 52 ticks that is nearly 8 blocks against a ~7-block window.
        Vec3 mover = new Vec3(0.15, 0.0, 0.0);
        Vec3 led = PlaneNav.leadPoint(new Vec3(100.0, 64.0, 0.0), mover, hit.ticks());
        assert led.x - 100.0 > 7.0 : "a moving target must be led further than the release window";
        assert Math.abs(led.y - 64.0) < EPS : "the lead must not move the aim point vertically";

        // A parked target is aimed at exactly, with no offset invented for it.
        Vec3 still = PlaneNav.leadPoint(new Vec3(100.0, 64.0, 0.0), Vec3.ZERO, hit.ticks());
        assert still.distanceTo(new Vec3(100.0, 64.0, 0.0)) < EPS : "a still target gets no lead";
    }

    /**
     * The bombing ground track. This is the property whose absence was the whole bug: the run
     * matched the axis as a <b>heading</b> and not as a <b>line</b>, so the aircraft flew parallel
     * to the line it should have been on, offset by however far it drifted while it turned onto
     * the bearing. Lateral offset does not decay with time the way a timing error does — a track a
     * few blocks to one side never satisfies the release window on any tick — so the aircraft flew
     * the entire run with the bay shut and then overflew.
     */
    private static void checkBombTrack() {
        Vec3 axis = new Vec3(0.0, 0.0, 1.0); // run due north, aim point at the origin
        double lookahead = 160.0;

        // A heading hold is the failure: already pointing along the axis, so it commands no
        // correction at all and the offset stands forever. Pinned so nobody restores it.
        double parked = PlaneNav.crossTrack(0.0 - 12.0, 0.0 - (-300.0), axis);
        assert Math.abs(parked) > 10.0 : "a 12-block offset must read as cross-track, got " + parked;

        // Pure pursuit closes it. Flown as a kinematic ideal — step one block toward the carrot
        // each tick — because what is being checked is the guidance law, not the airframe.
        double x = 12.0;
        double z = -300.0;
        double previous = Math.abs(PlaneNav.crossTrack(-x, -z, axis));
        double start = previous;
        for (int tick = 0; tick < 400 && z < -8.0; tick++) {
            double along = PlaneNav.alongTrack(-x, -z, axis);
            Vec3 carrot = PlaneNav.approachCarrot(0.0, 0.0, axis, along, lookahead);
            double dx = carrot.x - x;
            double dz = carrot.z - z;
            double len = Math.sqrt(dx * dx + dz * dz);
            assert len > EPS : "the carrot must never coincide with the aircraft";
            x += dx / len;
            z += dz / len;

            double cross = Math.abs(PlaneNav.crossTrack(-x, -z, axis));
            // Monotone, never overshooting through the line and back — an oscillating track is
            // one still rolling at the release point, which throws the store sideways.
            assert cross <= previous + EPS
                    : "cross-track must close monotonically: " + cross + " after " + previous;
            previous = cross;
        }
        assert previous < start * 0.1
                : "pure pursuit must null the offset over the run, left " + previous;

        // Beyond the aim point the carrot stops receding, so it can never end up behind the
        // aircraft and turn the overfly into a reversal. That is why the run holds the raw axis
        // once it is past.
        Vec3 atPad = PlaneNav.approachCarrot(0.0, 0.0, axis, 0.0, lookahead);
        assert Math.abs(atPad.z) < EPS : "at the aim point the carrot is the aim point";
    }

    /**
     * The release window: an explicit radius, measured against the target's hitbox, resolved along
     * and across the track rather than as one circle. The two errors are different problems —
     * along-track is timing and closes on its own, cross-track is geometry and never does — and a
     * single circular tolerance reports the second as if it were bad luck with the first.
     */
    private static void checkBombWindow() {
        // The window is the store's own blast, floored by config and capped as an angle — the same
        // composition PlaneWeapons.bombWindow performs. Pinned because the flat 8-block version
        // threw away two thirds of a Mk 82 and turned releases the crew would call hits into
        // overflies, which is exactly what a bomb run with no drop looks like from the ground.
        double blast = 22.0; // Mk 82
        double floor = 8.0;
        double cap = 30.0;
        for (double range : new double[] {40.0, 90.0, 120.0, 200.0}) {
            double cone = PlaneNav.fireConeDeg(blast, range, Math.toDegrees(Math.atan(floor / range)),
                    cap);
            double window = range * Math.tan(Math.toRadians(cone));
            assert window >= floor - EPS : "window fell under the floor at " + range + ": " + window;
            assert window <= blast + EPS
                    : "window must never exceed the blast at " + range + ": " + window;
            assert window > floor : "the blast must widen the window past the floor at " + range;
        }
        // A store with no declared blast still has to be releasable, or it is dead weight.
        double bare = PlaneNav.fireConeDeg(0.0, 120.0, Math.toDegrees(Math.atan(floor / 120.0)), cap);
        assert Math.abs(120.0 * Math.tan(Math.toRadians(bare)) - floor) < 1.0E-6
                : "a blastless store must fall back to exactly the floor";

        double radius = 8.0;
        double hx = 3.0; // a tank-sized hitbox
        double hz = 1.5;

        // Axis-aligned: the extents are just the half-widths, and they do not leak into each other.
        assert Math.abs(PlaneNav.boxExtent(0.0, 1.0, hx, hz) - hz) < EPS
                : "a run down Z reaches the box's Z half-depth";
        assert Math.abs(PlaneNav.boxExtent(1.0, 0.0, hx, hz) - hx) < EPS
                : "a run down X reaches the box's X half-width";

        // Diagonal: strictly more than either half-extent, because a box is longer across its
        // corner. An implementation that took the max instead would quietly shrink the window on
        // every run not flown along a world axis, which is nearly all of them.
        double diag = PlaneNav.boxExtent(Math.sqrt(0.5), Math.sqrt(0.5), hx, hz);
        assert diag > hx && diag < hx + hz : "diagonal extent out of range: " + diag;

        // The hitbox is what earns the window its width. An impact 10 blocks up the track from a
        // hull's centre is on the hull's back half plus the radius; a bare point-circle of the same
        // radius rejects it. This is the case the old test got wrong on every large vehicle.
        Vec3 axis = new Vec3(1.0, 0.0, 0.0);
        double alongLimit = radius + PlaneNav.boxExtent(axis.x, axis.z, hx, hz);
        assert alongLimit > 10.0 : "hitbox must widen the along window past 10, got " + alongLimit;
        assert Math.hypot(10.0, 0.0) > radius : "the same impact must miss a bare point-circle";

        // Cross and along are independent, and that is the whole point of splitting them. An
        // impact perfectly on time but four blocks to the side must fail on ALIGNMENT, so the log
        // blames the ground track rather than the timing.
        double dx = 0.0;
        double dz = 4.0;
        double along = PlaneNav.alongTrack(dx, dz, axis);
        double cross = PlaneNav.crossTrack(dx, dz, axis);
        assert Math.abs(along) < EPS : "no along-track error here: " + along;
        assert Math.abs(cross) > 3.0 : "the offset must show up as cross-track: " + cross;

        // And the reverse: dead on the track but short. Timing, not geometry.
        along = PlaneNav.alongTrack(-40.0, 0.0, axis);
        cross = PlaneNav.crossTrack(-40.0, 0.0, axis);
        assert Math.abs(cross) < EPS : "a track error must not appear as an along error";
        assert Math.abs(along) > alongLimit : "40 blocks short must be outside the window";
    }

    private static void checkIntercept() {
        // Stationary target: the intercept is the straight-line flight time and the aim point is
        // the target itself. Any lead here would be a systematic miss on every parked tank.
        Vec3 delta = new Vec3(60.0, 0.0, 0.0);
        double t = PlaneNav.interceptTime(delta, Vec3.ZERO, 12.0);
        assert Math.abs(t - 5.0) < 1.0E-9 : "stationary intercept time wrong: " + t;

        Vec3 aim = PlaneNav.interceptPoint(Vec3.ZERO, new Vec3(60.0, 0.0, 0.0), Vec3.ZERO,
                12.0, 0.0);
        assert aim.distanceTo(new Vec3(60.0, 0.0, 0.0)) < EPS
                : "stationary target must be aimed at directly, got " + aim;

        // Crossing target: the aim point leads it, and it leads it the way it is going.
        Vec3 crossing = PlaneNav.interceptPoint(Vec3.ZERO, new Vec3(60.0, 0.0, 0.0),
                new Vec3(0.0, 0.0, 0.5), 12.0, 0.0);
        assert crossing.z > 0.0 : "lead must be in the direction of travel, got " + crossing;
        assert crossing.z < 5.0 : "lead is implausibly large: " + crossing;

        // A jet crossing at range needs far more lead than any fixed cap: the shot has to meet it.
        Vec3 jet = new Vec3(0.0, 0.0, 2.0);
        Vec3 far = PlaneNav.interceptPoint(Vec3.ZERO, new Vec3(200.0, 0.0, 0.0), jet, 24.0, 0.0);
        assert Math.abs(far.z / jet.z - far.length() / 24.0) < 1.0E-6 : "the shot does not meet a fast crosser, aim " + far;

        // The solved time must actually satisfy the intercept: the projectile and the target arrive
        // at the same place at the same moment. This is the property, not the formula.
        double it = PlaneNav.interceptTime(new Vec3(60.0, 0.0, 0.0), new Vec3(0.0, 0.0, 0.5), 12.0);
        Vec3 meet = new Vec3(60.0, 0.0, 0.5 * it);
        assert Math.abs(meet.length() - 12.0 * it) < 1.0E-6
                : "intercept does not close: |meet|=" + meet.length() + " vs " + (12.0 * it);

        // Gravity raises the aim point, and only for weapons that actually have drop. A guided
        // missile passes 0 here precisely because compensating a drop it does not have aims high.
        Vec3 withDrop = PlaneNav.interceptPoint(Vec3.ZERO, new Vec3(60.0, 0.0, 0.0), Vec3.ZERO,
                12.0, 0.05);
        assert withDrop.y > 0.0 : "ballistic aim must be raised, got " + withDrop;
        Vec3 noDrop = PlaneNav.interceptPoint(Vec3.ZERO, new Vec3(60.0, 0.0, 0.0), Vec3.ZERO,
                12.0, 0.0);
        assert Math.abs(noDrop.y) < EPS : "guided aim must be flat, got " + noDrop;

        // Unreadable gun data (velocity 0 on the placeholder slots addon packs ship) must degrade
        // to aiming at the target, never to swinging the nose somewhere arbitrary.
        Vec3 broken = PlaneNav.interceptPoint(Vec3.ZERO, new Vec3(60.0, 0.0, 0.0),
                new Vec3(2.0, 0.0, 2.0), 0.0, 0.05);
        assert broken.distanceTo(new Vec3(60.0, 0.0, 0.0)) <= PlaneNav.MAX_AIM_OFFSET + EPS
                : "bad gun data must clamp the aim point, got " + broken;

        // A target faster than the projectile has no intercept at all; the answer must still be a
        // finite, forward-pointing aim rather than a NaN that poisons the steering.
        Vec3 unreachable = PlaneNav.interceptPoint(Vec3.ZERO, new Vec3(60.0, 0.0, 0.0),
                new Vec3(0.0, 0.0, 50.0), 3.0, 0.0);
        assert !Double.isNaN(unreachable.x) && !Double.isNaN(unreachable.z)
                : "unreachable target produced NaN aim";
        assert unreachable.distanceTo(new Vec3(60.0, 0.0, 0.0)) <= PlaneNav.MAX_AIM_OFFSET + EPS
                : "unreachable target must clamp, got " + unreachable;
    }

    // --- Hold -----------------------------------------------------------------------------------

    private static void checkOrbit() {
        double radius = 80.0;

        // Exactly on the circle: pure tangent, no radial component. If this drifts, the hold spirals
        // and the aircraft slowly leaves — which is the whole "planes wander off" report.
        Vec3 onCircle = PlaneNav.orbitSteer(radius, 0.0, radius, false);
        double radialOn = onCircle.x; // radial unit here is (1,0,0)
        assert Math.abs(radialOn) < 1.0E-9 : "on-circle steer has radial component " + radialOn;
        assert Math.abs(onCircle.length() - 1.0) < 1.0E-9 : "steer must be a unit vector";

        // Outside the circle: some of the steer points back in.
        Vec3 outside = PlaneNav.orbitSteer(radius * 2.0, 0.0, radius, false);
        assert outside.x < 0.0 : "outside the hold must steer inward, got " + outside;

        // Inside: some of it points back out.
        Vec3 inside = PlaneNav.orbitSteer(radius * 0.5, 0.0, radius, false);
        assert inside.x > 0.0 : "inside the hold must steer outward, got " + inside;

        // Opposite senses are genuinely opposite, so two aircraft on one anchor separate instead of
        // converging on each other.
        Vec3 cw = PlaneNav.orbitSteer(radius, 0.0, radius, true);
        Vec3 ccw = PlaneNav.orbitSteer(radius, 0.0, radius, false);
        assert cw.dot(ccw) < -0.9 : "clockwise and anticlockwise must oppose, got " + cw.dot(ccw);

        // Dead over the anchor is the singular case and must still answer something flyable.
        Vec3 centre = PlaneNav.orbitSteer(0.0, 0.0, radius, false);
        assert Math.abs(centre.length() - 1.0) < 1.0E-9 : "centre case must return a unit bearing";
    }

    // --- Approach geometry ----------------------------------------------------------------------

    private static void checkApproachAxis() {
        Vec3 axis = new Vec3(1.0, 0.0, 0.0); // final approach flown toward +X
        double padX = 100.0;
        double padZ = 0.0;

        // Aircraft 60 blocks short, on the centreline.
        double dx = padX - 40.0;
        double dz = padZ - 0.0;
        assert Math.abs(PlaneNav.alongTrack(dx, dz, axis) - 60.0) < EPS : "along-track wrong";
        assert Math.abs(PlaneNav.crossTrack(dx, dz, axis)) < EPS : "on-centreline cross must be 0";

        // Past the pad: along-track goes negative, which is the overshoot signal.
        assert PlaneNav.alongTrack(padX - 120.0, 0.0, axis) < 0.0
                : "flying past the pad must read as negative along-track";

        // Off to one side: the cross-track is the offset magnitude.
        assert Math.abs(Math.abs(PlaneNav.crossTrack(60.0, 25.0, axis)) - 25.0) < EPS
                : "cross-track magnitude wrong";

        // The carrot sits on the axis, ahead of the aircraft (which is 60 out, at x = 40), and
        // never beyond the pad.
        Vec3 carrot = PlaneNav.approachCarrot(padX, padZ, axis, 60.0, 20.0);
        assert Math.abs(carrot.z) < EPS : "carrot must be on the axis";
        assert carrot.x > 40.0 && carrot.x < padX + EPS
                : "carrot must lead the aircraft toward the pad, got " + carrot;
        assert Math.abs(carrot.x - 60.0) < EPS
                : "carrot must sit exactly the lookahead ahead, got " + carrot;
        Vec3 shortFinal = PlaneNav.approachCarrot(padX, padZ, axis, 5.0, 20.0);
        assert Math.abs(shortFinal.x - padX) < EPS
                : "inside the lookahead the carrot is the pad itself, got " + shortFinal;

        // The fix is one leg back up the axis from the pad — the point the pattern flies to.
        Vec3 fix = PlaneNav.approachFix(padX, padZ, axis, 140.0);
        assert Math.abs(fix.x - (padX - 140.0)) < EPS : "fix placed wrong: " + fix;

        // Established needs all three: near the axis, short of the pad, pointing down it. Any one of
        // them alone was the old behaviour, which descended at the pad from wherever it was.
        assert PlaneNav.established(4.0, 60.0, 10.0, 24.0, 140.0, 40.0) : "should be established";
        assert !PlaneNav.established(40.0, 60.0, 10.0, 24.0, 140.0, 40.0) : "wide of the axis";
        assert !PlaneNav.established(4.0, -10.0, 10.0, 24.0, 140.0, 40.0) : "already past the pad";
        assert !PlaneNav.established(4.0, 60.0, 80.0, 24.0, 140.0, 40.0) : "pointing the wrong way";
        assert !PlaneNav.established(4.0, 400.0, 10.0, 24.0, 140.0, 40.0) : "too far out for final";

        // Heading error is symmetric and wraps.
        double err = PlaneNav.headingErrorDeg(new Vec3(1, 0, 0), new Vec3(0, 0, 1));
        assert Math.abs(err - 90.0) < 1.0E-4 : "heading error wrong: " + err;
        assert PlaneNav.headingErrorDeg(new Vec3(1, 0, 0), new Vec3(-1, 0, 0)) > 179.0
                : "reciprocal heading must read as ~180";
    }

    private static void checkLandingPredicates() {
        // Flare needs BOTH gates. Height alone is what made the aircraft cut power over whatever it
        // was crossing and sink into it.
        assert PlaneNav.flareReady(6.0, 20.0, 8.0, 24.0) : "low and near should flare";
        assert !PlaneNav.flareReady(6.0, 200.0, 8.0, 24.0) : "low but far must NOT flare";
        assert !PlaneNav.flareReady(40.0, 10.0, 8.0, 24.0) : "near but high must NOT flare";

        // Touchdown on the pad is a landing, and so is a touchdown short of it that then rolls to a
        // stop. The second case is the one that was wrong: a plane cannot arrive already stationary
        // on the numbers, so treating "on the ground but not there yet" as a failure meant every
        // textbook landing was answered with a go-around, from the runway, forever.
        assert PlaneNav.settled(true, 4.0, 8.0, 0.6, 0.05) : "on the pad is landed";
        assert PlaneNav.settled(true, 60.0, 8.0, 0.01, 0.05) : "rolled to a stop is landed";
        assert !PlaneNav.settled(true, 60.0, 8.0, 0.6, 0.05) : "still rolling out is not finished";
        assert !PlaneNav.settled(false, 1.0, 8.0, 0.0, 0.05) : "still flying is not landed";

        // A go-around is only ever available while the wheels are up.
        assert PlaneNav.overshot(-40.0, 12.0) : "flown past the pad is a miss";
        assert !PlaneNav.overshot(60.0, 12.0) : "normal final is not a miss";
        assert !PlaneNav.overshot(-6.0, 12.0) : "a few blocks past is within the margin";
    }

    /**
     * The dive profile, which is where "the plane never attacks" came from: the run has to be
     * planned down to the altitude the aircraft levels at, not to the target's own, or the final
     * sample of every ground attack sits on the deck and the gate refuses all of them.
     */
    private static void checkDiveProfile() {
        double startY = 120.0;
        double endY = 42.0;
        double run = 100.0;

        assert Math.abs(PlaneTerrain.diveAltitudeAt(startY, endY, run, 0.0) - startY) < EPS
                : "the dive starts where the aircraft is";
        assert Math.abs(PlaneTerrain.diveAltitudeAt(startY, endY, run, run) - endY) < EPS
                : "the dive ends at the levelling altitude, NOT at the target";
        double mid = PlaneTerrain.diveAltitudeAt(startY, endY, run, run / 2.0);
        assert Math.abs(mid - 81.0) < EPS : "midpoint of a straight descent: " + mid;

        // Monotone, and clamped outside the run rather than extrapolating into the ground.
        assert PlaneTerrain.diveAltitudeAt(startY, endY, run, 10.0)
                > PlaneTerrain.diveAltitudeAt(startY, endY, run, 90.0) : "a dive descends";
        assert Math.abs(PlaneTerrain.diveAltitudeAt(startY, endY, run, run * 3.0) - endY) < EPS
                : "past the end of the run the profile holds, it does not keep descending";

        // A zero-length run is the degenerate case a target directly underneath produces.
        assert Math.abs(PlaneTerrain.diveAltitudeAt(startY, endY, 0.0, 5.0) - endY) < EPS
                : "a zero-length run answers its own end altitude";
    }

    // --- Leash ----------------------------------------------------------------------------------

    private static void checkLeash() {
        double soft = 256.0;
        double hard = soft * PlaneLeash.HARD_MULTIPLIER;

        assert PlaneLeash.evaluate(100.0, soft, PlaneLeash.State.FREE) == PlaneLeash.State.FREE;
        assert PlaneLeash.evaluate(300.0, soft, PlaneLeash.State.FREE) == PlaneLeash.State.RECALL
                : "past the soft ring must recall";
        assert PlaneLeash.evaluate(hard + 1.0, soft, PlaneLeash.State.FREE)
                == PlaneLeash.State.RETURN : "past the hard ring must abandon combat";

        // Hysteresis: coming back inside the soft ring is not enough to be free again, or the state
        // flips every time the fight drifts across the line and the aircraft never resolves it.
        assert PlaneLeash.evaluate(soft - 1.0, soft, PlaneLeash.State.RETURN)
                == PlaneLeash.State.RETURN : "must keep returning until well inside";
        assert PlaneLeash.evaluate(soft * PlaneLeash.RECOVER_FRACTION - 1.0, soft,
                PlaneLeash.State.RETURN) == PlaneLeash.State.FREE : "well inside releases the leash";
        assert PlaneLeash.evaluate(soft * PlaneLeash.RECOVER_FRACTION - 1.0, soft,
                PlaneLeash.State.RECALL) == PlaneLeash.State.FREE : "recall releases the same way";

        // The hard ring outranks whatever we were doing.
        assert PlaneLeash.evaluate(hard + 50.0, soft, PlaneLeash.State.RECALL)
                == PlaneLeash.State.RETURN;

        // Monotone: further away is never a weaker response.
        PlaneLeash.State prev = PlaneLeash.State.FREE;
        int lastRank = -1;
        for (double d = 0.0; d <= hard * 1.2; d += 8.0) {
            PlaneLeash.State s = PlaneLeash.evaluate(d, soft, prev);
            int rank = s.ordinal();
            assert rank >= lastRank : "leash weakened as distance grew, at " + d;
            lastRank = rank;
            prev = s;
        }
    }

    // --- Kinematics / terrain -------------------------------------------------------------------

    private static void checkKinematics() {
        // r = v / omega. Faster or lazier means wider; both are clamped to a flyable band.
        double slow = PlaneKinematics.turnRadius(1.0, 2.0);
        double fast = PlaneKinematics.turnRadius(3.0, 2.0);
        assert fast > slow : "faster must need a wider turn: " + fast + " vs " + slow;
        double agile = PlaneKinematics.turnRadius(2.0, 4.0);
        double sluggish = PlaneKinematics.turnRadius(2.0, 1.0);
        assert sluggish > agile : "a lazier hull must need a wider turn";

        assert PlaneKinematics.turnRadius(0.0, 2.0) >= PlaneKinematics.MIN_TURN_RADIUS
                : "a stopped hull must not imply a zero-radius turn";
        assert PlaneKinematics.turnRadius(100.0, 0.0) <= PlaneKinematics.MAX_TURN_RADIUS
                : "a straight-flying hull must not imply an infinite turn";

        // Sanity against the real geometry: 2 blocks/tick at 2 deg/tick is ~57 blocks of radius,
        // which is why a helicopter-sized 32-block orbit is not something a jet can fly.
        double r = PlaneKinematics.turnRadius(2.0, 2.0);
        assert r > 50.0 && r < 65.0 : "turn radius off the expected scale: " + r;
    }

    private static void checkProbe() {
        double slow = PlaneTerrain.probeDistance(0.1);
        double cruise = PlaneTerrain.probeDistance(2.0);
        double fast = PlaneTerrain.probeDistance(10.0);
        assert cruise > slow : "faster must look further ahead";
        assert slow >= 32.0 && fast <= 128.0 : "probe must stay in its band: " + slow + ".." + fast;
        // The whole point: at cruise the probe covers more than the old flat 48 blocks, which a jet
        // crossed in well under a second.
        assert cruise >= 48.0 : "cruise probe is shorter than the constant it replaced: " + cruise;

        // A detour is only real if the airframe can turn onto it before the obstacle.
        net.minecraft.world.phys.Vec3 north = new net.minecraft.world.phys.Vec3(0, 0, 1);
        net.minecraft.world.phys.Vec3 east = new net.minecraft.world.phys.Vec3(1, 0, 0);
        net.minecraft.world.phys.Vec3 slight = new net.minecraft.world.phys.Vec3(0.17, 0, 0.98);
        assert PlaneTerrain.turnReachable(north, north, 96.0, 400.0) : "no turn is always reachable";
        assert PlaneTerrain.turnReachable(north, slight, 96.0, 100.0) : "10 degrees at r=100 fits in 48 blocks";
        assert !PlaneTerrain.turnReachable(north, east, 96.0, 100.0) : "90 degrees at r=100 needs 157 blocks";
        assert PlaneTerrain.turnReachable(north, east, 128.0, 24.0) : "a nimble airframe makes the same turn";
        assert PlaneTerrain.turnReachable(north, east, 96.0, Double.NaN) : "unknown radius keeps the old answer";
        assert PlaneTerrain.turnReachable(north, east.scale(-1), 96.0, 24.0)
                == PlaneTerrain.turnReachable(north, east, 96.0, 24.0) : "left and right must agree";
    }

    private static void checkPitchSign() {
        // Positive xRot is nose-DOWN in SBW, so climbing to a higher hold is a negative command.
        // Getting this backwards flies the aircraft into the ground while "holding altitude".
        assert PlaneController.altitudePitch(100.0, 80.0) < 0.0 : "below the hold must pitch up";
        assert PlaneController.altitudePitch(80.0, 100.0) > 0.0 : "above the hold must pitch down";
        assert Math.abs(PlaneController.altitudePitch(100.0, 100.0)) < EPS : "on altitude is level";
        assert PlaneController.altitudePitch(10000.0, 0.0)
                >= -PlaneController.MAX_CRUISE_PITCH_DEG : "cruise pitch must stay bounded";
    }

    private static void checkModes() {
        // The dispatch splits on needsTarget(); a mode that needs one must never be a committed
        // mode, because the committed modes (takeoff, landing, parked) clear the target outright.
        for (PlaneMode m : PlaneMode.values()) {
            assert !(m.needsTarget() && m.isCommitted())
                    : m + " both requires a target and commits the aircraft";
        }
        assert PlaneMode.INGRESS.needsTarget() && PlaneMode.ATTACK.needsTarget()
                && PlaneMode.BREAK.needsTarget() : "the combat set must require a target";
        assert !PlaneMode.HOLD.needsTarget() && !PlaneMode.CRUISE.needsTarget()
                && !PlaneMode.RTB.needsTarget() : "the out-of-contact set must not";
        assert PlaneMode.LAND_PATTERN.isLanding() && PlaneMode.LAND_FINAL.isLanding()
                : "both halves of the approach must read as landing";
        assert !PlaneMode.LANDED.isLanding() : "already down is not an approach";
    }

    // --- Dubins entry -----------------------------------------------------------------------------

    /**
     * The Dubins solver. Continuity (start/end position AND direction, every segment join) is the
     * property that actually matters — a discontinuous path is worse than the teleport it replaces,
     * since the aircraft would be steered off a curve that does not connect to where it is. This was
     * verified first against a headless numeric prototype across ~10^5 randomized trials spanning
     * this mod's real turn-radius range before the Java geometry was written at all; these pin a
     * representative subset of that as an in-repo regression.
     */
    private static void checkDubins() {
        checkDubinsContinuity(new Vec3(0, 0, 0), new Vec3(0, 0, 1), new Vec3(0, 0, 40),
                new Vec3(0, 0, 1), 12.0, "straight ahead");
        checkDubinsContinuity(new Vec3(0, 0, 0), new Vec3(0, 0, 1), new Vec3(30, 0, 30),
                new Vec3(1, 0, 0), 15.0, "quarter turn");
        checkDubinsContinuity(new Vec3(0, 0, 0), new Vec3(1, 0, 0), new Vec3(-20, 0, 5),
                new Vec3(-1, 0, 0), 10.0, "reversal, tight offset (CCC region)");
        checkDubinsContinuity(new Vec3(5, 0, -5), new Vec3(0, 0, -1), new Vec3(-40, 0, 60),
                new Vec3(1, 0, 0), 30.0, "arbitrary large offset");
        checkDubinsContinuity(new Vec3(0, 0, 0), new Vec3(0, 0, 1), new Vec3(0, 0, 0.001),
                new Vec3(0, 0, 1), 8.0, "near-coincident start/end");

        // Same-heading straight shot: the shortest path must be (very nearly) the straight-line
        // distance — an implementation that always routes through an arc would never degrade to a
        // plain line, and this is the common case (an already-aligned entry never reaches the
        // solver at all in DrivePlaneGoal, but the geometry must still support it correctly).
        DubinsPath straight = Dubins.computePath(new Vec3(0, 0, 0), new Vec3(0, 0, 1),
                new Vec3(0, 0, 50), new Vec3(0, 0, 1), 10.0);
        assert Math.abs(straight.totalLength() - 50.0) < 1.0E-6
                : "aligned start/end must degrade to a straight line, got " + straight.totalLength();

        // A known closed-form case, independent of this class's own derivation: starting and ending
        // 2r apart on parallel reciprocal headings is exactly a semicircle, length = pi * r.
        double r = 9.0;
        DubinsPath semicircle = Dubins.computePath(new Vec3(0, 0, 0), new Vec3(0, 0, 1),
                new Vec3(2 * r, 0, 0), new Vec3(0, 0, -1), r);
        assert Math.abs(semicircle.totalLength() - Math.PI * r) < 1.0E-6
                : "U-turn offset by 2r must be exactly a semicircle: " + semicircle.totalLength()
                        + " vs " + (Math.PI * r);

        // The tight near-reversal case where a three-arc (RLR) path genuinely beats every CSC
        // alternative — the whole reason the full six-primitive set was built rather than CSC-only.
        // Expected length cross-checked independently against the CSC alternatives for this exact
        // case (LSL ~111.97, RSR ~117.78) via the headless numeric prototype before this was ported.
        DubinsPath tight = Dubins.computePath(new Vec3(0, 0, 0), new Vec3(1, 0, 0),
                new Vec3(5, 0, 3), new Vec3(-1, 0, 0), 10.0);
        assert Math.abs(tight.totalLength() - 69.08314538227336) < 1.0E-6
                : "CCC case length regressed, got " + tight.totalLength();
        assert tight.totalLength() < 111.0
                : "CCC case must beat the CSC alternatives, got " + tight.totalLength();

        // Determinism: the same inputs must produce the same answer every time — this codebase's AI
        // has no randomness anywhere so server and client (and repeated calls) agree.
        DubinsPath again = Dubins.computePath(new Vec3(0, 0, 0), new Vec3(1, 0, 0),
                new Vec3(5, 0, 3), new Vec3(-1, 0, 0), 10.0);
        assert Math.abs(tight.totalLength() - again.totalLength()) < 1.0E-9
                : "identical inputs must produce identical path lengths";

        // Sampling: a point taken from the path is (by construction) exactly on the path.
        DubinsPath sample = Dubins.computePath(new Vec3(0, 0, 0), new Vec3(0, 0, 1),
                new Vec3(40, 0, 40), new Vec3(1, 0, 0), 20.0);
        for (double s = 0.0; s <= sample.totalLength(); s += sample.totalLength() / 20.0) {
            Vec3 p = sample.pointAt(s);
            assert sample.deviation(p) < 1.0E-4
                    : "a point sampled from the path must have ~zero deviation from it, got "
                            + sample.deviation(p) + " at s=" + s;
        }
        // A point well off the path must read as meaningfully deviated, or the drift check that
        // triggers a recompute would never fire. Offset perpendicular to the LOCAL tangent at the
        // midpoint (not an arbitrary world axis) so the displaced point cannot happen to land back
        // near some other part of the same curving path.
        double midS = sample.totalLength() / 2.0;
        Vec3 midpoint = sample.pointAt(midS);
        Vec3 midDir = sample.dirAt(midS);
        Vec3 perp = new Vec3(-midDir.z, 0.0, midDir.x);
        Vec3 offPath = midpoint.add(perp.scale(30.0));
        assert sample.deviation(offPath) > 20.0
                : "a point 30 blocks off the path must read as substantially deviated, got "
                        + sample.deviation(offPath);
    }

    /**
     * The one check that actually matters for a Dubins path used as a steering reference: it must
     * connect, exactly, in both position and direction, from the given start to the given end,
     * through every segment join in between. A path that is merely "short" but discontinuous would
     * steer the aircraft off a curve it is not on.
     */
    private static void checkDubinsContinuity(Vec3 startPos, Vec3 startDir, Vec3 endPos, Vec3 endDir,
                                              double radius, String label) {
        DubinsPath path = Dubins.computePath(startPos, startDir, endPos, endDir, radius);
        assert !path.segments().isEmpty() : label + ": path must have at least one segment";

        Vec3 p0 = path.pointAt(0.0);
        Vec3 d0 = path.dirAt(0.0);
        assert p0.distanceTo(startPos) < 1.0E-6 : label + ": start position mismatch, got " + p0;
        assert d0.dot(startDir) > 1.0 - 1.0E-6 : label + ": start direction mismatch, got " + d0;

        double total = path.totalLength();
        Vec3 pN = path.pointAt(total);
        Vec3 dN = path.dirAt(total);
        assert pN.distanceTo(endPos) < 1.0E-6 : label + ": end position mismatch, got " + pN;
        assert dN.dot(endDir) > 1.0 - 1.0E-6 : label + ": end direction mismatch, got " + dN;

        // Walk the joins between consecutive segments: the end of one must equal the start of the
        // next in both position and direction of travel.
        double s = 0.0;
        List<DubinsPath.Segment> segs = path.segments();
        for (int i = 0; i < segs.size() - 1; i++) {
            s += segs.get(i).length();
            Vec3 joinPos = path.pointAt(s);
            Vec3 joinDirBefore = segs.get(i).dirAt(segs.get(i).length());
            Vec3 joinDirAfter = segs.get(i + 1).dirAt(0.0);
            assert joinDirBefore.dot(joinDirAfter) > 1.0 - 1.0E-6
                    : label + ": segment " + i + " join direction mismatch, "
                            + joinDirBefore + " vs " + joinDirAfter;
            assert joinPos.distanceTo(segs.get(i + 1).pointAt(0.0)) < 1.0E-6
                    : label + ": segment " + i + " join position mismatch";
        }
    }

    /** Idle flights: size cap, sides apart, speed band, stickiness, succession, and the slot geometry. */
    private static void checkFlights() {
        java.util.function.IntFunction<PlaneFlights.Member> jet = id -> new PlaneFlights.Member(id, id * 10.0, 0.0, 0, 50.0, 4.0);
        List<PlaneFlights.Member> six = new java.util.ArrayList<>();
        for (int id = 1; id <= 6; id++) six.add(jet.apply(id));
        var a = PlaneFlights.cluster(six, java.util.Map.of());
        assert a.size() == 6 : "flights: six jets are all placed";
        assert a.get(1).leads() && a.get(1).size() == PlaneFlights.MAX_SIZE : "flights: the lowest id leads a full flight";
        assert a.get(5).leaderId() == 5 && a.get(6).leaderId() == 5 : "flights: the rest form a second flight";
        assert PlaneFlights.cluster(six, a).equals(a) : "flights: a rebuild on the same picture changes nothing";

        var split = PlaneFlights.cluster(List.of(jet.apply(1), new PlaneFlights.Member(2, 10.0, 0.0, 1, 50.0, 4.0)), java.util.Map.of());
        assert split.isEmpty() : "flights: RU and US never share a flight";
        var slowFast = PlaneFlights.cluster(List.of(jet.apply(1), new PlaneFlights.Member(2, 10.0, 0.0, 0, 30.0, 4.0)), java.util.Map.of());
        assert slowFast.isEmpty() : "flights: a slow airframe does not fly with a fast one";
        var far = PlaneFlights.cluster(List.of(jet.apply(1), new PlaneFlights.Member(2, 900.0, 0.0, 0, 50.0, 4.0)), java.util.Map.of());
        assert far.isEmpty() : "flights: too far apart to join";

        // Stickiness: a newcomer with a lower id joins as a wingman, it does not take the lead.
        var pair = PlaneFlights.cluster(List.of(jet.apply(5), jet.apply(6)), java.util.Map.of());
        var joined = PlaneFlights.cluster(List.of(jet.apply(2), jet.apply(5), jet.apply(6)), pair);
        assert joined.get(5).leads() && joined.get(6).index() == 1 && joined.get(2).index() == 2
                : "flights: a joiner fills the next slot, nobody reshuffles";
        // Succession: the leader drops out, the rest re-form under the lowest id.
        var after = PlaneFlights.cluster(List.of(jet.apply(2), jet.apply(6)), joined);
        assert after.get(2).leads() && after.get(6).leaderId() == 2 : "flights: the lowest id takes over";

        // Bands: three flights in reach never share one; a far flight may reuse band 0; a rebuild keeps them.
        List<PlaneFlights.Member> three = new java.util.ArrayList<>();
        for (int f = 0; f < 3; f++) {
            for (int k = 0; k < 2; k++) three.add(new PlaneFlights.Member(10 * f + k + 1, f * 500.0 + k * 10.0, 0.0, 0, 50.0, 4.0));
        }
        three.add(new PlaneFlights.Member(91, 5000.0, 0.0, 0, 50.0, 4.0));
        three.add(new PlaneFlights.Member(92, 5010.0, 0.0, 0, 50.0, 4.0));
        var banded = PlaneFlights.cluster(three, java.util.Map.of());
        assert banded.get(1).band() != banded.get(11).band() && banded.get(11).band() != banded.get(21).band()
                : "flights: neighbouring flights never share a band";
        assert banded.get(91).band() == 0 : "flights: a far flight reuses band 0";
        assert PlaneFlights.cluster(three, banded).equals(banded) : "flights: a rebuild keeps every band";
        var joinedLow = new java.util.ArrayList<>(three);
        joinedLow.add(new PlaneFlights.Member(0, 250.0, 0.0, 0, 50.0, 4.0));
        joinedLow.add(new PlaneFlights.Member(-1, 260.0, 0.0, 0, 50.0, 4.0));
        var after2 = PlaneFlights.cluster(joinedLow, banded);
        assert after2.get(1).band() == banded.get(1).band() && after2.get(11).band() == banded.get(11).band()
                : "flights: a new flight never bumps one on station";

        // Class preference, not a gate: a fighter joins the fighters over a nearer gunship flight, and the
        // gunships only when no fighter flight has room.
        var gun1 = new PlaneFlights.Member(1, 0.0, 0.0, 0, 50.0, 4.0, "gunship");
        var gun2 = new PlaneFlights.Member(2, 10.0, 0.0, 0, 50.0, 4.0, "gunship");
        var ftr1 = new PlaneFlights.Member(3, 300.0, 0.0, 0, 50.0, 4.0, "fighter_jet");
        var ftr2 = new PlaneFlights.Member(4, 310.0, 0.0, 0, 50.0, 4.0, "fighter_jet");
        var newcomer = new PlaneFlights.Member(5, 100.0, 0.0, 0, 50.0, 4.0, "fighter_jet");
        var start = PlaneFlights.cluster(List.of(gun1, gun2, ftr1, ftr2), java.util.Map.of());
        var mixed = PlaneFlights.cluster(List.of(gun1, gun2, ftr1, ftr2, newcomer), start);
        assert mixed.get(5).leaderId() == 3 : "flights: a fighter joins the fighter flight, not the nearer gunships";
        var alone = PlaneFlights.cluster(List.of(gun1, gun2, newcomer), PlaneFlights.cluster(List.of(gun1, gun2), java.util.Map.of()));
        assert alone.get(5).leaderId() == 1 : "flights: with no fighter flight, a fighter still flies with the gunships";

        // Geometry: a two ship's wingman sits behind and to the right; a vic's are either side.
        double[] e = PlaneFlights.slotPoint(0.0, 100.0, 0.0, 0.0, 1.0, 1, 2, 20.0);
        assert e[2] < 0.0 && e[0] < 0.0 && e[1] > 100.0 : "flights: echelon right is behind, to the right (-x facing +z), stepped up";
        double[] l = PlaneFlights.slotPoint(0.0, 100.0, 0.0, 0.0, 1.0, 1, 3, 20.0);
        double[] r = PlaneFlights.slotPoint(0.0, 100.0, 0.0, 0.0, 1.0, 2, 3, 20.0);
        assert Math.signum(l[0]) == -Math.signum(r[0]) && l[2] < 0.0 && r[2] < 0.0 : "flights: a vic has a wingman either side";
    }
}
