package com.neoalive.tacz_sewv.entity.ai.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.joml.Vector3f;

import com.neoalive.tacz_sewv.config.EasyMode;
import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.debug.PathingPerf;
import com.neoalive.tacz_sewv.debug.SewvDiag;
import com.neoalive.tacz_sewv.entity.ai.formation.DrivableGround;
import com.neoalive.tacz_sewv.entity.ai.maneuver.HybridPlanner;
import com.neoalive.tacz_sewv.entity.ai.maneuver.KPointPlanner;
import com.neoalive.tacz_sewv.entity.ai.maneuver.Maneuver;
import com.neoalive.tacz_sewv.entity.ai.maneuver.ManeuverPlanner;
import com.neoalive.tacz_sewv.entity.ai.maneuver.PursuitPoint;
import com.neoalive.tacz_sewv.entity.ai.maneuver.SweepCheck;
import com.neoalive.tacz_sewv.entity.ai.maneuver.TrackedClearance;
import com.neoalive.tacz_sewv.entity.ai.maneuver.TrackedPlanner;
import com.neoalive.tacz_sewv.entity.ai.maneuver.TrackedPlanner.Pose;
import com.neoalive.tacz_sewv.entity.ai.maneuver.WheelTurnModel;
import com.neoalive.tacz_sewv.entity.ai.maneuver.WheeledHelm;
import com.neoalive.tacz_sewv.entity.ai.navigation.GroundMobility;
import com.neoalive.tacz_sewv.entity.ai.navigation.GroundVehicleNodeEvaluator;
import com.neoalive.tacz_sewv.entity.ai.navigation.HullDims;
import com.neoalive.tacz_sewv.entity.ai.navigation.HullPathFinder;
import com.neoalive.tacz_sewv.entity.ai.navigation.PathStraightener;
import com.neoalive.tacz_sewv.entity.ai.sensor.GroundTerrainSensor;
import com.neoalive.tacz_sewv.entity.ai.support.PatrolSupport;
import com.neoalive.tacz_sewv.entity.ai.support.RepairLockSupport;
import com.neoalive.tacz_sewv.entity.ai.support.TowRecoverySupport;

/**
 * Makes a ground hull go where it is told. Knows nothing about why.
 *
 * <p>This is the whole of the Action layer's locomotion: pathfinding, obstacle avoidance, the
 * steering ramp, and the recovery from being wedged on terrain. {@link DriveVehicleGoal} decides
 * <em>where</em> — from {@link com.neoalive.tacz_sewv.entity.ai.utility.TacticalBrain} — and calls
 * one of these to get there. Split out because the two are genuinely different jobs with no shared
 * state beyond the hull, and having them in one class meant a 900-line file where a tactical
 * question and an A* throttle sat in the same scroll.
 *
 * <p><b>The governing rule, learned the hard way: while there is somewhere to go, drive EVERY tick
 * and never release the steering inputs.</b> SuperbWarfare ramps a tracked hull's turn rate only
 * while left/right stays held; the instant the inputs are released the rate collapses back to a
 * crawl. So every method here ends with inputs set, and {@link #stop()} is a real instruction
 * rather than the absence of one.
 *
 * <p>{@link HullFacts#isWheeled() Wheeled} hulls cannot turn in place. They roll through turns
 * (throttle duty-cycled on hard bends), aim further along the path polyline, and back-and-fill
 * when the bearing is behind the beam and the stern is clear. Tracked hulls pivot instead.
 */
public final class VehicleDriver {

    // Angle thresholds, tight when close, laxer when far (from SuperbRecruitz)
    private static final double MIN_ANGLE_RAD = Math.toRadians(3.0);
    private static final double MAX_ANGLE_RAD = Math.toRadians(22.5);
    private static final double MIN_DISTANCE = 2.0;
    private static final double MAX_DISTANCE = 20.0;

    // How far off a held bearing a parked hull tolerates before correcting. Without a deadband the
    // hull hunts across the exact bearing forever, since it can only turn in discrete held steps.
    static final double FACING_DEADBAND_RAD = Math.toRadians(8.0);

    // Pathfinding throttles: A* over the vehicle's block volume is the most expensive thing this
    // does, so a still-valid path is reused instead of recomputed on a fixed timer. Defaults live
    // in SewvConfig (recalc 40 / drift 6 blocks) — tighter values used to repath ~1 Hz while chasing.
    private static final double PATH_ABANDON_DRIFT = 16.0; // dest jumped this far → repath now (see jumpTolerance)
    // A jump may skip the recalc cooldown only this long after the last search, so a crew flipping plans every tick
    // cannot search every tick.
    private static final long JUMP_MIN_GAP_TICKS = 10;
    // How close (squared) the hull must be to a waypoint to treat it as reached and aim at the
    // next one. Re-evaluated from the live position every tick, so the aimed waypoint stays put
    // while the hull turns in place instead of jittering.
    private static final double NODE_REACHED_SQ = 9.0;
    // Wheeled hulls overshoot grid corners; consume nodes a touch earlier and aim further along
    // the polyline so the car rolls an arc instead of trying to pivot onto each vertex.
    private static final double WHEEL_NODE_REACHED_SQ = 16.0;
    // Pursuit lookahead along the path: 4 + 12 x speed blocks, clamped. Long at speed so the line is smooth, short
    // when slow so a corner is not cut through a building.
    private static final double WHEEL_LOOKAHEAD_MIN = 5.0;
    private static final double WHEEL_LOOKAHEAD_MAX = 12.0;
    // A bend taken over 1.3 x the speed it allows brakes rather than coasts.
    private static final double TURN_OVERSPEED = 1.3;
    // Route straightening: longest straight leg, and clearance tests per route.
    private static final double STRAIGHTEN_MAX_LEN = 24.0;
    private static final int STRAIGHTEN_MAX_TESTS = 64;
    // The LEGACY back-and-fill's own "lined up again" test, and nothing else. Which maneuver to
    // start is ManeuverPlanner.classify's job (its ARC_MAX_BEARING_RAD happens to share the value);
    // this stays so the legacy fallback ends exactly where it always did. Tuning one must not move
    // the other.
    private static final double LEGACY_BACK_AND_FILL_LINED_RAD = Math.toRadians(110.0);
    private static final int WHEEL_REVERSE_TICKS = 30;
    private static final int WHEEL_REVERSE_MAX_TICKS = 80;
    // Throttle duty through a wheeled turn: full ahead on mild curves, pulsed on hard ones so
    // momentum does not carry the hull into the wall the sensor just cleared.
    private static final double WHEEL_HARD_TURN_RAD = Math.toRadians(45.0);
    private static final int WHEEL_TURN_DUTY = 2;
    private static final int WHEEL_HARD_TURN_DUTY = 3;
    // 32 horizontal keeps the chunk snapshot at 5×5 chunks instead of 9×9; targets beyond it still
    // get a partial path that walks us closer. Ground vehicles never need a 64-block-tall volume.
    private static final int PATH_SEARCH_VERTICAL = 16;
    /** Offsets from the straight bearing tried for a leg's end ({@link #legGoal}). */
    private static final int[] LEG_SIDES = {0, 4, -4, 8, -8};

    private static int pathSearchRange() {
        try {
            return SewvConfig.PATH_SEARCH_RANGE.get();
        } catch (Throwable unbaked) {
            return 32;
        }
    }

    private static int pathMaxVisitedNodes() {
        try {
            return SewvConfig.PATH_MAX_VISITED_NODES.get();
        } catch (Throwable unbaked) {
            return 512;
        }
    }

    private static boolean pathGuided() {
        try {
            return SewvConfig.HULL_PATH_GUIDED.get();
        } catch (IllegalStateException e) {
            return true;
        }
    }

    /**
     * {@code pathDestQuantum}: snap a destination's X/Z to a grid before it is used as a PATH target. Standoff
     * and retreat points are recomputed from a moving target every tick; on a grid, most of that motion no
     * longer crosses the drift threshold that forces a repath. Steering still aims at the real destination.
     */
    static BlockPos quantize(BlockPos dest, int quantum) {
        if (quantum <= 1) return dest;
        int half = quantum / 2;
        return new BlockPos(Math.floorDiv(dest.getX() + half, quantum) * quantum, dest.getY(),
                Math.floorDiv(dest.getZ() + half, quantum) * quantum);
    }

    private static int pathDestQuantum() {
        try {
            return SewvConfig.PATH_DEST_QUANTUM.get();
        } catch (Throwable unbaked) {
            return 0;
        }
    }

    /** See {@link #farIdle}. Also halves the terrain sensor's column refresh rate. */
    public void setFarIdle(boolean farIdle) {
        this.farIdle = farIdle;
        this.sensor.setFarIdle(farIdle);
    }

    private static int pathRecalcCooldown() {
        return SewvConfig.PATH_RECALC_COOLDOWN_TICKS.get();
    }

    static int pathFailCooldown() {
        return SewvConfig.PATH_FAIL_COOLDOWN_TICKS.get();
    }

    private static int pathMaxAge() {
        return SewvConfig.PATH_MAX_AGE_TICKS.get();
    }

    private static double pathTargetDrift() {
        return SewvConfig.PATH_TARGET_DRIFT_BLOCKS.get();
    }

    /**
     * How far a path target may slide before the route is replaced: the configured floor close in, a fifth of the
     * remaining distance further out. Flank, follow, assist and march points slide with the hull or the target, and a
     * flat 6 blocks re-searched a route to a point 80 blocks away every cooldown for a few blocks of slide.
     */
    static double driftTolerance(double floor, double distToDest) {
        return Math.max(floor, 0.2 * distToDest);
    }

    /** Past this the destination has jumped (a new plan or order), and the cooldown is skipped. */
    static double jumpTolerance(double distToDest) {
        return Math.max(PATH_ABANDON_DRIFT, 0.4 * distToDest);
    }

    /**
     * May the route swapped out by the last jump be put back instead of searching? Only for a flip back to where it
     * went (ATTACK → FLANK → ATTACK), soon enough that the hull has not left it behind.
     */
    static boolean mayRestore(double driftSq, double toleranceSq, long sinceSwap, long window) {
        return driftSq <= toleranceSq && sinceSwap >= 0 && sinceSwap <= window;
    }

    // Stuck recovery: if the hull neither moves nor turns for this long while it is being told to
    // drive, it is wedged on terrain — straight reverse for a moment, then repath. No left/right
    // swing: alternating sides on a high-centered pit edge just rocks the hull in place (the
    // photo's side-to-side twitch). Rotation counts as progress so a slow turn-in-place is never
    // mistaken for being stuck.
    private static final int STUCK_TICKS_THRESHOLD = 40;      // 2s of no movement AND no rotation
    private static final double STUCK_MOVE_EPSILON_SQ = 0.04; // <0.2 block moved = no headway
    private static final float STUCK_YAW_EPSILON_DEG = 1.0F;  // <1° turned = no rotation
    private static final int UNSTICK_DURATION = 24;           // straight reverse ~1.2s (matches bank-lip)
    private static final int UNSTICK_COOLDOWN = 60;           // sit out ~3s before stuck can re-fire

    // Bank-lip faceplant: dry-over-deep-water center + full map blocked, with no
    // positional progress. Distinct from ordinary stuck (which ignores rotation) and from the wet
    // escape hatch (isInWater / amphibious). ~2s of full-fan rejection before reversing off the lip.
    private static final int BANK_LIP_BLOCK_TICKS = 40;
    private static final int BANK_LIP_REVERSE_DURATION = 24; // ~1.2s straight reverse off the lip

    // Hull-fan faceplant: the whisker fan is fully blocked (any reason — terrain, another
    // vehicle, an on-foot ally standing in the way), with nowhere to turn. Parallel to bank-lip —
    // not merged, since bank-lip's dry-over-deep-water case gets first refusal.
    //
    // Deliberately NOT gated on a block-duration threshold or a "hull-dominated" reason filter,
    // and deliberately has no in-place pivot-and-wait fallback (an earlier "holdAtEdge" turned in
    // place hoping an opening would appear, with a hysteresis band and a flip counter to keep it
    // from rocking). Both were live-tested and both leaked: a wedged hull either sat pinned
    // turning one way forever (no flips to count, so no escalation ever fired) or, once an
    // escalation existed, still visibly wiggled while the counter accumulated. A blocked fan is
    // tried against a safe retreat (see armFanReverse) the INSTANT it happens — never blind, it
    // still probes -desired/+25/-25 and only backs into a heading that tests clear first — and if
    // no retreat is safe either, the hull simply stops and re-probes next tick. No pivoting, no
    // hysteresis state, no counter: the only two outcomes are "back away" or "hold still", both
    // of which converge properly once the obstruction (terrain, traffic, a knot of allies) clears.
    private static final int HULL_FAN_REVERSE_DURATION = 24;
    private static final double[] HULL_FAN_RETREAT_OFFSETS_DEG = {0.0, 25.0, -25.0};

    // Submerged failsafe: bypasses the sensor/pathfinder entirely, direct steer to nearest land.
    private static final int SUBMERGED_ESCAPE_RADIUS = 8;

    // Same bare angle>0 sign-test bug, third location: driveFaceAndReverse's facing correction
    // has only a symmetric deadband (FACING_DEADBAND_RAD), no directional memory, so a hull that
    // can't cleanly back away (colliding with terrain while reversing) flip-flops its facing
    // turn every tick while setBackInputDown stays held the whole time — "wiggle and also goes
    // backwards", live-tested as a distinct occurrence from the pure-pivot case above.
    static final double REVERSE_FACE_HYSTERESIS_RAD = Math.toRadians(15.0);

    private final AbstractUnit unit;
    private final HullFacts hull;
    private final GroundTerrainSensor sensor;
    private final GroundVehicleNodeEvaluator nodeEvaluator = new GroundVehicleNodeEvaluator();
    /** Rebuilt when {@code pathMaxVisitedNodes} changes (the cap is a constructor argument). */
    private PathFinder pathFinder;
    private int pathFinderNodes;
    /** Game time this hull was first refused a search by {@link PathBudget}; MIN_VALUE = not waiting. */
    private long pathWaitingSince = Long.MIN_VALUE;
    /** Idle and far from every player ({@code groundFarLodBlocks}); set by the drive goal each tick. */
    private boolean farIdle;

    // The hull, as the Entity every positional read needs. Steering goes through `input` only, so
    // a non-SBW hull (compat/lv) is driven by the same code; `sbw` is the same hull when it is an
    // SBW one and gates the collaborators that only exist there (repair lock, tow recovery, pods).
    private Entity vehicle;
    private VehicleEntity sbw;
    private HullInput input;
    private HullProfile profile;

    private Path currentPath;
    private static final long DIMS_REFRESH_TICKS = 20;
    private HullDims dimsMemo;
    private long dimsMemoAt;
    /** The route in hand is partial and walked to its end ({@link #getSteerTarget}): hold, do not ram. */
    private boolean atReachableLimit;
    private int pathRecalcCooldown;
    private int pathAge;
    private BlockPos lastPathTarget;
    // The route the last jump replaced, kept so a flip straight back reuses it (see mayRestore).
    private Path prevPath;
    private BlockPos prevPathTarget;
    private int prevPathAge;
    private long prevSwappedAt = Long.MIN_VALUE;
    private long lastSearchAt = Long.MIN_VALUE;

    private Vec3 lastStuckPos;
    private float lastStuckYaw;
    private int stuckTicks;
    private int unstickTicksLeft;
    private int unstickCooldown;
    private BlockPos lastLoggedSteerTarget;
    private BlockPos lastPathNode;

    private int bankLipFanBlockedTicks;
    private int bankLipReverseTicksLeft;
    private Vec3 lastBankLipPos;
    private Vec3 bankLipReverseAway; // horizontal direction to keep facing while reversing

    private int hullFanReverseTicksLeft;
    private Vec3 hullFanFaceDesired; // face the fouled goal / obstacle while reversing

    private int submergedStrandedTicks;
    private Vec3 lastSubmergedPos;

    // 0 = undecided, >0 = committed left, <0 = committed right — see driveFaceAndReverse.
    private int reverseFaceTurn;

    // Three-point turn (back and fill). Separate from hull-fan / bank-lip recovery: those
    // reverse straight away from an obstruction; this swings the bow onto a bearing behind the beam.
    private int wheelReverseTicks;
    private int wheelReverseTotal;
    private boolean wheelReverseSwingLeft;
    private int wheelThrottlePhase;

    /**
     * Forward speed limit, blocks per tick; NaN = none. Closed loop on the hull's measured speed: the throttle is
     * held only while the hull is slower than this, so it settles at the cap whatever the hull's top speed or the
     * ground — the same no-per-hull-constant reasoning as the ship's turn duty. A march sets it so infantry keep up.
     */
    private double speedCap = Double.NaN;
    private final HullPace.Sampler paceSampler = new HullPace.Sampler();

    // Reverse gear and range holding.
    private final Gearbox gearbox = new Gearbox(this);
    /** Last resort for a wheeled hull its turning circle has wedged ({@link #tickWedgeEscape}). */
    private final WedgeEscape wedge = new WedgeEscape();

    // Planned multi-point maneuvers (ManeuverPlanner). The route run is recovery-like state and
    // clearRecovery drops it; the ARRIVAL state below must not live there, because DriveVehicleGoal
    // calls clearRecovery after every parked tick and would wipe a shuffle mid-segment.
    /** Whether the steer point last chosen is the destination or the path's last node. */
    private boolean steerIsFinal;
    private ManeuverRun routeRun;
    private long maneuverWaitingSince = Long.MIN_VALUE;
    private int maneuverCooldown;
    // Arrival (holdStation) state: survives clearRecovery, reset by clear() and on leaving the
    // ring by more than ManeuverPlanner.SHUFFLE_BOUND x arrival radius.
    private boolean aligning;
    private ManeuverRun arrivalRun;
    private int arrivalPlans;
    private int arrivalTicks;

    // The hull as attached now, for the Gearbox.
    AbstractUnit unit() {
        return this.unit;
    }

    Entity vehicle() {
        return this.vehicle;
    }

    VehicleEntity sbw() {
        return this.sbw;
    }

    HullFacts hull() {
        return this.hull;
    }

    HullInput input() {
        return this.input;
    }

    GroundTerrainSensor sensor() {
        return this.sensor;
    }

    public VehicleDriver(AbstractUnit unit, HullFacts hull) {
        this.unit = unit;
        this.hull = hull;
        this.sensor = new GroundTerrainSensor(unit);
    }

    /** Hold forward speed to {@code cap} blocks/tick; NaN lifts the limit. Re-asserted by its owner every tick. */
    public void setSpeedCap(double cap) {
        this.speedCap = cap;
    }

    /** Infantry-cover pace: the march pace, so a hull shielding a squad moves the way a march does. */
    public void setInfantryPace(boolean pace) {
        this.speedCap = pace ? com.neoalive.tacz_sewv.entity.ai.march.MarchRegistry.pace() : Double.NaN;
    }

    /** May the throttle be held this tick under the speed cap? */
    boolean underSpeedCap() {
        return Double.isNaN(this.speedCap) || this.vehicle.getDeltaMovement().horizontalDistance() < this.speedCap;
    }

    public void attach(VehicleEntity v) {
        if (this.sbw != v) {
            forgetPath();
            cancelTracked("hull_changed");
            this.hybridLastGoal = null;
            this.hybridWaitingSince = Long.MIN_VALUE;
        }
        if (this.vehicle != v) this.dimsMemo = null;
        if (this.sbw != v || this.input == null) {
            this.input = new ShiftGuard(new SbwHullInput(v), () -> this.hull.isWheeled() && v.onGround());
            this.helm.reset();
        }
        this.vehicle = v;
        this.sbw = v;
        this.profile = null;
        this.sensor.attach(v);
    }

    /** Drive a hull that is not an SBW {@code VehicleEntity}: steering through {@code in}, size
     * and mobility from {@code p}. SBW-only recovery hooks are skipped for it. */
    public void attach(Entity hull, HullInput in, HullProfile p) {
        if (this.vehicle != hull) {
            forgetPath();
            this.dimsMemo = null;
        }
        this.vehicle = hull;
        this.sbw = null;
        this.input = in;
        this.profile = p;
        this.sensor.attach(hull, in, p);
    }

    private boolean repairLocked() {
        return this.sbw != null && RepairLockSupport.isLocked(this.sbw);
    }

    private boolean amphibious() {
        return this.profile != null ? this.profile.amphibious() : GroundMobility.isAmphibious(this.sbw);
    }

    private double hullWidth() {
        return dims().width();
    }

    /** {@link HullDims} for the attached hull, re-read at most every {@link #DIMS_REFRESH_TICKS}. */
    private HullDims dims() {
        long now = this.unit.level().getGameTime();
        if (this.dimsMemo == null || now < this.dimsMemoAt || now - this.dimsMemoAt >= DIMS_REFRESH_TICKS) {
            this.dimsMemo = HullDims.of(this.vehicle);
            this.dimsMemoAt = now;
        }
        return this.dimsMemo;
    }

    /** Age the pathfinding throttles. Call once per game tick before any steering. */
    public void tickTimers() {
        if (this.pathRecalcCooldown > 0) this.pathRecalcCooldown--;
        if (this.maneuverCooldown > 0) this.maneuverCooldown--;
        this.gearbox.tickTimers();
        if (this.sbw != null) this.paceSampler.sample(this.sbw, this.hull.pace(), this.hull.turnSteeringSpeed());
    }

    /**
     * Drive toward {@code dest}.
     *
     * <p>The pathfinder is purely advisory: we steer toward its next waypoint when it has one, and
     * straight at the destination when it doesn't — but we always steer. An earlier
     * path-authoritative version stopped the hull on any tick the pathfinder had no fresh route,
     * which reset the turn ramp constantly and left the tank pivoting in place forever.
     */
    public void navigateTo(BlockPos dest, double distanceSq) {
        PathingPerf.driveTicks++;
        // Route age counts driving ticks only: a hull parked for a while still holds a good route for a short
        // correction, and ageing it while parked forced a full search on every re-drive.
        this.pathAge++;
        if (repairLocked()) { cancelTracked("repair_lock"); stop(); return; }
        // An emplacement cannot move: no path, no steering, no stuck recovery.
        if (this.sbw != null && HullFacts.engineType(this.sbw) == com.atsuishio.superbwarfare.data.vehicle.subdata.EngineType.FIXED) {
            stop();
            return;
        }
        if (checkSubmergedFailsafe()) return;
        this.navDest = dest;
        if (helmApplies()) {
            long now = this.unit.level().getGameTime();
            this.helm.observe(runningEpisode(), now);
            this.helm.track(now, dest.getX() + 0.5, dest.getZ() + 0.5, Math.sqrt(horizontalDistSq(dest)));
        }
        if (tickArrivalHysteresis(dest)) {
            endWedgeEscape();
            return;
        }
        if (this.trackedRun != null) {
            if (runTracked(this.trackedRun, dest)) return;
            this.trackedRun = null;
            forgetPath();
            stop();
            return;
        }
        // A Hybrid A* route in progress owns the hull until it ends; then the normal stack routes from where it is.
        if (this.hybridRun != null) {
            int status = runHybrid(this.hybridRun);
            if (status == RUN_ACTIVE) return;
            this.hybridRun = null;
            this.currentPath = null;
            this.pathRecalcCooldown = 0;
            if (status == RUN_ABORTED) {
                stop();
                return;
            }
        }
        tickWedgeEscape();
        // Bank-lip reverse: face the blocked destination (usually into the water) and reverse off
        // the overhang. Abort if SBW reports wet — that is the existing escape-hatch case, not
        // this recovery.
        if (this.bankLipReverseTicksLeft > 0) {
            if (this.vehicle.isInWater()) {
                SewvDiag.waterEvent("bankLip reverse ABORT wet unit={}#{} vehicle={}#{} pos={}",
                        this.unit.getClass().getSimpleName(), this.unit.getId(),
                        this.vehicle.getName().getString(), this.vehicle.getId(),
                        this.vehicle.blockPosition());
                this.bankLipReverseTicksLeft = 0;
                this.bankLipFanBlockedTicks = 0;
            } else {
                this.bankLipReverseTicksLeft--;
                if (!sternClear()) {
                    this.bankLipReverseTicksLeft = 0;
                    this.bankLipFanBlockedTicks = 0;
                    stop();
                    return;
                }
                driveFaceAndReverse(this.bankLipReverseAway);
                if (this.bankLipReverseTicksLeft == 0) {
                    this.currentPath = null;
                    this.pathRecalcCooldown = 0;
                    this.bankLipFanBlockedTicks = 0;
                    SewvDiag.waterEvent("bankLip reverse END unit={}#{} vehicle={}#{} pos={}: resume pathing",
                            this.unit.getClass().getSimpleName(), this.unit.getId(),
                            this.vehicle.getName().getString(), this.vehicle.getId(),
                            this.vehicle.blockPosition());
                }
                return;
            }
        }

        // Hull-fan reverse: face the fouled desired bearing and reverse along a pre-cleared
        // retreat. Separate gate from bank-lip — see armFanReverse.
        if (this.hullFanReverseTicksLeft > 0) {
            this.hullFanReverseTicksLeft--;
            if (!sternClear()) {
                this.hullFanReverseTicksLeft = 0;
                stop();
                return;
            }
            driveFaceAndReverse(this.hullFanFaceDesired);
            if (this.hullFanReverseTicksLeft == 0) {
                this.currentPath = null;
                this.pathRecalcCooldown = 0;
                SewvDiag.pathingEvent("hullFan reverse END unit={}#{} vehicle={}#{} pos={}: resume pathing",
                        this.unit.getClass().getSimpleName(), this.unit.getId(),
                        this.vehicle.getName().getString(), this.vehicle.getId(),
                        this.vehicle.blockPosition());
            }
            return;
        }

        // Wedged on terrain: reverse only when the stern is clear (ORCA + terrain), else hold.
        // Blind reverse was the reverse→abort→reverse loop when allies packed the stern.
        if (this.unstickTicksLeft > 0) {
            this.unstickTicksLeft--;
            if (!sternClear()) {
                this.unstickTicksLeft = 0;
                this.unstickCooldown = UNSTICK_COOLDOWN;
                stop();
                return;
            }
            this.input.setInputs(false, true, false, false);
            if (this.unstickTicksLeft == 0) {
                this.unstickCooldown = UNSTICK_COOLDOWN;
            }
            return;
        }

        // Planned multi-point maneuver in progress — finish it before any other steer.
        if (this.routeRun != null) {
            int status = runManeuver(this.routeRun);
            if (status == RUN_ACTIVE) return;
            this.routeRun = null;
            if (status == RUN_ABORTED) {
                this.currentPath = null;
                this.pathRecalcCooldown = 0;
                this.maneuverCooldown = pathFailCooldown();
                stop();
                return;
            }
            // done: steer normally this same tick
        }

        // Wheeled back-and-fill in progress — finish the episode before any forward steer.
        if (this.wheelReverseTicks > 0) {
            BlockPos steer = getSteerTarget(dest);
            backAndFillWheeled(steer);
            return;
        }

        // After an unstick, do not immediately plough forward into the same snag — and do not
        // re-arm stuck recovery until the cooldown elapses. If the reverse already freed us,
        // resume normal steering.
        if (this.unstickCooldown > 0) {
            this.unstickCooldown--;
            Vec3 pos = this.vehicle.position();
            boolean freed = this.lastStuckPos != null
                    && pos.distanceToSqr(this.lastStuckPos) > STUCK_MOVE_EPSILON_SQ * 4.0;
            if (!freed) {
                stop();
                return;
            }
        } else if (!this.atReachableLimit && updateStuck()) {
            if (this.gearbox.inReverse()) {
                // Wedged astern: never unstick by reversing further. Turn round instead.
                this.gearbox.drop("stuck", true);
                this.stuckTicks = 0;
                stop();
                return;
            }
            if (settleFromPerch()) return;
            if (tryTracked(this.lastPathNode == null ? dest : this.lastPathNode, null, "stuck")) return;
            if (this.sbw != null) TowRecoverySupport.onStuckThresholdReached(this.sbw);
            if (!helmGrant(WheeledHelm.Kind.UNSTICK)) {
                this.stuckTicks = 0;
                stop();
                return;
            }
            this.unstickTicksLeft = UNSTICK_DURATION;
            this.stuckTicks = 0;
            if (SewvDiag.groundPathingVerbose()) {
                SewvDiag.pathing("stuck unit={}#{} vehicle={}#{} pos={} yaw={} -> unstick reverse dropPath",
                        this.unit.getClass().getSimpleName(), this.unit.getId(),
                        this.vehicle.getName().getString(), this.vehicle.getId(),
                        this.vehicle.blockPosition(), this.vehicle.getYRot());
            }
            this.currentPath = null;      // the route we were on led into the wall
            this.pathRecalcCooldown = 0;  // let it repath the instant we're free
            return;
        }

        this.gearbox.setGoal(dest);
        BlockPos steer = getSteerTarget(dest);
        if (this.noRouteNear) {
            this.noRouteNear = false;
            if (tryTracked(dest, null, "no_route")) {
                this.noRouteNear = this.trackedRun == null;
                return;
            }
            if (tryHybrid(dest, "no_route")) {
                stop();
                return;
            }
        }
        if (this.atReachableLimit && horizontalDistSq(steer) <= NODE_REACHED_SQ * 4.0) {
            if (tryTracked(dest, null, "partial")) return;
            // At the end of what is reachable: a real stop, and no stuck count for standing still on purpose.
            this.stuckTicks = 0;
            this.lastStuckPos = null;
            stop();
            return;
        }
        driveGroundVehicle(steer, distanceSq);
    }

    /**
     * Open the distance back out to {@code retreatRadius} via the normal drive stack
     * (pathfind + ORCA fan). Blind reverse-while-facing was removed: it skipped mutual
     * hull avoidance and rocked left/right on a bare angle sign test.
     */
    public void retreatFrom(BlockPos targetPos, double retreatRadius, double distanceSq) {
        if (repairLocked()) { stop(); return; }
        // An emplacement cannot move: no path, no steering, no stuck recovery.
        if (this.sbw != null && HullFacts.engineType(this.sbw) == com.atsuishio.superbwarfare.data.vehicle.subdata.EngineType.FIXED) {
            stop();
            return;
        }
        if (checkSubmergedFailsafe()) return;
        // A retreat names its threat: the gear choice may then back off bow-on rather than turn tail.
        this.gearbox.arm(Gearbox.Hold.RETREAT, targetPos, Double.NaN, this.vehicle.level().getGameTime());
        navigateTo(VehicleTargeting.computeStandoffPoint(this.vehicle, this.input::forwardDirection, targetPos, retreatRadius, 0.0),
                distanceSq);
    }

    /**
     * Open the range back out to a preferred ring, which is a preference and not a withdrawal: the hull backs
     * off astern or not at all. When reverse gear cannot do it (too far, stern blocked, a cooldown) it holds
     * bow-on and lets the turret work. Against a hull it also holds when the threat closes faster than this
     * hull reverses, since backing off cannot restore the range then and a crewed hull stops at its own ring.
     * Infantry has no ring and keeps coming, so a soldier on foot is never raced: the crew always backs off.
     *
     * @param ringRadius    the ring to drive toward
     * @param releaseRadius the range at which the caller stops backing off; the gear choice costs only that leg
     * @param threatHull    the hull the threat rides, for its closing speed; null for a threat on foot
     */
    public void openRangeFrom(BlockPos threat, double ringRadius, double releaseRadius, Entity threatHull,
                              double distanceSq) {
        if (repairLocked()) { stop(); return; }
        if (this.sbw != null && HullFacts.engineType(this.sbw) == com.atsuishio.superbwarfare.data.vehicle.subdata.EngineType.FIXED) {
            stop();
            return;
        }
        if (checkSubmergedFailsafe()) return;
        long now = this.vehicle.level().getGameTime();
        double cx = threat.getX() + 0.5 - this.vehicle.getX();
        double cz = threat.getZ() + 0.5 - this.vehicle.getZ();
        double range = Math.sqrt(cx * cx + cz * cz);
        this.gearbox.arm(Gearbox.Hold.OPEN_RANGE, threat, Math.max(0.0, releaseRadius - range), now);
        if (this.gearbox.eligible() && this.gearbox.threatOutpacesReverse(threatHull, now)) {
            if (this.gearbox.inReverse()) this.gearbox.drop("outpaced", false);
            holdBowOn(threat);
            return;
        }
        navigateTo(VehicleTargeting.computeStandoffPoint(this.vehicle, this.input::forwardDirection, threat, ringRadius, 0.0),
                distanceSq);
    }


    /**
     * Hold still facing {@code threat}. A tracked hull pivots onto it (enters past {@link #BOW_ON_ENTER_RAD},
     * settles inside the facing deadband, so a crossing target does not keep it hunting); a wheeled hull cannot
     * turn in place and simply holds.
     */
    public void holdBowOn(BlockPos threat) {
        if (repairLocked() || threat == null) { stop(); return; }
        if (this.sbw != null && HullFacts.engineType(this.sbw) == com.atsuishio.superbwarfare.data.vehicle.subdata.EngineType.FIXED) {
            stop();
            return;
        }
        this.gearbox.bowOn(threat);
    }

    /**
     * Turn in place onto {@code dir}, stopping once inside the deadband. Used both to hold a
     * formation heading and, from {@link #driveGroundVehicle}, to keep turning toward an
     * already-chosen clear {@code steer} while the hull's own facing hasn't caught up to it yet —
     * a plain deadband is correct there since {@code steer} is known-good, not a scan for one.
     */
    public void faceHeading(Vec3 dir) {
        if (repairLocked()) { stop(); return; }
        Vector3f forward = this.input.forwardDirection().normalize();
        double angle = VehicleTargeting.signedAngleTo(forward, dir);
        if (Math.abs(angle) < FACING_DEADBAND_RAD) {
            stop();
            return;
        }
        this.input.setInputs(false, false, angle > 0, angle < 0);
    }

    /** The bow's bearing on the ground. */
    public Vec3 facing() {
        Vector3f fwd = this.input.forwardDirection();
        return new Vec3(fwd.x, 0, fwd.z).normalize();
    }

    /** Full throttle along the hull's own axis, no route. False, and stopped, when that way is blocked. */
    public boolean runStraight(boolean ahead) {
        if (repairLocked()) { stop(); return true; }
        if (checkSubmergedFailsafe()) return true;
        clearRecovery();
        forgetPath();
        if (headingBlocked(ahead ? facing() : facing().scale(-1.0))) {
            stop();
            return false;
        }
        this.input.setInputs(ahead, !ahead, false, false);
        return true;
    }

    /** Release every steering input. An instruction to hold, not the absence of one. */
    public void stop() {
        this.input.setInputs(false, false, false, false);
    }

    /**
     * Wheeled hulls only: a tracked hull pivots out of what wedges a wheeled one, and a hull holding at the
     * reachable limit or afloat is standing still on purpose.
     */
    private void tickWedgeEscape() {
        if (!this.hull.isWheeled() || this.atReachableLimit || this.vehicle.isInWater()) {
            endWedgeEscape();
            return;
        }
        boolean was = this.wedge.active();
        boolean open = this.wedge.tick(this.unit.level().getGameTime(), this.vehicle.getX(), this.vehicle.getZ());
        if (open != was) {
            PathingPerf.wedgeEscapes += open ? 1 : 0;
            SewvDiag.pathingEvent("wedge escape {} unit={}#{} vehicle={}#{} pos={}", open ? "OPEN" : "CLOSE",
                    this.unit.getClass().getSimpleName(), this.unit.getId(),
                    this.vehicle.getName().getString(), this.vehicle.getId(), this.vehicle.blockPosition());
        }
        this.sensor.setLegacyWalls(open);
    }

    private void endWedgeEscape() {
        this.wedge.clear();
        this.sensor.setLegacyWalls(false);
    }

    /** True while the hull is wedged and stuck recovery is counting or running. */
    public boolean isPinned() {
        return this.unstickTicksLeft > 0
                || this.unstickCooldown > 0
                || this.stuckTicks > STUCK_TICKS_THRESHOLD / 2;
    }

    /** Whether the terrain sensor sees an obstacle along a horizontal heading. */
    public boolean headingBlocked(Vec3 horizontalDir) {
        if (!this.sensor.enabled() || horizontalDir.lengthSqr() < 1.0E-8) return false;
        return !this.sensor.headingClear(
                new Vec3(horizontalDir.x, 0, horizontalDir.z).normalize(),
                this.sensor.lookahead());
    }

    /**
     * Drop stuck/unstick state. Called whenever the goal isn't actively driving (no task, holding
     * the standoff band, parked) so a fresh drive starts clean.
     */
    public void clearRecovery() {
        cancelTracked("recovery_cleared");
        this.pivotTicks = 0;
        this.nextPivotProbe = 0;
        this.stuckTicks = 0;
        this.unstickTicksLeft = 0;
        this.unstickCooldown = 0;
        this.lastStuckPos = null;
        this.bankLipFanBlockedTicks = 0;
        this.bankLipReverseTicksLeft = 0;
        this.lastBankLipPos = null;
        this.bankLipReverseAway = null;
        this.hullFanReverseTicksLeft = 0;
        this.hullFanFaceDesired = null;
        this.reverseFaceTurn = 0;
        this.submergedStrandedTicks = 0;
        this.lastSubmergedPos = null;
        this.wheelReverseTicks = 0;
        this.wheelReverseTotal = 0;
        this.wheelThrottlePhase = 0;
        this.routeRun = null;
        this.gearbox.reset();
        endWedgeEscape();
    }

    /** Forget the hull entirely, for a crew leaving its seat. */
    public void clear() {
        softClear();
        forgetPath();
        this.vehicle = null;
        this.sbw = null;
        this.input = null;
        this.profile = null;
    }

    /**
     * Reset everything but the route, for a goal stop. The goal stops whenever there is briefly nowhere to go (an
     * idle dwell, inside the assist ring, a HOLD); dropping the route there made every restart a forced search, even
     * back to the same point. The drift and jump tests decide on restart whether the route still serves, and
     * {@link #attach} drops it if the crew comes back in a different hull.
     */
    public void softClear() {
        this.maneuverWaitingSince = Long.MIN_VALUE;
        this.maneuverCooldown = 0;
        resetArrival();
        this.lastLoggedSteerTarget = null;
        this.lastPathNode = null;
        this.pathWaitingSince = Long.MIN_VALUE;
        this.speedCap = Double.NaN;
        this.sensor.clear();
        this.helm.reset();
        this.hybridRun = null;
        clearRecovery();
    }

    private void forgetPath() {
        this.atReachableLimit = false;
        this.currentPath = null;
        this.lastPathTarget = null;
        this.pathRecalcCooldown = 0;
        this.prevPath = null;
        this.prevPathTarget = null;
        this.prevSwappedAt = Long.MIN_VALUE;
        this.lastSearchAt = Long.MIN_VALUE;
    }

    /**
     * The waypoint to steer at: the pathfinder's next reachable node when it has a usable route,
     * otherwise the destination itself. Never returns null — a missing path means "steer straight",
     * not "stop", because stopping kills the turn ramp.
     */
    private BlockPos getSteerTarget(BlockPos dest) {
        this.pursuitPoint = null;
        BlockPos pathDest = quantize(dest, pathDestQuantum());
        double targetDriftSq = this.lastPathTarget == null
                ? Double.MAX_VALUE
                : this.lastPathTarget.distSqr(pathDest);
        double toDest = Math.sqrt(this.vehicle.distanceToSqr(pathDest.getX() + 0.5, this.vehicle.getY(),
                pathDest.getZ() + 0.5));
        double driftTol = driftTolerance(pathTargetDrift(), toDest);
        double jumpTol = jumpTolerance(toDest);
        boolean pathStale = this.currentPath == null
                || (this.currentPath.isDone() && !this.atReachableLimit)
                || this.pathAge > EasyMode.pathCadence(this.unit, pathMaxAge())
                || targetDriftSq > driftTol * driftTol;
        // A far jump in destination (order change, retreat flip) means the route in hand points
        // somewhere we no longer want to go, so ignore the throttle and repath immediately rather
        // than coast toward the stale goal for ~20 ticks.
        boolean destJumped = targetDriftSq > jumpTol * jumpTol;
        long now = this.unit.level().getGameTime();

        // A flip straight back to the route the last jump replaced: put it back instead of searching.
        if (destJumped && this.prevPath != null && !this.prevPath.isDone()
                && mayRestore(this.prevPathTarget.distSqr(pathDest), driftTol * driftTol,
                        now - this.prevSwappedAt, pathRecalcCooldown())) {
            Path swappedPath = this.currentPath;
            BlockPos swappedTarget = this.lastPathTarget;
            int swappedAge = this.pathAge;
            this.currentPath = this.prevPath;
            this.lastPathTarget = this.prevPathTarget;
            this.pathAge = this.prevPathAge + (int) (now - this.prevSwappedAt);
            this.prevPath = swappedPath;
            this.prevPathTarget = swappedTarget;
            this.prevPathAge = swappedAge;
            this.prevSwappedAt = now;
            PathingPerf.pathRestored++;
            if (SewvDiag.groundPathingVerbose()) {
                SewvDiag.pathing("repath RESTORE unit={}#{} vehicle={}#{} dest={}",
                        this.unit.getClass().getSimpleName(), this.unit.getId(),
                        this.vehicle.getName().getString(), this.vehicle.getId(), dest);
            }
            destJumped = false;
            pathStale = this.pathAge > EasyMode.pathCadence(this.unit, pathMaxAge());
        }

        // Refresh on the throttle only; between refreshes keep following the path in hand (a route
        // to where the target was a few blocks ago is still a fine approximation) so steering
        // stays continuous.
        boolean jumpMayBypass = destJumped
                && (this.lastSearchAt == Long.MIN_VALUE || now - this.lastSearchAt >= JUMP_MIN_GAP_TICKS);
        boolean wantSearch = pathStale && (this.pathRecalcCooldown <= 0 || jumpMayBypass);
        // pathSearchesPerTick: refused hulls keep the route in hand and ask again next tick.
        if (wantSearch && !PathBudget.tryAcquire(this.unit.level(), this.pathWaitingSince, this.farIdle)) {
            if (this.pathWaitingSince == Long.MIN_VALUE) this.pathWaitingSince = this.unit.level().getGameTime();
            PathingPerf.pathDeferred++;
            wantSearch = false;
        }
        if (wantSearch) {
            this.pathWaitingSince = Long.MIN_VALUE;
            if (SewvDiag.groundPathingVerbose()) {
                SewvDiag.pathing("repath START unit={}#{} vehicle={}#{} dest={} stale={} done={} age={} cooldown={} driftSq={} destJumped={} pathNull={}",
                        this.unit.getClass().getSimpleName(), this.unit.getId(),
                        this.vehicle.getName().getString(), this.vehicle.getId(),
                        dest,
                        pathStale,
                        this.currentPath != null && this.currentPath.isDone(),
                        this.pathAge,
                        this.pathRecalcCooldown,
                        targetDriftSq,
                        destJumped,
                        this.currentPath == null);
            }
            if (destJumped && this.currentPath != null && this.lastPathTarget != null) {
                this.prevPath = this.currentPath;
                this.prevPathTarget = this.lastPathTarget;
                this.prevPathAge = this.pathAge;
                this.prevSwappedAt = now;
            }
            this.lastSearchAt = now;
            this.atReachableLimit = false;
            long t0 = System.nanoTime();
            recomputePath(pathDest);
            PathingPerf.pathNanos += System.nanoTime() - t0;
            PathingPerf.pathCalls++;
            this.lastPathTarget = pathDest;
            this.pathAge = 0;
            // Terrain won't have changed next tick — back off harder after a failed search.
            // Easy Mode repaths a hostile crew half as often — slower to react, never stuck: the
            // stuck detector and maneuver cooldowns are untouched.
            this.pathRecalcCooldown = EasyMode.pathCadence(this.unit,
                    this.currentPath == null ? pathFailCooldown() : pathRecalcCooldown());
            if (SewvDiag.groundPathingVerbose()) {
                SewvDiag.pathing("repath RESULT unit={}#{} vehicle={}#{} found={} reached={} nextNode={} nextIndex={} nodeCount={} cooldown={} dims={} k={}",
                        this.unit.getClass().getSimpleName(), this.unit.getId(),
                        this.vehicle.getName().getString(), this.vehicle.getId(),
                        this.currentPath != null,
                        this.currentPath != null && this.currentPath.canReach(),
                        nextNode(this.currentPath),
                        nextIndex(this.currentPath),
                        nodeCount(this.currentPath),
                        this.pathRecalcCooldown,
                        dims(),
                        GroundMobility.footprintHalf(dims().halfWidth()));
            }
        }

        // Consume every node we've already reached (measured from the LIVE hull position), then aim
        // at the first one still ahead. Re-deriving this from position each tick — instead of
        // advancing once per tick unconditionally — is what keeps the aimed waypoint fixed while the
        // hull turns in place, rather than marching down the path and swinging the steer angle.
        double reachedSq = this.hull.isWheeled() ? WHEEL_NODE_REACHED_SQ : NODE_REACHED_SQ;
        while (this.currentPath != null && !this.currentPath.isDone()) {
            BlockPos node = this.currentPath.getNextNodePos();
            double nodeDistSq = this.vehicle.distanceToSqr(
                    node.getX() + 0.5, this.vehicle.getY(), node.getZ() + 0.5);
            if (nodeDistSq >= reachedSq) {
                this.atReachableLimit = false;
                notePathNode(node);
                logSteerTarget("pathNode", node);
                return lookAheadSteer(node, dest);
            }
            if (SewvDiag.groundPathingVerbose()) {
                SewvDiag.pathing("path advance unit={}#{} vehicle={}#{} reachedNode={} distSq={} nextIndex={} nodeCount={}",
                        this.unit.getClass().getSimpleName(), this.unit.getId(),
                        this.vehicle.getName().getString(), this.vehicle.getId(),
                        node, nodeDistSq, nextIndex(this.currentPath), nodeCount(this.currentPath));
            }
            this.currentPath.advance();
        }
        if (this.currentPath != null && !this.currentPath.canReach() && startedClear(this.currentPath)
                && destWithinSearch(pathDest)) {
            // A partial route walked to its end, with the destination inside the searched area: nothing nearer is
            // reachable from here. Driving on at the destination only rams whatever made it unreachable. A search
            // that started in a blocked footprint (a wedged hull) is not that: stuck recovery keeps it.
            this.atReachableLimit = true;
            BlockPos end = this.currentPath.getEndNode() != null ? this.currentPath.getEndNode().asBlockPos() : dest;
            notePathNode(end);
            logSteerTarget("reachableLimit", end);
            this.steerIsFinal = true;
            return end;
        }
        this.atReachableLimit = false;
        notePathNode(dest);
        logSteerTarget("directDest", dest);
        this.steerIsFinal = true;
        return dest; // no usable path (or path exhausted) — steer straight at the goal
    }

    /**
     * A partial route to a destination this close was cut short by the terrain, not by the search range. Further
     * out, the end of a partial route is just the edge of the searched area and the next search carries on.
     */
    private boolean destWithinSearch(BlockPos pathDest) {
        double dx = pathDest.getX() + 0.5 - this.vehicle.getX();
        double dz = pathDest.getZ() + 0.5 - this.vehicle.getZ();
        double inside = pathSearchRange() - dims().halfLength() - 2.0;
        return dx * dx + dz * dz < inside * inside;
    }

    private static boolean startedClear(Path path) {
        return path.getNodeCount() > 0 && path.getNode(0).costMalus >= 0.0F;
    }

    /** Holding at the closest reachable point to an unreachable destination ({@link #getSteerTarget}). */
    public boolean atReachableLimit() {
        return this.atReachableLimit;
    }

    /**
     * For wheeled hulls, aim past the next grid vertex toward a point ~10 blocks along the
     * polyline so the car rolls through a corner instead of trying to face each node in place.
     * Tracked hulls keep the next node (they can pivot onto it).
     */
    /** The {@link PursuitPoint} on the rest of the route, or null when there is none. */
    private Vec3 pursuitAlong(int from, int count, double ld) {
        double[] xs = new double[count];
        double[] zs = new double[count];
        for (int i = Math.max(0, from - 1); i < count; i++) {
            var node = this.currentPath.getNode(i);
            xs[i] = node.x + 0.5;
            zs[i] = node.z + 0.5;
        }
        double[] p = PursuitPoint.along(xs, zs, from, count, this.vehicle.getX(), this.vehicle.getZ(), ld);
        return p == null ? null : new Vec3(p[0], this.vehicle.getY(), p[1]);
    }

    private BlockPos lookAheadSteer(BlockPos nextNode, BlockPos dest) {
        this.pursuitPoint = null;
        // Final = the destination or the path's LAST node (a quantised path's last node counts).
        // Only a final steer point may plan a multi-point maneuver — see ManeuverPlanner.
        if (!this.hull.isWheeled() || this.currentPath == null || this.currentPath.isDone()) {
            this.steerIsFinal = this.currentPath == null || this.currentPath.isDone()
                    || this.currentPath.getNextNodeIndex() == this.currentPath.getNodeCount() - 1;
            return nextNode;
        }
        int idx = this.currentPath.getNextNodeIndex();
        int count = this.currentPath.getNodeCount();
        this.steerIsFinal = idx == count - 1;
        double vx = this.vehicle.getX();
        double vz = this.vehicle.getZ();
        double ld = Mth.clamp(4.0 + 12.0 * this.vehicle.getDeltaMovement().horizontalDistance(),
                WHEEL_LOOKAHEAD_MIN, WHEEL_LOOKAHEAD_MAX);
        double lookaheadSq = ld * ld;
        BlockPos best = nextNode;
        for (int i = idx; i < count; i++) {
            var n = this.currentPath.getNode(i);
            BlockPos p = new BlockPos(n.x, n.y, n.z);
            double dx = p.getX() + 0.5 - vx;
            double dz = p.getZ() + 0.5 - vz;
            double dsq = dx * dx + dz * dz;
            best = p;
            if (dsq >= lookaheadSq) {
                // Skip the chord only when the terrain sensor says the cut is clear; otherwise
                // keep the nearer node so we do not drive through a building corner.
                if (i > idx && this.sensor.enabled()) {
                    Vec3 cut = new Vec3(dx, 0, dz);
                    if (cut.lengthSqr() > 1.0E-8
                            && !this.sensor.headingClear(cut.normalize(), this.sensor.lookahead())) {
                        return nextNode;
                    }
                }
                notePathNode(p);
                logSteerTarget("wheelLookahead", p);
                this.steerIsFinal = i == count - 1;
                this.pursuitPoint = pursuitAlong(idx, count, ld);
                return p;
            }
        }
        // Path shorter than lookahead — prefer the real destination if it is further out.
        double destDsq = this.vehicle.distanceToSqr(
                dest.getX() + 0.5, this.vehicle.getY(), dest.getZ() + 0.5);
        double bestDsq = this.vehicle.distanceToSqr(
                best.getX() + 0.5, this.vehicle.getY(), best.getZ() + 0.5);
        BlockPos pick = destDsq > bestDsq ? dest : best;
        notePathNode(pick);
        logSteerTarget("wheelLookaheadEnd", pick);
        this.steerIsFinal = true; // path shorter than the lookahead: the last node or dest itself
        return pick;
    }

    private void notePathNode(BlockPos node) {
        if (this.lastPathNode != null && !this.lastPathNode.equals(node)) {
            PathingPerf.pathFlips++;
        }
        this.lastPathNode = node;
    }

    private void recomputePath(BlockPos target) {
        try {
            int nodes = pathMaxVisitedNodes();
            boolean guided = pathGuided();
            if (this.pathFinder == null || this.pathFinderNodes != nodes
                    || guided != this.pathFinder instanceof HullPathFinder) {
                this.pathFinder = guided ? new HullPathFinder(this.nodeEvaluator, nodes)
                        : new PathFinder(this.nodeEvaluator, nodes);
                this.pathFinderNodes = nodes;
            }
            int range = pathSearchRange();
            BlockPos origin = this.vehicle.blockPosition();
            PathNavigationRegion region = new PathNavigationRegion(
                    this.unit.level(),
                    origin.offset(-range, -PATH_SEARCH_VERTICAL, -range),
                    origin.offset(range, PATH_SEARCH_VERTICAL, range));
            // Nodes are footprint corners: search to the corner whose footprint is centred on the target, then
            // move every node onto the hull centre, so everything downstream steers the centre where the search
            // cleared the footprint.
            int k = GroundMobility.footprintHalf(dims().halfWidth());
            // PathFinder.findPath() calls nodeEvaluator.prepare()/done() itself.
            BlockPos goal = legGoal(target);
            Path path = this.pathFinder.findPath(
                    region, this.unit, Set.of(goal.offset(-k, 0, -k)), range, 1, 1.0F);
            if (path != null && k != 0) {
                for (int i = 0; i < path.getNodeCount(); i++) {
                    Node n = path.getNode(i);
                    path.replaceNode(i, n.cloneAndMove(n.x + k, n.y, n.z + k));
                }
            }
            if (TowRecoverySupport.hasTowOrder(this.unit)) PathingPerf.towSearches++;
            if (path != null && !path.canReach()) notePartial(path, target, nodes);
            // The grid search found no way to a destination close enough for a hybrid search to reach.
            this.noRouteNear = ((path == null && this.hull.isTracked())
                    || ((path == null || !path.canReach()) && this.hull.isWheeled()))
                    && horizontalDistSq(target) <= HYBRID_TRIGGER_RANGE * HYBRID_TRIGGER_RANGE;
            if (path != null) path = straightened(path);
            this.currentPath = path;
        } catch (Exception e) {
            this.currentPath = null;
        }
    }

    /**
     * The target itself while the search can get there, otherwise a clear spot on the way. Searching for a spot out
     * of range visits everything in range first and still ends short.
     */
    private BlockPos legGoal(BlockPos target) {
        if (!pathGuided() || destWithinSearch(target)) return target;
        double dx = target.getX() + 0.5 - this.vehicle.getX();
        double dz = target.getZ() + 0.5 - this.vehicle.getZ();
        double d = Math.sqrt(dx * dx + dz * dz);
        int half = GroundMobility.footprintHalf(dims().halfWidth());
        for (int along = pathSearchRange() - 8; along >= 12; along -= 4) {
            for (int side : LEG_SIDES) {
                BlockPos spot = openGround(Mth.floor(this.vehicle.getX() + (dx * along - dz * side) / d),
                        Mth.floor(this.vehicle.getZ() + (dz * along + dx * side) / d), half);
                if (spot != null) return spot;
            }
        }
        return target;
    }

    /** The centre of a level drivable square of this half size, else null. */
    private BlockPos openGround(int x, int z, int half) {
        BlockPos centre = PatrolSupport.drivableColumn(this.unit.level(), x, z);
        if (centre == null || Math.abs(centre.getY() - this.vehicle.getY()) > PATH_SEARCH_VERTICAL / 2.0) return null;
        for (int ox = -half; ox <= half; ox++) {
            for (int oz = -half; oz <= half; oz++) {
                BlockPos at = PatrolSupport.drivableColumn(this.unit.level(), x + ox, z + oz);
                if (at == null || Math.abs(at.getY() - centre.getY()) > 1) return null;
            }
        }
        return centre;
    }

    private void notePartial(Path path, BlockPos target, int nodeCap) {
        PathingPerf.pathPartial++;
        if (!startedClear(path)) PathingPerf.partialStart++;
        else if (!destWithinSearch(target)) PathingPerf.partialRange++;
        else if (this.nodeEvaluator.visited() >= nodeCap - 1) PathingPerf.partialCap++;
        else PathingPerf.partialBlocked++;
    }

    /**
     * The route pulled taut ({@link PathStraightener}): a run of grid nodes the hull can drive straight through
     * becomes one leg, so a tracked hull stops turning at every staircase step. A leg must sweep clear for the
     * real hull ({@link GroundTerrainSensor#sweepClear}: width, step wall, water, peers) and keep every dropped
     * node within a block of the straight line's height.
     */
    private Path straightened(Path path) {
        int n = path.getNodeCount();
        if (n < 3 || !this.sensor.enabled()) return path;
        long t0 = System.nanoTime();
        double[] xs = new double[n];
        double[] zs = new double[n];
        for (int i = 0; i < n; i++) {
            Node node = path.getNode(i);
            xs[i] = node.x + 0.5;
            zs[i] = node.z + 0.5;
        }
        int[] tests = new int[1];
        int[] kept = PathStraightener.straighten(xs, zs, STRAIGHTEN_MAX_LEN, STRAIGHTEN_MAX_TESTS,
                (a, b) -> legClear(path, xs, zs, a, b), tests);
        PathingPerf.straightenNanos += System.nanoTime() - t0;
        PathingPerf.straightenCalls++;
        PathingPerf.straightenDropped += n - kept.length;
        if (kept.length == n) return path;
        List<Node> nodes = new ArrayList<>(kept.length);
        for (int i : kept) nodes.add(path.getNode(i));
        return new Path(nodes, path.getTarget(), path.canReach());
    }

    private boolean legClear(Path path, double[] xs, double[] zs, int a, int b) {
        int ya = path.getNode(a).y;
        int yb = path.getNode(b).y;
        for (int k = a + 1; k < b; k++) {
            double t = (double) (k - a) / (b - a);
            if (Math.abs(path.getNode(k).y - (ya + (yb - ya) * t)) > 1.0) return false;
        }
        double len = Math.hypot(xs[b] - xs[a], zs[b] - zs[a]);
        if (len < 1.0E-6) return true;
        double hx = (xs[b] - xs[a]) / len;
        double hz = (zs[b] - zs[a]) / len;
        int steps = Math.max(1, (int) Math.ceil(len));
        double[] x = new double[steps + 1];
        double[] z = new double[steps + 1];
        double[] fx = new double[steps + 1];
        double[] fz = new double[steps + 1];
        for (int s = 0; s <= steps; s++) {
            x[s] = xs[a] + hx * len * s / steps;
            z[s] = zs[a] + hz * len * s / steps;
            fx[s] = hx;
            fz[s] = hz;
        }
        return this.sensor.sweepClear(x, z, fx, fz, false);
    }

    /**
     * True once the hull has gone STUCK_TICKS_THRESHOLD ticks without either moving or turning
     * while being told to drive. Rotation counts as progress, so a legitimate (even slow)
     * turn-in-place is never flagged — only a hull truly pinned on terrain.
     */
    /**
     * A hull stuck on top of a tree has no input that brings it down: every way off reads as a wall, and a
     * reverse only grinds the canopy. Put it on the nearest clear drivable column instead, with the
     * spawner's own collision-checked search. Never with a player aboard.
     */
    private boolean settleFromPerch() {
        VehicleEntity hull = this.sbw;
        if (hull == null || !(hull.level() instanceof net.minecraft.server.level.ServerLevel level)) return false;
        if (!DrivableGround.perched(hull)) return false;
        for (Entity p : hull.getPassengers()) {
            if (p instanceof net.minecraft.world.entity.player.Player) return false;
        }
        BlockPos to = com.neoalive.tacz_sewv.spawn.TankSpawner.findClearSpawn(level, hull.blockPosition(), hull.getType());
        if (to == null) return false;
        Vec3 from = hull.position();
        hull.setDeltaMovement(Vec3.ZERO);
        hull.teleportTo(to.getX() + 0.5, to.getY(), to.getZ() + 0.5);
        this.stuckTicks = 0;
        this.lastStuckPos = null;
        this.currentPath = null;
        this.pathRecalcCooldown = 0;
        SewvDiag.pathingEvent("perch settle unit={}#{} vehicle={}#{} from={} to={}",
                this.unit.getClass().getSimpleName(), this.unit.getId(),
                hull.getName().getString(), hull.getId(), BlockPos.containing(from), to);
        return true;
    }

    private boolean updateStuck() {
        Vec3 pos = this.vehicle.position();
        float yaw = this.vehicle.getYRot();
        boolean moved = this.lastStuckPos == null
                || pos.distanceToSqr(this.lastStuckPos) > STUCK_MOVE_EPSILON_SQ
                || Math.abs(Mth.degreesDifference(yaw, this.lastStuckYaw)) > STUCK_YAW_EPSILON_DEG;
        if (moved) {
            this.lastStuckPos = pos;
            this.lastStuckYaw = yaw;
            this.stuckTicks = 0;
            return false;
        }
        return ++this.stuckTicks > STUCK_TICKS_THRESHOLD;
    }

    private void driveGroundVehicle(BlockPos targetPos, double distanceSq) {
        Vec3 desired = new Vec3(
                targetPos.getX() - this.vehicle.getX(),
                0,
                targetPos.getZ() - this.vehicle.getZ()
        ).normalize();

        boolean avoidance = this.sensor.enabled();
        Vec3 steer = desired;
        if (avoidance) {
            steer = this.sensor.chooseClearBearing(desired, this.sensor.lookahead(), this.stuckTicks > 0);
            if (steer == null) {
                // Boxed in on every probed bearing. No pivot-and-hope here — see the doc on
                // HULL_FAN_REVERSE_DURATION for why: try a safe retreat immediately.
                //
                // The route is dropped on the way out because the fan is centred on the bearing to
                // the next PATH NODE: if every approach to it is fouled, the route we are on is the
                // thing that is wrong, and a reverse in place cannot fix it either. The recalc
                // cooldown bounds how often that costs a search.
                if (SewvDiag.groundPathingVerbose()) {
                    SewvDiag.pathing("bearing BLOCKED unit={}#{} vehicle={}#{} target={} desired={} dropPath inWater={} pos={}",
                            this.unit.getClass().getSimpleName(), this.unit.getId(),
                            this.vehicle.getName().getString(), this.vehicle.getId(),
                            targetPos, desired, this.vehicle.isInWater(), this.vehicle.blockPosition());
                }
                this.currentPath = null;
                if (this.gearbox.inReverse()) this.gearbox.drop("boxedIn", true);
                if (noteBankLipFanBlocked(desired)) {
                    return; // reverse recovery started — inputs already set
                }
                if (armFanReverse(desired, "boxedIn")) {
                    return; // reverse armed — inputs already set
                }
                if (tryTracked(targetPos, desired, "boxed")) return;
                if (this.hull.isWheeled()) {
                    Vector3f fwd = this.input.forwardDirection().normalize();
                    // Boxed in: a planned turn sweeps its own arcs against the real hull, so it needs no clear
                    // corridor astern and can shuffle out of a pocket the blind reverse below cannot.
                    if (tryRoutePlan(fwd, targetPos, distanceSq)) return;
                    Vec3 stern = new Vec3(-fwd.x, 0, -fwd.z);
                    if ((!avoidance || this.sensor.headingClear(stern, this.sensor.lookahead()))
                            && beginWheelReverse(VehicleTargeting.signedAngleTo(fwd, desired))) {
                        backAndFillWheeled(targetPos);
                        return;
                    }
                }
                // No safe retreat this tick either — hold still and re-probe next tick rather than
                // pivot blind. updateStuck's own straight-reverse fallback still applies if this
                // persists (position AND yaw both genuinely static, unlike a pivot that always
                // "moves").
                stop();
                return;
            }
        }
        this.bankLipFanBlockedTicks = 0;

        if (this.gearbox.tick(steer)) return;
        if (this.gearbox.holdingRangeOnly()) {
            // Opening the range never turns tail: no reverse means hold bow-on.
            holdBowOn(this.gearbox.threat());
            return;
        }

        Vector3f forward = this.input.forwardDirection().normalize();
        double angle = VehicleTargeting.signedAngleTo(forward, steer);
        double angleThreshold = getRotationStopAngle(distanceSq);

        // Which maneuver, from the pose (ManeuverPlanner). Classified on the bearing the fan chose
        // at the target's distance, so an intermediate steer point lands in exactly the bands the
        // old 110-degree test had; only the final point brings in the radius test.
        double dist = Math.sqrt(horizontalDistSq(targetPos));
        // The final point is judged against the radius the goal will call "arrived": a slot the hull
        // rolls past inside it is reached, not a reason for a three-point turn (ManeuverPlanner#passesWithin).
        double arrive = this.steerIsFinal ? VehicleTargeting.arrivalDistance(this.unit, hullWidth()) : -1.0;
        ManeuverPlanner.Decision decision = ManeuverPlanner.classify(maneuverInput(forward,
                dist * Math.cos(angle), dist * Math.sin(angle), Double.NaN, arrive,
                this.steerIsFinal, !this.hull.isWheeled(), angleThreshold));
        if (decision.state() == ManeuverPlanner.State.MULTI_POINT) {
            if (decision.plan() && sternClearOrNoSensor(forward) && tryRoutePlan(forward, targetPos, distanceSq)) {
                return;
            }
            // No plan (refused, cooling down, nothing clear): today's behaviour for this bearing.
            if (!decision.plan() || Math.abs(angle) > ManeuverPlanner.ARC_MAX_BEARING_RAD) {
                legacyBehindBeam(forward, steer, angle, targetPos, avoidance);
                return;
            }
            // within the arc band: fall through to the roll-through, as before
        }
        // Only translate when the direction the hull would actually move (its facing) is itself
        // clear — while it is still swinging toward the chosen detour bearing the nose may still
        // point at the hazard.
        boolean facingClear = !avoidance
                || this.sensor.headingClear(horizontalFacing(forward), this.sensor.lookahead());

        if (this.hull.isTracked() && Math.abs(angle) >= FACING_DEADBAND_RAD
                && (!facingClear || Math.abs(angle) >= angleThreshold)) {
            if ((!facingClear || ++this.pivotTicks >= 12) && tryTracked(targetPos, steer, "turn")) return;
        } else {
            this.pivotTicks = 0;
        }

        if (facingClear && this.hull.isWheeled() && this.sbw != null && this.hull.steeringSpeed() > 0.0) {
            // The smoothed point only while the fan kept our bearing; a detour steers on the bearing it chose.
            Vec3 p = this.pursuitPoint;
            if (p != null && steer.dot(desired) > 0.9999) {
                Vec3 to = new Vec3(p.x - this.vehicle.getX(), 0.0, p.z - this.vehicle.getZ());
                if (to.lengthSqr() > 1.0E-6) {
                    pursue(VehicleTargeting.signedAngleTo(forward, to.normalize()), to.length());
                    return;
                }
            }
            pursue(angle, Math.sqrt(horizontalDistSq(targetPos)));
            return;
        }

        if (Math.abs(angle) < angleThreshold) {
            if (facingClear) {
                boolean throttle = underSpeedCap();
                this.input.setInputs(throttle, false, false, false);
            } else {
                // steer is a real, clear heading; the hull just hasn't finished turning onto it
                // yet, so keep turning — not a stuck case, faceHeading's plain deadband is enough.
                if (SewvDiag.groundPathingVerbose()) {
                    SewvDiag.pathing("forward BLOCKED unit={}#{} vehicle={}#{} target={} desired={} steer={} angleDeg={} thresholdDeg={} inWater={} pos={}",
                            this.unit.getClass().getSimpleName(), this.unit.getId(),
                            this.vehicle.getName().getString(), this.vehicle.getId(),
                            targetPos, desired, steer,
                            Math.toDegrees(angle), Math.toDegrees(angleThreshold),
                            this.vehicle.isInWater(), this.vehicle.blockPosition());
                }
                // Tracked can pivot onto the clear bearing. Wheeled cannot — rolling forward while
                // the nose still points at the hazard drives into it, so shuffle onto it or hold.
                if (this.hull.isWheeled()) {
                    if (tryRoutePlan(forward, targetPos, distanceSq)) return;
                    stop();
                } else {
                    faceHeading(steer);
                }
            }
        } else {
            // Wheeled: throttle through the turn (duty-cycled on hard bends). Tracked pivots stopped.
            // A wheeled hull with its nose on an obstacle turns only by rolling, so steering in place would
            // hold it there forever: shuffle onto the bearing instead.
            if (this.hull.isWheeled() && !facingClear && tryRoutePlan(forward, targetPos, distanceSq)) return;
            boolean roll = this.hull.isWheeled() && facingClear;
            this.input.setInputs(roll && underSpeedCap() && wheelThrottleTick(Math.abs(angle)), false, angle > 0,
                    angle < 0);
        }
    }

    // ------------------------------------------------------------------ hybrid A* fallback

    // A destination within this many blocks that the grid search cannot reach asks for a hybrid search.
    private static final double HYBRID_TRIGGER_RANGE = 40.0;
    // A failed search is not repeated toward the same spot (within 4 blocks) for this long.
    private static final long HYBRID_RETRY_TICKS = 400;
    private static final int HYBRID_MAX_TICKS = 1200;
    // Tight places: a crawl, and a short pursuit lookahead so the hull follows the planned arcs closely.
    private static final double HYBRID_SPEED = 0.25;
    private static final double HYBRID_LEG_DONE = 1.2;
    private static final double HYBRID_MAX_DEVIATION = 2.5;
    private static final int HYBRID_STALL_TICKS = 40;
    private static final double HYBRID_STALL_MOVE = 0.3;

    private TrackedRun trackedRun;
    private long nextPivotProbe;
    private int pivotTicks;

    private static final class TrackedRun {
        final List<TrackedPlanner.Leg> legs;
        final BlockPos destination;
        final boolean release;
        int leg;
        int ticks;
        int stalled;
        double best = Double.POSITIVE_INFINITY;

        TrackedRun(List<TrackedPlanner.Leg> legs, BlockPos destination, boolean release) {
            this.release = release;
            this.legs = legs;
            this.destination = destination;
        }
    }

    private Pose trackedPose() {
        Vector3f f = this.input.forwardDirection();
        return new Pose(this.vehicle.getX(), this.vehicle.getZ(), Math.atan2(f.z, f.x));
    }

    private boolean trackedAllowed() {
        return this.sbw != null && this.hull.isTracked() && !this.farIdle && this.sensor.enabled()
                && this.hull.turnSteeringSpeed() > 0 && !this.vehicle.isInWater() && !this.gearbox.holdingRangeOnly();
    }

    private boolean tryTracked(BlockPos near, Vec3 bearing, String why) {
        if (!trackedAllowed()) return false;
        BlockPos candidate = hybridGoal(near);
        BlockPos goal = horizontalDistSq(candidate) <= 2.25 ? this.navDest : candidate;
        long now = this.unit.level().getGameTime();
        if (now < this.hybridRetryAt && this.hybridLastGoal != null
                && this.hybridLastGoal.distSqr(goal) <= 16) return false;
        Pose start = trackedPose();
        double radius = dims().pivotRadius();
        if (bearing != null) {
            if (now < this.nextPivotProbe) return false;
            this.nextPivotProbe = now + 10;
            Pose turned = new Pose(start.x(), start.z(), Math.atan2(bearing.z, bearing.x));
            if (TrackedPlanner.sweep(start, turned, radius, this.sensor::trackedPoseClear)) return false;
        }
        if (!PathBudget.tryAcquire(this.unit.level(), this.hybridWaitingSince, false)) {
            if (this.hybridWaitingSince == Long.MIN_VALUE) this.hybridWaitingSince = now;
            this.nextPivotProbe = now;
            stop();
            return true;
        }
        this.hybridWaitingSince = Long.MIN_VALUE;
        this.hybridLastGoal = goal;
        this.hybridRetryAt = now + HYBRID_RETRY_TICKS;
        double arrive = goal.equals(this.navDest) ? VehicleTargeting.arrivalDistance(this.unit, hullWidth()) : 1.5;
        long before = System.nanoTime();
        boolean debug = SewvDiag.groundPathingVerbose();
        Map<Object, Double> contacts = new HashMap<>();
        boolean safe = this.sensor.trackedPoseClear(start, 0, contacts, debug ? reason -> SewvDiag.pathingEvent(
                "tracked hybrid START_REJECTED vehicle={} trigger={} goal={} reason={}",
                this.vehicle.getId(), why, goal, reason) : null);
        List<TrackedPlanner.Leg> legs = List.of();
        String objective = "route";
        if (safe && !contacts.isEmpty()) {
            objective = "release";
            legs = TrackedClearance.release(start, radius, contacts,
                    (pose, overlaps) -> this.sensor.trackedPoseClear(pose, 0, overlaps, null));
            if (debug && legs.isEmpty()) SewvDiag.pathingEvent(
                    "tracked hybrid START_REJECTED vehicle={} reason=no_release pose={} contacts={}",
                    this.vehicle.getId(), start, contacts);
        } else if (safe) {
            double gx = goal.getX() + 0.5;
            double gz = goal.getZ() + 0.5;
            double margin = this.sensor.trackedPoseClear(start, TrackedClearance.MARGIN, null, null)
                    ? TrackedClearance.MARGIN : 0;
            legs = TrackedPlanner.plan(start, gx, gz, arrive, this.hull.turnSteeringSpeed(), radius + 2 * margin,
                    pose -> this.sensor.trackedPoseClear(pose, margin, null, null));
            if (!legs.isEmpty()) {
                Pose end = legs.get(legs.size() - 1).to();
                if (Math.hypot(end.x() - gx, end.z() - gz) > arrive) objective = "turn_room";
            }
        }
        PathingPerf.hybridNanos += System.nanoTime() - before;
        PathingPerf.hybridCalls++;
        SewvDiag.pathingEvent("tracked hybrid why={} vehicle={} goal={} legs={} objective={}",
                why, this.vehicle.getId(), goal, legs.size(), objective);
        if (legs.isEmpty()) return false;
        PathingPerf.hybridFound++;
        clearRecovery();
        forgetPath();
        this.trackedRun = new TrackedRun(legs, this.navDest, !contacts.isEmpty());
        stop();
        return true;
    }

    private boolean runTracked(TrackedRun run, BlockPos dest) {
        if (!trackedAllowed()) {
            String reason = this.farIdle ? "far_idle" : this.vehicle.isInWater() ? "in_water"
                    : this.gearbox.holdingRangeOnly() ? "range_hold" : "tracked_unavailable";
            return abortTracked(run, reason);
        }
        double distance = Math.sqrt(Math.min(horizontalDistSq(run.destination), horizontalDistSq(dest)));
        double tolerance = driftTolerance(4, distance);
        if (run.destination.distSqr(dest) > tolerance * tolerance) return abortTracked(run, "destination_changed", dest);
        if (++run.ticks > HYBRID_MAX_TICKS) return abortTracked(run, "timeout");
        if (this.sensor.maneuverMustYield(RUN_YIELD_TICKS)) return abortTracked(run, "yield");
        TrackedPlanner.Leg leg = run.legs.get(run.leg);
        Pose p = trackedPose();
        Pose goal = leg.to();
        boolean pivot = leg.direction() == 0;
        double angle = p.turnTo(goal);
        double dx = goal.x() - p.x();
        double dz = goal.z() - p.z();
        double fx = Math.cos(goal.yaw());
        double fz = Math.sin(goal.yaw());
        double remaining = pivot ? Math.abs(angle) * dims().pivotRadius() : (dx * fx + dz * fz) * leg.direction();
        double deviation = pivot ? p.distance(goal) : Math.abs(dx * fz - dz * fx);
        if (deviation > 0.8) return abortTracked(run, "deviation", deviation);
        if (remaining < -0.8) return abortTracked(run, "overshoot", remaining);
        if (remaining < run.best - 0.1) {
            run.best = remaining;
            run.stalled = 0;
        } else if (++run.stalled > HYBRID_STALL_TICKS) return abortTracked(run, "stalled", remaining);
        double speed = this.vehicle.getDeltaMovement().horizontalDistance();
        if (pivot ? Math.abs(angle) < Math.toRadians(2) : remaining < 0.25) {
            if (run.release && !this.sensor.trackedPoseClear(p)) {
                if (remaining <= 0.03) return abortTracked(run, "contact_persisted");
            } else {
                this.input.brake(false, false);
                if (speed > 0.04) return true;
                run.best = Double.POSITIVE_INFINITY;
                run.stalled = 0;
                if (++run.leg < run.legs.size()) return true;
                if (run.release) this.hybridRetryAt = this.unit.level().getGameTime() + 10;
                logTrackedEnd(run, "DONE", "completed", null);
                return false;
            }
        }
        if (!pivot) {
            double lateral = (dz * fx - dx * fz) * leg.direction();
            angle += Math.atan2(lateral, Math.max(3, remaining));
        }
        if (pivot || Math.abs(angle) > Math.toRadians(2)) {
            double step = Math.copySign(Math.min(Math.abs(angle), Math.toRadians(10)), angle);
            Pose next = new Pose(p.x(), p.z(), p.yaw() + step);
            if (!trackedExecutionSweep(run, p, next, "pivot_blocked")) return false;
            if (speed > 0.04) this.input.brake(false, false);
            else this.input.setInputs(false, false, angle < 0, angle > 0);
        } else {
            double travel = Math.min(remaining, 0.8) * leg.direction();
            Pose next = new Pose(p.x() + travel * Math.cos(p.yaw()), p.z() + travel * Math.sin(p.yaw()), p.yaw());
            if (!trackedExecutionSweep(run, p, next, "drive_blocked")) return false;
            double cap = Math.min(0.18, remaining * 0.2);
            if (speed > cap || !underSpeedCap()) this.input.brake(false, false);
            else this.input.setInputs(leg.direction() > 0, leg.direction() < 0, false, false);
        }
        return true;
    }

    private boolean trackedExecutionSweep(TrackedRun run, Pose from, Pose to, String reason) {
        if (run.release) {
            Map<Object, Double> contacts = new HashMap<>();
            if (!this.sensor.trackedPoseClear(from, 0, contacts, null)) return abortTracked(run, "release_hazard");
            if (!contacts.isEmpty()) {
                boolean clear = TrackedPlanner.sweep(from, to, dims().pivotRadius(), 0.1, pose -> {
                    Map<Object, Double> next = new HashMap<>();
                    if (!this.sensor.trackedPoseClear(pose, 0, next, null)
                            || !TrackedClearance.improving(contacts, next)) return false;
                    contacts.clear();
                    contacts.putAll(next);
                    return true;
                });
                return clear || abortTracked(run, "release_blocked");
            }
        }
        if (!SewvDiag.groundPathingVerbose()) {
            if (TrackedPlanner.sweep(from, to, dims().pivotRadius(), this.sensor::trackedPoseClear)) return true;
        } else if (TrackedPlanner.sweep(from, to, dims().pivotRadius(), pose ->
                this.sensor.trackedPoseClear(pose, 0, null, detail -> SewvDiag.pathingEvent(
                        "tracked hybrid BLOCKED vehicle={} phase={} leg={} detail={}",
                        this.vehicle.getId(), reason, run.leg + 1, detail)))) {
            return true;
        }
        return abortTracked(run, reason);
    }

    private void cancelTracked(String reason) {
        if (this.trackedRun == null) return;
        abortTracked(this.trackedRun, reason);
        this.trackedRun = null;
    }

    private boolean abortTracked(TrackedRun run, String reason) {
        return abortTracked(run, reason, null);
    }

    private boolean abortTracked(TrackedRun run, String reason, Object detail) {
        PathingPerf.hybridAborted++;
        logTrackedEnd(run, "ABORT", reason, detail);
        return false;
    }

    private void logTrackedEnd(TrackedRun run, String status, String reason, Object detail) {
        if (!SewvDiag.groundPathingVerbose()) return;
        SewvDiag.pathingEvent("tracked hybrid {} vehicle={} reason={} leg={}/{} ticks={} dest={} pose={} detail={}",
                status, this.vehicle.getId(), reason, Math.min(run.leg + 1, run.legs.size()),
                run.legs.size(), run.ticks, run.destination, trackedPose(), detail);
    }

    private HybridRun hybridRun;
    private BlockPos navDest;
    private boolean noRouteNear;
    private long hybridRetryAt = Long.MIN_VALUE;
    private BlockPos hybridLastGoal;
    private long hybridWaitingSince = Long.MIN_VALUE;

    /** A planned hybrid route being driven: leg cursor, point cursor on the leg, and the stall watch. */
    private static final class HybridRun {
        final List<HybridPlanner.Leg> legs;
        int leg;
        int point;
        int ticks;
        int watchFrom;
        double watchX;
        double watchZ;

        HybridRun(List<HybridPlanner.Leg> legs, double x, double z) {
            this.legs = legs;
            this.watchX = x;
            this.watchZ = z;
        }
    }

    /**
     * The fallback is for wheeled SBW hulls, behind its switch, and (opt-in perf saver) never while the hull sits in
     * the ground LoD ({@link #setFarIdle}): idle, no order, no player near.
     */
    private boolean hybridAllowed() {
        if (this.sbw == null || !this.hull.isWheeled() || !this.sensor.enabled()) return false;
        if (!(this.hull.steeringSpeed() > 0.0)) return false;
        try {
            if (!SewvConfig.WHEELED_HYBRID_PLANNER.get()) return false;
            if (SewvConfig.WHEELED_HYBRID_LOD_GATE.get() && this.farIdle) return false;
        } catch (Throwable unbaked) {
            return false;
        }
        return true;
    }

    /** The real destination when a search can reach it, else the nearer point the caller steers at. */
    private BlockPos hybridGoal(BlockPos near) {
        BlockPos d = this.navDest;
        return d != null && horizontalDistSq(d) <= HYBRID_TRIGGER_RANGE * HYBRID_TRIGGER_RANGE ? d : near;
    }

    /** Search a hybrid route to {@code goal} and start driving it. True when a run started. */
    private boolean tryHybrid(BlockPos goal, String why) {
        if (!hybridAllowed()) return false;
        long now = this.unit.level().getGameTime();
        if (now < this.hybridRetryAt && this.hybridLastGoal != null
                && this.hybridLastGoal.distSqr(goal) <= 16.0) {
            return false;
        }
        if (!PathBudget.tryAcquire(this.unit.level(), this.hybridWaitingSince, this.farIdle)) {
            if (this.hybridWaitingSince == Long.MIN_VALUE) this.hybridWaitingSince = now;
            return false;
        }
        this.hybridWaitingSince = Long.MIN_VALUE;
        this.hybridRetryAt = now + HYBRID_RETRY_TICKS;
        this.hybridLastGoal = goal;
        Vector3f f = this.input.forwardDirection();
        boolean finalGoal = goal.equals(this.navDest);
        double arrive = finalGoal ? Math.max(2.0, VehicleTargeting.arrivalDistance(this.unit, hullWidth())) : 3.0;
        boolean fluid = this.vehicle.isInFluidType() && !this.vehicle.onGround();
        HybridPlanner.Input in = new HybridPlanner.Input(this.vehicle.getX(), this.vehicle.getZ(), f.x, f.z,
                goal.getX() + 0.5, goal.getZ() + 0.5, arrive, WheelTurnModel.rMin(this.hull.steeringSpeed(), fluid));
        long t0 = System.nanoTime();
        HybridPlanner.Result r = HybridPlanner.plan(in, this.sensor::sweepClear, HybridPlanner.Limits.standard());
        PathingPerf.hybridNanos += System.nanoTime() - t0;
        PathingPerf.hybridCalls++;
        SewvDiag.pathingEvent("hybrid {} why={} unit={}#{} vehicle={}#{} pos={} goal={} nodes={} checks={} legs={}",
                r.found() ? "PLAN" : "NONE", why, this.unit.getClass().getSimpleName(), this.unit.getId(),
                this.vehicle.getName().getString(), this.vehicle.getId(), this.vehicle.blockPosition(), goal,
                r.nodes(), r.checks(), r.found() ? r.legs().size() : 0);
        if (!r.found() || r.legs().isEmpty()) return false;
        PathingPerf.hybridFound++;
        this.routeRun = null;
        this.wheelReverseTicks = 0;
        this.wheelReverseTotal = 0;
        this.unstickTicksLeft = 0;
        this.hullFanReverseTicksLeft = 0;
        this.bankLipReverseTicksLeft = 0;
        endWedgeEscape();
        this.hybridRun = new HybridRun(r.legs(), this.vehicle.getX(), this.vehicle.getZ());
        return true;
    }

    /**
     * One tick of a hybrid route: pure pursuit along the current leg, ahead or astern, on the hull's real rudder.
     * Closed-loop, unlike the full-lock maneuvers, because a hybrid route is long enough for an open-loop drift to
     * matter. Astern the rudder target is negated: SBW turns the bow by the sign of engine power, so the same
     * rudder swings the bow the other way when backing. A direction change is braked out by {@link ShiftGuard}.
     */
    private int runHybrid(HybridRun run) {
        if (++run.ticks > HYBRID_MAX_TICKS) return hybridEnd(run, RUN_ABORTED, "timeout");
        if (this.sensor.maneuverMustYield(RUN_YIELD_TICKS)) return hybridEnd(run, RUN_ABORTED, "yield");
        double hx = this.vehicle.getX();
        double hz = this.vehicle.getZ();
        HybridPlanner.Leg leg = run.legs.get(run.leg);
        int n = leg.x().length;
        // Move the cursor on while the next point is nearer, or the current one is in reach.
        while (run.point < n - 1 && (Math.hypot(leg.x()[run.point] - hx, leg.z()[run.point] - hz) < 1.0
                || Math.hypot(leg.x()[run.point + 1] - hx, leg.z()[run.point + 1] - hz)
                        < Math.hypot(leg.x()[run.point] - hx, leg.z()[run.point] - hz))) {
            run.point++;
        }
        if (run.point >= n - 1 && Math.hypot(leg.x()[n - 1] - hx, leg.z()[n - 1] - hz) < HYBRID_LEG_DONE) {
            run.leg++;
            run.point = 0;
            if (run.leg >= run.legs.size()) return hybridEnd(run, RUN_DONE, "done");
            leg = run.legs.get(run.leg);
            n = leg.x().length;
        }
        int a = Math.max(0, run.point - 1);
        if (distToSegment(hx, hz, leg.x()[a], leg.z()[a], leg.x()[run.point], leg.z()[run.point]) > HYBRID_MAX_DEVIATION) {
            return hybridEnd(run, RUN_ABORTED, "deviation");
        }
        if (run.ticks - run.watchFrom >= HYBRID_STALL_TICKS) {
            boolean stalled = Math.hypot(hx - run.watchX, hz - run.watchZ) < HYBRID_STALL_MOVE;
            run.watchFrom = run.ticks;
            run.watchX = hx;
            run.watchZ = hz;
            if (stalled) return hybridEnd(run, RUN_ABORTED, "stalled");
        }

        double speed = this.vehicle.getDeltaMovement().horizontalDistance();
        double ld = Mth.clamp(2.0 + 6.0 * speed, 2.5, 6.0);
        double[] p = PursuitPoint.at(leg.x(), leg.z(), run.point, n, hx, hz, ld);
        Vector3f f = this.input.forwardDirection().normalize();
        boolean astern = leg.dir() < 0;
        Vector3f travel = astern ? new Vector3f(-f.x, 0.0F, -f.z) : f;
        Vec3 to = new Vec3(p[0] - hx, 0.0, p[1] - hz);
        double dist = to.length();
        double beta = dist > 1.0E-6 ? VehicleTargeting.signedAngleTo(travel, to.normalize()) : 0.0;
        boolean fluid = this.vehicle.isInFluidType() && !this.vehicle.onGround();
        double rudder = WheelTurnModel.rudderFor(2.0 * Math.sin(beta) / Math.max(dist, 1.5), fluid);
        if (astern) rudder = -rudder;
        int key = WheelTurnModel.chooseKey(this.sbw.getRudderRot(), this.sbw.getDeltaRot(), this.sbw.getHoldTick(),
                rudder, this.hull.steeringSpeed(), speed);
        boolean left = key == WheelTurnModel.KEY_LEFT;
        boolean right = key == WheelTurnModel.KEY_RIGHT;
        double cap = Math.min(HYBRID_SPEED, WheelTurnModel.turnSpeed(rudder));
        if (speed > TURN_OVERSPEED * cap) {
            this.input.brake(left, right);
            return RUN_ACTIVE;
        }
        boolean throttle = speed < cap;
        this.input.setInputs(throttle && !astern, throttle && astern, left, right);
        return RUN_ACTIVE;
    }

    private int hybridEnd(HybridRun run, int status, String why) {
        if (status == RUN_ABORTED) PathingPerf.hybridAborted++;
        SewvDiag.pathingEvent("hybrid END {} unit={}#{} vehicle={}#{} leg={}/{} ticks={} pos={}", why,
                this.unit.getClass().getSimpleName(), this.unit.getId(), this.vehicle.getName().getString(),
                this.vehicle.getId(), run.leg, run.legs.size(), run.ticks, this.vehicle.blockPosition());
        return status;
    }

    private static double distToSegment(double px, double pz, double ax, double az, double bx, double bz) {
        double lx = bx - ax;
        double lz = bz - az;
        double len2 = lx * lx + lz * lz;
        double t = len2 < 1.0E-9 ? 0.0 : Mth.clamp(((px - ax) * lx + (pz - az) * lz) / len2, 0.0, 1.0);
        return Math.hypot(px - (ax + lx * t), pz - (az + lz * t));
    }

    // ------------------------------------------------------------------ wheeled helm

    private final WheeledHelm helm = new WheeledHelm();
    /** Wheeled pursuit: the smoothed path point {@link #lookAheadSteer} found this tick, or null. */
    private Vec3 pursuitPoint;

    /** The helm governs wheeled SBW hulls; everything else reverses as it always did. */
    private boolean helmApplies() {
        return this.sbw != null && this.hull.isWheeled();
    }

    /** The reverse episode running this tick, read off the writers' own countdowns. */
    private WheeledHelm.Kind runningEpisode() {
        if (this.hybridRun != null) return WheeledHelm.Kind.HYBRID;
        if (this.bankLipReverseTicksLeft > 0) return WheeledHelm.Kind.BANK_LIP;
        if (this.unstickTicksLeft > 0) return WheeledHelm.Kind.UNSTICK;
        if (this.hullFanReverseTicksLeft > 0) return WheeledHelm.Kind.FAN_REVERSE;
        if (this.routeRun != null) return WheeledHelm.Kind.PLAN;
        if (this.wheelReverseTicks > 0) return WheeledHelm.Kind.BACK_AND_FILL;
        return null;
    }

    /**
     * May a reverse episode start? Out of budget the route is dropped and the scrape-out window opened
     * instead of yet another reverse.
     */
    private boolean helmGrant(WheeledHelm.Kind kind) {
        if (!helmApplies()) return true;
        long now = this.unit.level().getGameTime();
        WheeledHelm.Verdict verdict = this.helm.request(kind, now);
        if (verdict == WheeledHelm.Verdict.GRANT) {
            PathingPerf.helmGranted++;
            SewvDiag.pathingEvent("helm GRANT {} unit={}#{} vehicle={}#{} left={} pos={}", kind,
                    this.unit.getClass().getSimpleName(), this.unit.getId(),
                    this.vehicle.getName().getString(), this.vehicle.getId(), this.helm.left(),
                    this.vehicle.blockPosition());
            return true;
        }
        if (verdict == WheeledHelm.Verdict.REFUSE) {
            PathingPerf.helmRefused++;
            return false;
        }
        PathingPerf.helmExhausted++;
        if (this.navDest != null && tryHybrid(hybridGoal(this.navDest), "exhausted")) return false;
        if (!this.wedge.active()) {
            SewvDiag.pathingEvent("helm EXHAUSTED {} unit={}#{} vehicle={}#{} pos={}: drop route, scrape out", kind,
                    this.unit.getClass().getSimpleName(), this.unit.getId(),
                    this.vehicle.getName().getString(), this.vehicle.getId(), this.vehicle.blockPosition());
            this.wedge.open(now, this.vehicle.getX(), this.vehicle.getZ());
            this.sensor.setLegacyWalls(true);
            this.currentPath = null;
        }
        return false;
    }

    // ------------------------------------------------------------------ reverse gear support

    /** Blocks still to drive: the rest of the route from the next node, or straight-line when there is none. */
    double remainingPathLength(BlockPos goal) {
        Path p = this.currentPath;
        if (p == null || p.isDone()) return Math.sqrt(horizontalDistSq(goal));
        double total = 0.0;
        double px = this.vehicle.getX();
        double pz = this.vehicle.getZ();
        for (int i = p.getNextNodeIndex(); i < p.getNodeCount(); i++) {
            var n = p.getNode(i);
            double nx = n.x + 0.5;
            double nz = n.z + 0.5;
            total += Math.sqrt((nx - px) * (nx - px) + (nz - pz) * (nz - pz));
            px = nx;
            pz = nz;
        }
        return total;
    }

    /**
     * A wheeled SBW hull rolling ahead onto a clear steer point: pure pursuit for the curvature, the key that
     * brings the hull's own rudder onto it ({@link WheelTurnModel#chooseKey}), and a speed the bend allows.
     * The bang-bang it replaces held a full key outside a deadband while SBW's rudder was still building:
     * in the self-check model it ran 2.9 blocks wide on a right-angle corner (1.5 now) and settled half a
     * block off a straight line.
     */
    private void pursue(double angle, double dist) {
        VehicleEntity v = this.sbw;
        double kappa = 2.0 * Math.sin(angle) / Math.max(dist, 3.0);
        boolean fluid = v.isInFluidType() && !v.onGround();
        double rudder = WheelTurnModel.rudderFor(kappa, fluid);
        double speed = v.getDeltaMovement().horizontalDistance();
        int key = WheelTurnModel.chooseKey(v.getRudderRot(), v.getDeltaRot(), v.getHoldTick(), rudder,
                this.hull.steeringSpeed(), speed);
        boolean left = key == WheelTurnModel.KEY_LEFT;
        boolean right = key == WheelTurnModel.KEY_RIGHT;
        double turnCap = WheelTurnModel.turnSpeed(rudder);
        if (speed > TURN_OVERSPEED * turnCap) {
            this.input.brake(left, right);
            return;
        }
        this.input.setInputs(underSpeedCap() && speed < turnCap, false, left, right);
    }

    /** Pulse throttle on wheeled turns — same duty idea as {@link DriveShipGoal}, ground-side. */
    private boolean wheelThrottleTick(double angle) {
        int duty = angle >= WHEEL_HARD_TURN_RAD ? WHEEL_HARD_TURN_DUTY : WHEEL_TURN_DUTY;
        return this.wheelThrottlePhase++ % duty == 0;
    }

    /** Arm a back-and-fill episode, if the helm allows one. True when one is running. */
    private boolean beginWheelReverse(double angle) {
        if (this.wheelReverseTicks <= 0) {
            if (!helmGrant(WheeledHelm.Kind.BACK_AND_FILL)) return false;
            this.wheelReverseTicks = WHEEL_REVERSE_TICKS;
            this.wheelReverseSwingLeft = angle > 0;
            if (SewvDiag.groundPathingVerbose()) {
                SewvDiag.pathing("wheel reverse START unit={}#{} vehicle={}#{} angleDeg={} swingLeft={}",
                        this.unit.getClass().getSimpleName(), this.unit.getId(),
                        this.vehicle.getName().getString(), this.vehicle.getId(),
                        Math.toDegrees(angle), this.wheelReverseSwingLeft);
            }
        }
        return true;
    }

    /**
     * Astern with the rudder over: swings the bow onto a bearing a wheeled hull cannot reach by
     * rolling forward. Steering sense inverts while reversing (SBW flips yaw with power sign),
     * same as {@link DriveShipGoal}'s back-and-fill.
     */
    private void backAndFillWheeled(BlockPos dest) {
        // Abort if the stern fouls mid-episode (ORCA / terrain) — same gate as arming.
        if (!sternClear()) {
            this.wheelReverseTicks = 0;
            this.wheelReverseTotal = 0;
            stop();
            return;
        }

        this.wheelReverseTicks--;
        this.wheelReverseTotal++;
        // Inverted while reversing.
        this.input.setInputs(false, true, !this.wheelReverseSwingLeft, this.wheelReverseSwingLeft);

        if (this.wheelReverseTicks > 0) return;

        if (this.wheelReverseTotal >= WHEEL_REVERSE_MAX_TICKS) {
            if (SewvDiag.groundPathingVerbose()) {
                SewvDiag.pathing("wheel reverse MAX unit={}#{} vehicle={}#{} total={}: abort",
                        this.unit.getClass().getSimpleName(), this.unit.getId(),
                        this.vehicle.getName().getString(), this.vehicle.getId(),
                        this.wheelReverseTotal);
            }
            this.wheelReverseTicks = 0;
            this.wheelReverseTotal = 0;
            this.currentPath = null;
            this.pathRecalcCooldown = 0;
            return;
        }

        Vec3 desired = new Vec3(
                dest.getX() + 0.5 - this.vehicle.getX(), 0.0,
                dest.getZ() + 0.5 - this.vehicle.getZ());
        if (desired.lengthSqr() < 1.0E-6) {
            this.wheelReverseTicks = 0;
            this.wheelReverseTotal = 0;
            return;
        }
        desired = desired.normalize();
        Vector3f forward = this.input.forwardDirection().normalize();
        boolean lined = Math.abs(VehicleTargeting.signedAngleTo(forward, desired))
                < LEGACY_BACK_AND_FILL_LINED_RAD;
        boolean clear = !this.sensor.enabled()
                || this.sensor.headingClear(desired, this.sensor.lookahead());
        if (lined && clear) {
            if (SewvDiag.groundPathingVerbose()) {
                SewvDiag.pathing("wheel reverse END unit={}#{} vehicle={}#{} total={}",
                        this.unit.getClass().getSimpleName(), this.unit.getId(),
                        this.vehicle.getName().getString(), this.vehicle.getId(),
                        this.wheelReverseTotal);
            }
            this.wheelReverseTicks = 0;
            this.wheelReverseTotal = 0;
        } else {
            this.wheelReverseTicks = WHEEL_REVERSE_TICKS;
        }
    }

    /** Bearing behind the beam, the pre-planner way: wheeled three-point when the stern is clear,
     * tracked pivot (opening range asks ~180° behind, and forcing reverse there made every tank
     * reverse into the ally on its stern at once). Unchanged; now the fallback. */
    private void legacyBehindBeam(Vector3f forward, Vec3 steer, double angle, BlockPos targetPos, boolean avoidance) {
        if (this.hull.isWheeled()) {
            Vec3 stern = new Vec3(-forward.x, 0, -forward.z);
            if ((!avoidance || this.sensor.headingClear(stern, this.sensor.lookahead()))
                    && beginWheelReverse(angle)) {
                backAndFillWheeled(targetPos);
                return;
            }
            stop();
            return;
        }
        faceHeading(steer);
    }

    // ------------------------------------------------------------------ planned maneuvers

    private static final int RUN_ACTIVE = 0;
    private static final int RUN_DONE = 1;
    private static final int RUN_ABORTED = 2;
    /** Live contact probe while executing: the planner already cleared the swept arcs, so this
     * only has to catch what moved into them, or a hull off the planning speed band. A full
     * lookahead straight ahead would abort every forward leg of a turn made next to a wall. */
    private static final double RUN_CONTACT_PROBE = 2.0;
    private static final int RUN_TIGHT_RECHECK_TICKS = 10;
    /** A running maneuver yields to a peer it would touch within this many ticks (see VehicleOrca#yieldsTo). */
    static final double RUN_YIELD_TICKS = 20.0;
    /**
     * Segment contact watch: after {@link #SEG_WATCH_GRACE} ticks into a segment (presteer, the brake before a
     * shift and the rudder swing all fit inside), a window of {@link #SEG_WATCH_TICKS} that gains under
     * {@link #SEG_WATCH_YAW_RAD} and moves under {@link #SEG_WATCH_MOVE} blocks means the hull is pressed on
     * something. The segment ends there and the next, which runs the other way, takes over; before this a
     * stalled segment sat out the whole plan's tick cap.
     */
    private static final int SEG_WATCH_GRACE = 20;
    private static final int SEG_WATCH_TICKS = 20;
    private static final double SEG_WATCH_YAW_RAD = Math.toRadians(2.0);
    private static final double SEG_WATCH_MOVE = 0.3;

    /** One planned maneuver being driven: segment cursor plus the measured net yaw of the segment. */
    private static final class ManeuverRun {
        final Maneuver maneuver;
        int seg;
        double progress;
        float lastYaw;
        int ticks;
        /** Tight plans: the segment whose standing steer is done, and ticks of it left. */
        int presteerSeg = -1;
        int presteerLeft;
        /** Tight plans: the plan's own swept samples ({@code worldSamples}), re-swept while it runs. */
        final double[][][] samples;
        /** Contact watch: the segment and window being judged, and where the window started. */
        int watchSeg = -1;
        int watchFrom;
        double watchProgress;
        double watchX;
        double watchZ;

        ManeuverRun(Maneuver maneuver, float yaw, ManeuverPlanner.Input in) {
            this.maneuver = maneuver;
            this.lastYaw = yaw;
            this.samples = maneuver.tight() ? ManeuverPlanner.worldSamples(in, maneuver) : null;
        }
    }

    /**
     * Drive one tick of a planned maneuver. A segment ends on the MEASURED yaw change, not on the
     * model's tick count. Astern a left bow swing is the right key (SBW flips yaw sense with power
     * sign), mirrored exactly like {@link #backAndFillWheeled}.
     */
    private int runManeuver(ManeuverRun run) {
        Maneuver m = run.maneuver;
        int segs = m.dirs().length;
        if (++run.ticks > Math.max(ManeuverPlanner.MAX_MANEUVER_TICKS, 1.5 * m.ticks())) {
            if (SewvDiag.groundPathingVerbose()) {
                SewvDiag.pathing("multipoint MAX unit={}#{} vehicle={}#{} seg={}: abort",
                        this.unit.getClass().getSimpleName(), this.unit.getId(),
                        this.vehicle.getName().getString(), this.vehicle.getId(), run.seg);
            }
            return RUN_ABORTED;
        }
        float yaw = this.vehicle.getYRot();
        double dyaw = Mth.wrapDegrees(yaw - run.lastYaw);
        run.lastYaw = yaw;
        // SBW yaw grows turning RIGHT; progress counts in this segment's bow-swing direction
        run.progress += Math.toRadians(-dyaw) * (m.left()[run.seg] ? 1.0 : -1.0);
        while (run.seg < segs && run.progress >= m.sweep()[run.seg]) {
            double over = run.progress - m.sweep()[run.seg];
            boolean wasLeft = m.left()[run.seg];
            run.seg++;
            if (run.seg < segs) run.progress = m.left()[run.seg] == wasLeft ? over : -over;
        }
        if (run.seg >= segs) return RUN_DONE;
        if (segmentInContact(run)) {
            PathingPerf.segmentContacts++;
            if (SewvDiag.groundPathingVerbose()) {
                SewvDiag.pathing("multipoint CONTACT unit={}#{} vehicle={}#{} seg={}: next segment",
                        this.unit.getClass().getSimpleName(), this.unit.getId(),
                        this.vehicle.getName().getString(), this.vehicle.getId(), run.seg);
            }
            run.seg++;
            run.progress = 0.0;
            if (run.seg >= segs) return RUN_DONE;
        }

        boolean reverse = m.dirs()[run.seg] < 0;
        if (this.sensor.enabled()) {
            Vector3f fwd = this.input.forwardDirection().normalize();
            Vec3 travel = reverse ? new Vec3(-fwd.x, 0, -fwd.z) : new Vec3(fwd.x, 0, fwd.z);
            // A k-point arc veers off an obstacle a block ahead, so a straight probe would always abort it. Its arcs
            // were swept against the real hull and terrain does not move: re-sweep the plan's own samples for what
            // can, an ally walking into them.
            boolean blocked = m.tight()
                    ? run.samples != null && run.ticks % RUN_TIGHT_RECHECK_TICKS == 0 && !tightSegmentClear(run)
                    : !this.sensor.headingClear(travel.normalize(), RUN_CONTACT_PROBE);
            if (blocked) {
                if (SewvDiag.groundPathingVerbose()) {
                    SewvDiag.pathing("multipoint BLOCKED unit={}#{} vehicle={}#{} seg={} reverse={}: abort",
                            this.unit.getClass().getSimpleName(), this.unit.getId(),
                            this.vehicle.getName().getString(), this.vehicle.getId(), run.seg, reverse);
                }
                return RUN_ABORTED;
            }
            // The keys are pressed directly here, past the whisker fan, so ORCA's spacing never
            // applies while a plan runs; give way when a peer is about to meet us. The abort's
            // cooldown hands steering back to the fan, which does keep the soft distance.
            if (this.sensor.maneuverMustYield(RUN_YIELD_TICKS)) {
                if (SewvDiag.groundPathingVerbose()) {
                    SewvDiag.pathing("multipoint YIELD unit={}#{} vehicle={}#{} seg={} reverse={}: abort",
                            this.unit.getClass().getSimpleName(), this.unit.getId(),
                            this.vehicle.getName().getString(), this.vehicle.getId(), run.seg, reverse);
                }
                return RUN_ABORTED;
            }
        }
        boolean keyLeft = m.left()[run.seg] != reverse;
        if (m.tight() && run.presteerSeg != run.seg) {
            // Dry steer: hold the key with no throttle until the rudder sits at full lock, as the plan modelled.
            if (run.presteerLeft <= 0) run.presteerLeft = KPointPlanner.PRESTEER_TICKS;
            if (--run.presteerLeft <= 0) run.presteerSeg = run.seg;
            this.input.setInputs(false, false, keyLeft, !keyLeft);
            return RUN_ACTIVE;
        }
        this.input.setInputs(!reverse, reverse, keyLeft, !keyLeft);
        return RUN_ACTIVE;
    }

    /** One tick of the contact watch for the running segment; true when it has stalled on something. */
    private boolean segmentInContact(ManeuverRun run) {
        if (run.watchSeg != run.seg) {
            run.watchSeg = run.seg;
            run.watchFrom = run.ticks + SEG_WATCH_GRACE;
            return false;
        }
        if (run.ticks < run.watchFrom) return false;
        if (run.ticks == run.watchFrom) {
            run.watchProgress = run.progress;
            run.watchX = this.vehicle.getX();
            run.watchZ = this.vehicle.getZ();
            return false;
        }
        if (run.ticks < run.watchFrom + SEG_WATCH_TICKS) return false;
        double dx = this.vehicle.getX() - run.watchX;
        double dz = this.vehicle.getZ() - run.watchZ;
        boolean stalled = run.progress - run.watchProgress < SEG_WATCH_YAW_RAD
                && dx * dx + dz * dz < SEG_WATCH_MOVE * SEG_WATCH_MOVE;
        run.watchFrom = run.ticks;
        run.watchProgress = run.progress;
        run.watchX = this.vehicle.getX();
        run.watchZ = this.vehicle.getZ();
        return stalled;
    }

    /** The current segment of a tight plan, at every sample speed, still sweeps clear. */
    private boolean tightSegmentClear(ManeuverRun run) {
        int segs = run.maneuver.dirs().length;
        boolean reverse = run.maneuver.dirs()[run.seg] < 0;
        for (int i = run.seg; i < run.samples.length; i += segs) {
            double[][] w = run.samples[i];
            if (w[0].length > 0 && !this.sensor.sweepClear(w[0], w[1], w[2], w[3], reverse)) return false;
        }
        return true;
    }

    /** Planner input from the live hull. {@code ta/tl} local (forward / LEFT); {@code phi} NaN = none. */
    private ManeuverPlanner.Input maneuverInput(Vector3f forward, double ta, double tl, double phi,
                                                double arriveRadius, boolean finalPoint, boolean tracked,
                                                double straightThreshold) {
        double fx = forward.x;
        double fz = forward.z;
        double n = Math.sqrt(fx * fx + fz * fz);
        if (n > 1.0E-6) {
            fx /= n;
            fz /= n;
        }
        double s = this.hull.steeringSpeed();
        boolean fluid = this.vehicle.isInFluidType() && !this.vehicle.onGround();
        double speed = this.vehicle.getDeltaMovement().horizontalDistance();
        double planSpeed = Math.max(ManeuverPlanner.PLAN_SPEED_MIN, Math.min(ManeuverPlanner.PLAN_SPEED_MAX, speed));
        return new ManeuverPlanner.Input(this.vehicle.getX(), this.vehicle.getZ(), fx, fz, ta, tl, phi,
                arriveRadius, WheelTurnModel.rMin(s, fluid), s, fluid, planSpeed, tracked, straightThreshold,
                finalPoint, this.aligning, (this.unit.getId() & 1) == 0);
    }

    double horizontalDistSq(BlockPos p) {
        double dx = p.getX() - this.vehicle.getX();
        double dz = p.getZ() - this.vehicle.getZ();
        return dx * dx + dz * dz;
    }

    private boolean sternClearOrNoSensor(Vector3f forward) {
        return !this.sensor.enabled()
                || this.sensor.headingClear(new Vec3(-forward.x, 0, -forward.z), this.sensor.lookahead());
    }

    /** A plan is one {@link PathBudget} slot, with its own starvation clock, so it can never starve
     * the pathfinder it is usually called to rescue. */
    private boolean acquirePlanSlot() {
        if (this.maneuverCooldown > 0) return false;
        if (!PathBudget.tryAcquire(this.unit.level(), this.maneuverWaitingSince, this.farIdle)) {
            if (this.maneuverWaitingSince == Long.MIN_VALUE) this.maneuverWaitingSince = this.unit.level().getGameTime();
            return false;
        }
        this.maneuverWaitingSince = Long.MIN_VALUE;
        return true;
    }

    private Maneuver runPlanner(ManeuverPlanner.Input in, String why) {
        SweepCheck check = this.sensor.enabled() ? this.sensor::sweepClear : (x, z, hx, hz, reverse) -> true;
        long t0 = System.nanoTime();
        Maneuver m = ManeuverPlanner.planMultiPoint(in, check);
        PathingPerf.maneuverNanos += System.nanoTime() - t0;
        PathingPerf.maneuverCalls++;
        if (m == null && this.hull.isWheeled()) m = planKPoint(in, check);
        if (m == null) this.maneuverCooldown = pathFailCooldown();
        if (SewvDiag.groundPathingVerbose()) {
            SewvDiag.pathing("multipoint {} unit={}#{} vehicle={}#{} why={} pos={} target=({},{}) phi={} rMin={} -> {}",
                    m == null ? "NONE" : "PLAN",
                    this.unit.getClass().getSimpleName(), this.unit.getId(),
                    this.vehicle.getName().getString(), this.vehicle.getId(), why,
                    this.vehicle.blockPosition(), in.ta(), in.tl(), in.phi(), in.rMin(), m);
        }
        return m;
    }

    /**
     * The three-point search found nothing: a wheeled hull wedged by its turning circle gets a k-point turn of short
     * arcs ({@link KPointPlanner}). Same plan slot, so {@code PathBudget} and the fail cooldown bound it.
     */
    private Maneuver planKPoint(ManeuverPlanner.Input in, SweepCheck check) {
        long t0 = System.nanoTime();
        KPointPlanner.Result r = KPointPlanner.plan(in, check,
                KPointPlanner.Limits.forHull(dims().halfLength()));
        PathingPerf.kpointNanos += System.nanoTime() - t0;
        PathingPerf.kpointCalls++;
        if (SewvDiag.groundPathingVerbose()) {
            SewvDiag.pathing("kpoint {} unit={}#{} vehicle={}#{} pos={} nodes={} checks={} -> {}",
                    r.maneuver() == null ? "NONE" : "PLAN",
                    this.unit.getClass().getSimpleName(), this.unit.getId(),
                    this.vehicle.getName().getString(), this.vehicle.getId(),
                    this.vehicle.blockPosition(), r.nodes(), r.checks(), r.maneuver());
        }
        return r.maneuver();
    }

    /** Plan a route multi-point turn toward the real target and start it. True when inputs are set. */
    private boolean tryRoutePlan(Vector3f forward, BlockPos targetPos, double distanceSq) {
        if (!helmGrant(WheeledHelm.Kind.PLAN)) return false;
        if (!acquirePlanSlot()) {
            this.helm.refund(WheeledHelm.Kind.PLAN);
            return false;
        }
        double dx = targetPos.getX() - this.vehicle.getX();
        double dz = targetPos.getZ() - this.vehicle.getZ();
        double n = Math.sqrt(forward.x * forward.x + forward.z * forward.z);
        double fx = n > 1.0E-6 ? forward.x / n : forward.x;
        double fz = n > 1.0E-6 ? forward.z / n : forward.z;
        ManeuverPlanner.Input in = maneuverInput(forward, dx * fx + dz * fz, dx * fz - dz * fx, Double.NaN,
                -1.0, true, false, getRotationStopAngle(distanceSq));
        Maneuver m = runPlanner(in, "route");
        if (m == null) {
            this.helm.refund(WheeledHelm.Kind.PLAN);
            if (tryHybrid(hybridGoal(targetPos), "no_turn")) {
                stop();
                return true;
            }
            return false;
        }
        this.wheelReverseTicks = 0;
        this.wheelReverseTotal = 0;
        this.routeRun = new ManeuverRun(m, this.vehicle.getYRot(), in);
        int status = runManeuver(this.routeRun);
        if (status != RUN_ACTIVE) {
            this.routeRun = null;
            if (status == RUN_ABORTED) this.maneuverCooldown = pathFailCooldown();
            stop();
        }
        return true;
    }

    /**
     * Arrived at the destination: hold, or come onto {@code facing} first. Tracked hulls pivot
     * (bands 8/8 — exactly the old faceHeading deadband); wheeled hulls run a bounded shuffle (at
     * most 2 plans, {@link ManeuverPlanner#MAX_MANEUVER_TICKS} ticks per arrival, enter at 15,
     * stay above 8), then accept what they have. A hull that is neither parks as it arrived.
     * {@code facing} null = no heading to hold, which is a plain stop.
     */
    public void holdStation(Vec3 facing) {
        this.hybridRun = null;
        cancelTracked("arrival_hold");
        if (repairLocked()) { stop(); return; }
        if (this.arrivalRun != null) {
            tickArrivalRun();
            return;
        }
        boolean tracked = this.hull.isTracked();
        if (!tracked && !this.hull.isWheeled()) { stop(); return; }
        Vector3f forward = this.input.forwardDirection().normalize();
        double phi = facing == null || facing.horizontalDistanceSqr() < 1.0E-8
                ? Double.NaN
                : VehicleTargeting.signedAngleTo(forward, facing);
        ManeuverPlanner.Input in = maneuverInput(forward, 0.0, 0.0, phi,
                VehicleTargeting.arrivalDistance(this.unit, hullWidth()), true, tracked, 0.0);
        ManeuverPlanner.Decision decision = ManeuverPlanner.classify(in);
        boolean nowAligning = decision.state() == ManeuverPlanner.State.ALIGN;
        if (nowAligning != this.aligning && SewvDiag.groundPathingVerbose()) {
            SewvDiag.pathing("arrival {} unit={}#{} vehicle={}#{} phiDeg={} tracked={}",
                    nowAligning ? "ALIGN" : "HOLD",
                    this.unit.getClass().getSimpleName(), this.unit.getId(),
                    this.vehicle.getName().getString(), this.vehicle.getId(),
                    Math.toDegrees(phi), tracked);
        }
        this.aligning = nowAligning;
        if (!nowAligning) { stop(); return; }
        if (tracked) { faceHeading(facing); return; }
        if (!decision.plan() || this.arrivalPlans >= 2
                || this.arrivalTicks >= ManeuverPlanner.MAX_MANEUVER_TICKS || !acquirePlanSlot()) {
            stop();
            return;
        }
        this.arrivalPlans++;
        Maneuver m = runPlanner(in, "shuffle");
        if (m == null) { stop(); return; }
        this.arrivalRun = new ManeuverRun(m, this.vehicle.getYRot(), in);
        tickArrivalRun();
    }

    private void tickArrivalRun() {
        this.arrivalTicks++;
        int status = runManeuver(this.arrivalRun);
        if (status == RUN_ACTIVE) return;
        this.arrivalRun = null;
        if (status == RUN_ABORTED) this.maneuverCooldown = pathFailCooldown();
        stop();
    }

    /**
     * Ring hysteresis for the arrival state, at the top of {@link #navigateTo}. The goal only
     * calls navigateTo outside the arrival ring; a shuffle legitimately backs the hull out of it,
     * so up to {@link ManeuverPlanner#SHUFFLE_BOUND} x the radius the arrival state is kept and a
     * running shuffle keeps driving. Past that the hull has really left. True when this tick's
     * inputs were set here.
     */
    private boolean tickArrivalHysteresis(BlockPos dest) {
        if (this.arrivalRun == null && !this.aligning && this.arrivalPlans == 0 && this.arrivalTicks == 0) {
            return false;
        }
        double bound = ManeuverPlanner.SHUFFLE_BOUND * VehicleTargeting.arrivalDistance(this.unit, hullWidth());
        double dx = dest.getX() + 0.5 - this.vehicle.getX();
        double dz = dest.getZ() + 0.5 - this.vehicle.getZ();
        if (dx * dx + dz * dz > bound * bound) {
            resetArrival();
            return false;
        }
        if (this.arrivalRun == null) return false;
        tickArrivalRun();
        return true;
    }

    private void resetArrival() {
        this.aligning = false;
        this.arrivalRun = null;
        this.arrivalPlans = 0;
        this.arrivalTicks = 0;
    }

    /**
     * Count sustained full-fan blocks while the center column is a dry bank-lip hazard. Returns
     * true if reverse recovery has been armed this tick (caller must not also stop-and-reprobe).
     */
    private boolean noteBankLipFanBlocked(Vec3 desired) {
        if (!this.sensor.isDryBankLipHazard()) {
            this.bankLipFanBlockedTicks = 0;
            this.lastBankLipPos = null;
            return false;
        }
        Vec3 pos = this.vehicle.position();
        boolean moved = this.lastBankLipPos != null
                && pos.distanceToSqr(this.lastBankLipPos) > STUCK_MOVE_EPSILON_SQ;
        if (moved) {
            this.bankLipFanBlockedTicks = 0;
            this.lastBankLipPos = pos;
            return false;
        }
        if (this.lastBankLipPos == null) this.lastBankLipPos = pos;
        this.bankLipFanBlockedTicks++;
        if (this.bankLipFanBlockedTicks < BANK_LIP_BLOCK_TICKS) return false;
        if (!helmGrant(WheeledHelm.Kind.BANK_LIP)) {
            this.bankLipFanBlockedTicks = 0;
            return false;
        }

        this.bankLipReverseAway = desired;
        this.bankLipReverseTicksLeft = BANK_LIP_REVERSE_DURATION;
        this.bankLipFanBlockedTicks = 0;
        this.reverseFaceTurn = 0;
        if (this.vehicle.isInWater()) {
            if (this.sbw != null) TowRecoverySupport.onBankLipStuck(this.sbw);
        }
        SewvDiag.waterEvent(
                "bankLip reverse START unit={}#{} vehicle={}#{} pos={} inWater={} desired={} "
                        + "threshold={} duration={}: dry bank lip, full fan blocked, no progress",
                this.unit.getClass().getSimpleName(), this.unit.getId(),
                this.vehicle.getName().getString(), this.vehicle.getId(),
                this.vehicle.blockPosition(), this.vehicle.isInWater(), desired,
                BANK_LIP_BLOCK_TICKS, BANK_LIP_REVERSE_DURATION);
        driveFaceAndReverse(this.bankLipReverseAway);
        return true;
    }

    /**
     * Probe {@code -desired}, then ±25°, for a heading actually clear to reverse into — never
     * blind-reverse into a second hazard. First clear wins; arms the shared hull-fan reverse
     * countdown checked at the top of {@link #navigateTo}. Called directly, immediately, from
     * {@link #driveGroundVehicle} the instant the fan is fully blocked, whatever the reason
     * (terrain, another vehicle, an on-foot ally in the way) — see the doc on
     * {@link #HULL_FAN_REVERSE_DURATION} for why there is no threshold or pivot fallback anymore.
     *
     * @param trigger which caller armed this, for the log line only
     * @return true when reverse was armed this tick (inputs already set); false when retreat was
     *         skipped (logs {@code SKIP allRetreatBlocked}) so the caller can stop and re-probe
     */
    private boolean armFanReverse(Vec3 desired, String trigger) {
        Vec3 retreatBase = desired.scale(-1.0);
        if (retreatBase.lengthSqr() < 1.0E-8) {
            Vector3f forward = this.input.forwardDirection().normalize();
            retreatBase = new Vec3(-forward.x, 0, -forward.z);
        } else {
            retreatBase = retreatBase.normalize();
        }

        double look = this.sensor.lookahead();
        Vec3 chosenRetreat = null;
        for (double offDeg : HULL_FAN_RETREAT_OFFSETS_DEG) {
            Vec3 candidate = offDeg == 0.0
                    ? retreatBase
                    : VehicleTargeting.rotateY(retreatBase, Math.toRadians(offDeg));
            if (this.sensor.headingClear(candidate, look)) {
                chosenRetreat = candidate;
                break;
            }
        }

        if (chosenRetreat == null) {
            SewvDiag.pathingEvent(
                    "hullFan reverse SKIP allRetreatBlocked unit={}#{} vehicle={}#{} pos={} "
                            + "desired={} reasons=[{}] trigger={} "
                            + "probed=-desired,+25,-25: holding, no blind reverse",
                    this.unit.getClass().getSimpleName(), this.unit.getId(),
                    this.vehicle.getName().getString(), this.vehicle.getId(),
                    this.vehicle.blockPosition(), desired, this.sensor.lastFanReasons(), trigger);
            return false;
        }

        if (!helmGrant(WheeledHelm.Kind.FAN_REVERSE)) return false;
        // Face opposite the cleared retreat so reverse translation follows that bearing
        // (straight -desired when that probe won; a ±25° diagonal otherwise).
        this.hullFanFaceDesired = chosenRetreat.scale(-1.0).normalize();
        this.hullFanReverseTicksLeft = HULL_FAN_REVERSE_DURATION;
        this.reverseFaceTurn = 0;
        SewvDiag.pathingEvent(
                "hullFan reverse START unit={}#{} vehicle={}#{} pos={} desired={} retreat={} face={} "
                        + "reasons=[{}] trigger={} "
                        + "duration={}: face opposite retreat, reverse along cleared bearing",
                this.unit.getClass().getSimpleName(), this.unit.getId(),
                this.vehicle.getName().getString(), this.vehicle.getId(),
                this.vehicle.blockPosition(), desired, chosenRetreat, this.hullFanFaceDesired,
                this.sensor.lastFanReasons(), trigger,
                HULL_FAN_REVERSE_DURATION);
        driveFaceAndReverse(this.hullFanFaceDesired);
        return true;
    }

    /** True when reverse translation is safe (or the sensor is off). */
    private boolean sternClear() {
        if (!this.sensor.enabled()) return true;
        Vector3f fwd = this.input.forwardDirection().normalize();
        return this.sensor.headingClear(new Vec3(-fwd.x, 0, -fwd.z), this.sensor.lookahead());
    }

    /**
     * Turn to face {@code face} while backing up. Hysteresis on the facing turn stops a hull
     * that can't back away cleanly (colliding with terrain while reversing) from flip-flopping
     * left/right every tick while {@code setBackInputDown} stays held — visibly "wiggling while
     * going backwards". {@link #reverseFaceTurn} is reset wherever a reverse is freshly armed
     * (bank-lip, hull-fan), so each episode starts undecided.
     */
    private void driveFaceAndReverse(Vec3 face) {
        Vec3 away = face;
        if (away == null || away.lengthSqr() < 1.0E-8) {
            Vector3f forward = this.input.forwardDirection().normalize();
            away = new Vec3(forward.x, 0, forward.z);
        }
        Vector3f forward = this.input.forwardDirection().normalize();
        double angle = VehicleTargeting.signedAngleTo(forward, away);
        boolean aligned = Math.abs(angle) < FACING_DEADBAND_RAD;
        boolean left;
        if (this.reverseFaceTurn > 0) {
            left = angle > -REVERSE_FACE_HYSTERESIS_RAD;
        } else if (this.reverseFaceTurn < 0) {
            left = angle > REVERSE_FACE_HYSTERESIS_RAD;
        } else {
            left = angle > 0;
        }
        this.reverseFaceTurn = aligned ? 0 : (left ? 1 : -1);
        this.input.setInputs(false, true, !aligned && left, !aligned && !left);
    }

    /**
     * Last-resort surfacing: if the hull's own hitbox is entirely inside fluid, drop every normal
     * concern (order, path, recovery state) and drive straight at the nearest dry cell within
     * {@link #SUBMERGED_ESCAPE_RADIUS} blocks. Returns true when it took over steering this tick.
     */
    private boolean checkSubmergedFailsafe() {
        if (amphibious() || !isFullySubmerged()) {
            this.submergedStrandedTicks = 0;
            this.lastSubmergedPos = null;
            return false;
        }
        BlockPos escape = nearestDryCell();
        if (escape == null) {
            if (this.sbw != null) TowRecoverySupport.onSubmergedFailsafeExhausted(this.sbw);
            noteSubmergedStuck();
            stop();
            return true;
        }
        SewvDiag.waterEvent(
                "submerged FAILSAFE unit={}#{} vehicle={}#{} pos={} escape={}: hull hitbox fully in fluid",
                this.unit.getClass().getSimpleName(), this.unit.getId(),
                this.vehicle.getName().getString(), this.vehicle.getId(),
                this.vehicle.blockPosition(), escape);
        this.currentPath = null;
        this.pathRecalcCooldown = 0;
        // clearRecovery wipes submerged progress — snapshot first so noteSubmergedStuck can
        // detect a hull that isn't making way toward the escape cell.
        noteSubmergedStuck();
        int stranded = this.submergedStrandedTicks;
        Vec3 last = this.lastSubmergedPos;
        clearRecovery();
        this.submergedStrandedTicks = stranded;
        this.lastSubmergedPos = last;
        driveDirectAt(escape);
        return true;
    }

    private void noteSubmergedStuck() {
        Vec3 pos = this.vehicle.position();
        boolean moved = this.lastSubmergedPos == null
                || pos.distanceToSqr(this.lastSubmergedPos) > STUCK_MOVE_EPSILON_SQ;
        if (moved) {
            this.lastSubmergedPos = pos;
            this.submergedStrandedTicks = 0;
            return;
        }
        this.submergedStrandedTicks++;
        if (this.submergedStrandedTicks > STUCK_TICKS_THRESHOLD) {
            if (this.sbw != null) TowRecoverySupport.onSubmergedNoProgress(this.sbw);
            this.submergedStrandedTicks = 0;
        }
    }

    /** True iff every block cell the hull's bounding box overlaps is fluid — not a probe sample,
     * the actual hitbox, so this cannot be fooled by whatever blind spot let the hull get here. */
    private boolean isFullySubmerged() {
        AABB box = this.vehicle.getBoundingBox();
        Level level = this.unit.level();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int minX = Mth.floor(box.minX), maxX = Mth.floor(box.maxX);
        int minY = Mth.floor(box.minY), maxY = Mth.floor(box.maxY);
        int minZ = Mth.floor(box.minZ), maxZ = Mth.floor(box.maxZ);
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    if (!level.getFluidState(pos.set(x, y, z)).is(FluidTags.WATER)) return false;
                }
            }
        }
        return true;
    }

    /** Nearest dry LAND within {@link #SUBMERGED_ESCAPE_RADIUS} blocks — the actual ground
     * surface of each column, not just any non-fluid cell. A raw "not fluid" scan finds the
     * solid lakebed a couple of blocks straight down from a fully submerged hull just as
     * readily as it finds a real bank; that cell is embedded rock, not somewhere to drive, so
     * the hull just sat there aiming into the ground every tick. Horizontal distance only, since
     * {@link #driveDirectAt} steers horizontally — a column's own height above/below the hull
     * doesn't matter here. */
    private BlockPos nearestDryCell() {
        Level level = this.unit.level();
        BlockPos center = this.vehicle.blockPosition();
        BlockPos best = null;
        long bestDistSq = Long.MAX_VALUE;
        int r = SUBMERGED_ESCAPE_RADIUS;
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                int x = center.getX() + dx, z = center.getZ() + dz;
                BlockPos surface = level.getHeightmapPos(
                        Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, new BlockPos(x, center.getY(), z));
                if (Math.abs(surface.getY() - center.getY()) > r) continue;
                if (level.getFluidState(surface.below()).is(FluidTags.WATER)) continue;
                long distSq = (long) dx * dx + (long) dz * dz;
                if (distSq < bestDistSq) {
                    bestDistSq = distSq;
                    best = surface;
                }
            }
        }
        return best;
    }

    /** Raw point-and-go: no sensor, no fan, no pathfinder — the whole reason this exists is that
     * every one of those has been caught wrong while the hull was drowning. Same turn/throttle
     * shape as the tail of {@link #driveGroundVehicle}, just with nothing standing between the
     * hull and the escape cell. */
    private void driveDirectAt(BlockPos targetPos) {
        Vec3 desired = new Vec3(
                targetPos.getX() + 0.5 - this.vehicle.getX(),
                0,
                targetPos.getZ() + 0.5 - this.vehicle.getZ());
        if (desired.lengthSqr() < 1.0E-8) { stop(); return; }
        desired = desired.normalize();
        Vector3f forward = this.input.forwardDirection().normalize();
        double angle = VehicleTargeting.signedAngleTo(forward, desired);
        if (Math.abs(angle) < FACING_DEADBAND_RAD) {
            this.input.setInputs(true, false, false, false);
        } else {
            this.input.setInputs(this.hull.isWheeled(), false, angle > 0, angle < 0);
        }
    }

    private double getRotationStopAngle(double distanceSq) {
        return Mth.clampedLerp(MIN_ANGLE_RAD, MAX_ANGLE_RAD,
                Mth.inverseLerp(Math.sqrt(distanceSq), MIN_DISTANCE, MAX_DISTANCE));
    }

    private static Vec3 horizontalFacing(Vector3f forward) {
        return new Vec3(forward.x, 0, forward.z).normalize();
    }

    private void logSteerTarget(String reason, BlockPos target) {
        if (!SewvDiag.groundPathingVerbose()) return;
        if (target.equals(this.lastLoggedSteerTarget)) return;
        this.lastLoggedSteerTarget = target;
        SewvDiag.pathing("steerTarget {} unit={}#{} vehicle={}#{} target={} pathPresent={} nextIndex={} nodeCount={}",
                reason,
                this.unit.getClass().getSimpleName(), this.unit.getId(),
                this.vehicle.getName().getString(), this.vehicle.getId(),
                target,
                this.currentPath != null,
                nextIndex(this.currentPath),
                nodeCount(this.currentPath));
    }

    private static BlockPos nextNode(Path path) {
        return path == null || path.isDone() ? null : path.getNextNodePos();
    }

    private static int nextIndex(Path path) {
        return path == null ? -1 : path.getNextNodeIndex();
    }

    private static int nodeCount(Path path) {
        return path == null ? -1 : path.getNodeCount();
    }
}
