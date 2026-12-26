package com.neoalive.tacz_sewv.entity.ai.goal;

import java.util.EnumSet;
import java.util.List;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.levelgen.Heightmap;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.RUunitEntity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.USunitEntity;
import org.jetbrains.annotations.Nullable;

import com.neoalive.tacz_sewv.bridge.IAiFireTracker;
import com.neoalive.tacz_sewv.config.EasyMode;
import com.neoalive.tacz_sewv.config.EasyModePlayerEvents;
import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.debug.SewvDiag;
import com.neoalive.tacz_sewv.entity.ai.core.HullFacts;
import com.neoalive.tacz_sewv.entity.ai.core.VehicleTargeting;
import com.neoalive.tacz_sewv.entity.ai.core.VehicleWeapons;
import com.neoalive.tacz_sewv.entity.ai.core.gunnery.GunReach;
import com.neoalive.tacz_sewv.entity.ai.plane.PlaneRoleFilter;
import com.neoalive.tacz_sewv.entity.ai.sensor.AwarenessCues;
import com.neoalive.tacz_sewv.entity.ai.sensor.ContactBoard;
import com.neoalive.tacz_sewv.entity.ai.sensor.ContactSight;
import com.neoalive.tacz_sewv.entity.ai.sensor.HullLocalScan;
import com.neoalive.tacz_sewv.entity.ai.sensor.VehicleScanBand;
import com.neoalive.tacz_sewv.entity.ai.support.PatrolSupport;
import com.neoalive.tacz_sewv.entity.ai.support.ReturnFire;
import com.neoalive.tacz_sewv.entity.ai.support.TowSupport;
import com.neoalive.tacz_sewv.entity.ai.suppression.HullPressure;
import com.neoalive.tacz_sewv.entity.ai.targeting.AssignedTargets;
import com.neoalive.tacz_sewv.entity.ai.targeting.TargetRanker;
import com.neoalive.tacz_sewv.entity.ai.targeting.TargetStack;

/**
 * Target acquisition for mounted crews: a flat cylinder scan around the VEHICLE
 * (configurable radius and height) instead of the vanilla follow-range scan SEM
 * units come with. The vanilla box is capped by the unit's follow-range attribute
 * and only reaches ±4 blocks vertically — both hopeless at vehicle engagement
 * ranges, where the standoff ring alone sits at 40 blocks.
 *
 * The cylinder is the deliberate shape: full horizontal reach where ground
 * targets actually are, without paying to scan a 96-block-tall box of sky and
 * caves. Runs at priority 2 with the TARGET flag, so while a mounted crew holds
 * a target this goal owns targeting over SEM's short-range scans, but SEM's
 * HurtByTargetGoal (priority 1) still preempts for retaliation.
 */
public class VehicleTargetScanGoal extends Goal {

    // Acquired targets are only dropped past 1.5x the scan bounds, so a target
    // maneuvering along the cylinder's edge doesn't flicker in and out of lock.
    private static final double DROP_MULT = 1.5;

    // A lock whose target breaks line of sight is held through a short grace period
    // (aim stays on the corner it vanished behind) and then dropped, so the crew
    // rescans for someone it can actually shoot instead of staring at a wall.
    // Firing during the grace is separately suppressed in MixinVehicleFireCooldown,
    // so nothing leaks through the wall while the lock lingers.
    // 60 goal ticks ≈ 6 s wall clock: goals tick every other game tick.
    private static final int LOS_GRACE_TICKS = 60;
    /**
     * A lock this crew cannot see is re-examined this often (goal ticks, ~2 s): if anything valid is in plain view,
     * the gun goes to it. Without this a board-held lock (refreshed by the wide scan, so it never expires) kept an
     * Abrams staring at a T-90 behind a ridge while another T-90 and a BMP flanked it in the open.
     */
    private static final int BLIND_RECHECK_TICKS = 20;

    /** Board contacts a direct-fire crew will acquire: heard-and-relayed hearsay is for indirect fire. */
    private static final ContactBoard.Source DIRECT_FIRE_MIN = ContactBoard.Source.PROXIMITY;
    private static final int PUBLISH_INTERVAL_TICKS = 10;

    private final AbstractUnit unit;
    private VehicleEntity vehicle;
    private LivingEntity pendingTarget;
    private int scanCooldown;
    private int ticksWithoutLos;
    /** Goal ticks the held lock has gone unseen, for {@link #BLIND_RECHECK_TICKS}. */
    private int blindTicks;
    /** Game time before this crew next re-reports a target it is watching to the contact board. */
    private long nextPublishTime;
    /** Game time of the next priority-stack re-rank while holding a lock. */
    private long nextRerank = Long.MIN_VALUE;
    // Last retaliation sight check on a heavy hitter (gunSeesShooter).
    private int retShooterId = -1;
    private int retHullId = -1;
    private long retCheckedAt = Long.MIN_VALUE;
    private boolean retShooterSeen;

    public VehicleTargetScanGoal(AbstractUnit unit) {
        this.unit = unit;
        this.setFlags(EnumSet.of(Flag.TARGET));
    }

    @Override
    public boolean canUse() {
        if (!(this.unit.getVehicle() instanceof VehicleEntity v) || v.isWreck()) return false;
        // Artillery waits for radio / fire-mission designation — never freelances a close fight.
        if (HullFacts.isArtilleryHull(v)) return false;
        if (!VehicleTargeting.ordersAllowAutoTargets(this.unit)) return false;

        LivingEntity current = this.unit.getTarget();
        if (current != null && current.isAlive()) return false; // already engaged — don't retarget every scan

        // No lock, but something just hurt the hull: answer it before (and regardless of) the scan throttle.
        LivingEntity shooter = retaliationTarget(v);
        if (shooter != null) {
            this.vehicle = v;
            this.pendingTarget = shooter;
            return true;
        }

        // Throttle: the AABB query + sort is the expensive part, so it only runs
        // every N ticks; the cheap mounted/target checks above still run per tick.
        if (this.scanCooldown > 0) {
            this.scanCooldown--;
            return false;
        }

        this.vehicle = v;

        // Driver owns the cylinder scan. Other seats copy the driver's lock (one AABB per hull)
        // and only fall back to a rare own scan when that lock fails seat LoS — see plan PR A.
        if (v.getFirstPassenger() != this.unit) {
            this.pendingTarget = copyDriverLockOrRareScan(v);
        } else {
            this.scanCooldown = EasyMode.scanIntervalTicks(this.unit, SewvConfig.VEHICLE_TARGET_SCAN_INTERVAL_TICKS.get());
            this.pendingTarget = scanCylinder(v, true);
        }

        SewvDiag.scan(
                "VehicleTargetScanGoal.canUse unit={}#{} vehicle={}#{} pendingTarget={}#{} (null=no lock this scan)",
                this.unit.getClass().getSimpleName(), this.unit.getId(),
                v.getName().getString(), v.getId(),
                this.pendingTarget == null ? "null" : this.pendingTarget.getClass().getSimpleName(),
                this.pendingTarget == null ? -1 : this.pendingTarget.getId());
        return this.pendingTarget != null;
    }

    /**
     * Prefer the driver's live lock when this seat can see it; otherwise a 2×-interval own
     * cylinder scan so a gunner behind cover is not stuck silent forever.
     */
    @Nullable
    private LivingEntity copyDriverLockOrRareScan(VehicleEntity v) {
        if (v.getFirstPassenger() instanceof AbstractUnit driver) {
            LivingEntity lock = driver.getTarget();
            if (lock != null && lock.isAlive() && isValidTarget(v, lock)) {
                // DEFERRED(firing-run-los): whether the bank/pitch compensation belongs at acquisition (here) or at
                // fire-time is UNRESOLVED and on hold. Leave this exemption as it is; the fire-time gate in
                // MixinVehicleFireCooldown is currently uncompensated and "fire-time is strictly stronger than
                // acquisition" depends on that staying true. See docs/fire-los-audit.md.
boolean needLos = EasyMode.vehicleTargetRequireLos()
                        && !DriveHelicopterGoal.inFiringRun(v);
                if (!needLos || waivesLos(lock)
                        || ContactSight.sees(this.unit, lock)) {
                    this.scanCooldown = EasyMode.scanIntervalTicks(this.unit, SewvConfig.VEHICLE_TARGET_SCAN_INTERVAL_TICKS.get());
                    return lock;
                }
            }
        }
        // No usable shared lock (absent, invalid, or occluded from this seat) — rare own scan.
        this.scanCooldown = EasyMode.scanIntervalTicks(this.unit, SewvConfig.VEHICLE_TARGET_SCAN_INTERVAL_TICKS.get() * 2);
        return scanCylinder(v, true);
    }

    @Override
    public void start() {
        SewvDiag.scan("VehicleTargetScanGoal.start -> setTarget unit={}#{} target={}#{}",
                this.unit.getClass().getSimpleName(), this.unit.getId(),
                this.pendingTarget.getClass().getSimpleName(), this.pendingTarget.getId());
        // SPOTTED is announced from setTarget itself (MixinUnitVoicelines), which catches every path
        // a vehicle lock arrives through -- this scan, the priority goal, or a player order.
        this.unit.setTarget(this.pendingTarget);
        LivingEntity after = this.unit.getTarget();
        SewvDiag.scan("VehicleTargetScanGoal.start AFTER setTarget getTarget={}#{} accepted={}",
                after == null ? "null" : after.getClass().getSimpleName(),
                after == null ? -1 : after.getId(),
                after == this.pendingTarget);
        this.pendingTarget = null;
        this.ticksWithoutLos = 0;
        this.blindTicks = 0;
    }

    @Override
    public boolean canContinueToUse() {
        if (this.vehicle == null || this.unit.getVehicle() != this.vehicle || this.vehicle.isWreck()) return false;
        if (!VehicleTargeting.ordersAllowAutoTargets(this.unit)) return false;

        LivingEntity target = this.unit.getTarget();
        if (target == null || !target.isAlive() || !isValidTarget(this.vehicle, target)) return false;

        // LOS is re-checked for the whole life of the lock, not just at acquisition —
        // otherwise a target stepping behind a wall stays locked forever. Sensing
        // caches the raycast per tick, so this costs one clip per crew per tick.
        // Suspended during an active heli firing run: pitch/bank occludes the pilot's
        // own ray without the target having left — dropping then would abort the pass.
        // DEFERRED(firing-run-los): whether the bank/pitch compensation belongs at acquisition (here) or at
        // fire-time is UNRESOLVED and on hold. Leave this exemption as it is; the fire-time gate in
        // MixinVehicleFireCooldown is currently uncompensated and "fire-time is strictly stronger than
        // acquisition" depends on that staying true. See docs/fire-los-audit.md.
if (EasyMode.vehicleTargetRequireLos()
                && !DriveHelicopterGoal.inFiringRun(this.vehicle)) {
            if (ContactSight.sees(this.unit, target)) {
                this.ticksWithoutLos = 0;
                long now = this.unit.level().getGameTime();
                if (now >= this.nextPublishTime) {
                    this.nextPublishTime = now + PUBLISH_INTERVAL_TICKS;
                    ContactBoard.publish(this.unit, target, ContactBoard.Source.DIRECT_SIGHT);
                }
            } else if (isCombatant(target) && waivesLos(target)) {
                // Beyond the close-in band and known to our side: hold the lock. The fire-time gate in
                // MixinVehicleFireCooldown still refuses every shot until this crew sees it itself.
                this.ticksWithoutLos = 0;
            } else if (++this.ticksWithoutLos > LOS_GRACE_TICKS) {
                return false; // hidden too long — release the lock and rescan
            }
        } else {
            this.ticksWithoutLos = 0;
        }

        // A target the crew's side holds on the contact board is not dropped for distance: it was admitted
        // out to wideScanRadius, so the 1.5x scan-radius drop would release it the moment it was locked.
        // It leaves the board (and so this lock) a TTL after the last write. holds, not waivesLos: the
        // close-in band is about LoS plausibility, not reach.
        if (ContactBoard.holds(this.unit, target, DIRECT_FIRE_MIN)) return true;

        double dropRadius = EasyMode.scanRadius(this.unit, VehicleScanBand.radius(this.vehicle, SewvConfig.VEHICLE_TARGET_SCAN_RADIUS.get())) * DROP_MULT;
        // Drop band tracks the scan band (taller upward for ground AA) with the same 1.5× slack.
        // Air keeps uncapped altitude slack so climbing to cruise does not drop a ground lock.
        double up = VehicleScanBand.upward(this.vehicle) * DROP_MULT;
        double down = (VehicleScanBand.halfHeight() + altitudeSlack(this.vehicle)) * DROP_MULT;
        return horizontalDistSq(this.vehicle, target) <= dropRadius * dropRadius
                && target.getY() - this.vehicle.getY() <= up
                && this.vehicle.getY() - target.getY() <= down;
    }

    /** While holding a lock: turn on a shooter that just landed a heavy hit, if it is the better target. */
    @Override
    public void tick() {
        if (this.vehicle == null) return;
        LivingEntity shooter = retaliationTarget(this.vehicle);
        if (shooter == null) {
            switchOffBlindLock(this.vehicle);
            rerank(this.vehicle);
            return;
        }
        SewvDiag.scan("VehicleTargetScanGoal.retaliate unit={}#{} from={}#{} to={}#{}",
                this.unit.getClass().getSimpleName(), this.unit.getId(),
                this.unit.getTarget() == null ? "null" : this.unit.getTarget().getClass().getSimpleName(),
                this.unit.getTarget() == null ? -1 : this.unit.getTarget().getId(),
                shooter.getClass().getSimpleName(), shooter.getId());
        this.unit.setTarget(shooter);
        this.ticksWithoutLos = 0;
    }

    /**
     * The priority stack, applied while a lock is held. The driver re-ranks its cylinder; a gunner
     * re-copies the driver's lock when it can see it. Never moves off an assigned target or a
     * recent attacker, and only switches by {@link TargetRanker#shouldSwitch}, to a candidate in
     * plain view.
     */
    private void rerank(VehicleEntity v) {
        long now = this.unit.level().getGameTime();
        if (now < this.nextRerank) return;
        this.nextRerank = now + EasyMode.scanIntervalTicks(this.unit, SewvConfig.VEHICLE_TARGET_SCAN_INTERVAL_TICKS.get());
        LivingEntity current = this.unit.getTarget();
        if (current == null || !current.isAlive() || AssignedTargets.held(this.unit)) return;
        if (DriveHelicopterGoal.inFiringRun(v)) return;
        boolean needLos = EasyMode.vehicleTargetRequireLos();
        if (v.getFirstPassenger() != this.unit) {
            if (v.getFirstPassenger() instanceof AbstractUnit driver) {
                LivingEntity lock = driver.getTarget();
                if (lock != null && lock != current && lock.isAlive() && isValidTarget(v, lock)
                        && (!needLos || ContactSight.sees(this.unit, lock))) {
                    switchTo(current, lock, "recopy");
                }
            }
            return;
        }
        List<LivingEntity> candidates = collectCylinderCandidates(v, false);
        EasyModePlayerEvents.preferNonPlayers(this.unit, candidates);
        if (!candidates.contains(current)) candidates.add(current);
        List<TargetRanker.Candidate<LivingEntity>> ranked = rank(v, candidates);
        TargetRanker.Candidate<LivingEntity> cur = null;
        for (TargetRanker.Candidate<LivingEntity> c : ranked) {
            if (c.ref == current) cur = c;
        }
        if (cur == null) return;
        for (TargetRanker.Candidate<LivingEntity> c : ranked) {
            if (c.ref == current || !TargetRanker.shouldSwitch(c, cur)) return;
            if (!needLos || ContactSight.sees(this.unit, c.ref)) {
                switchTo(current, c.ref, "rerank");
                return;
            }
        }
    }

    private void switchTo(LivingEntity from, LivingEntity to, String why) {
        SewvDiag.scan("VehicleTargetScanGoal.{} unit={}#{} from={}#{} to={}#{}", why,
                this.unit.getClass().getSimpleName(), this.unit.getId(),
                from.getClass().getSimpleName(), from.getId(), to.getClass().getSimpleName(), to.getId());
        this.unit.setTarget(to);
        this.ticksWithoutLos = 0;
        this.blindTicks = 0;
    }

    /** Candidates in priority-stack order for this crew, by horizontal distance. */
    private List<TargetRanker.Candidate<LivingEntity>> rank(VehicleEntity v, List<LivingEntity> candidates) {
        // Target-priority doctrine: the favoured kind reads up to 30% nearer, the same currency the stack ranks in,
        // so a listed stack row still outranks it exactly as it would a nearer target.
        com.neoalive.tacz_sewv.entity.ai.utility.Doctrine doctrine =
                com.neoalive.tacz_sewv.entity.ai.utility.Doctrine.forCrew(this.unit);
        double reach = planeReach(v);
        return TargetStack.rank(this.unit, candidates, e -> (reach + Math.sqrt(horizontalDistSq(v, e)))
                * com.neoalive.tacz_sewv.entity.ai.utility.DoctrineKnobs.rankBias(doctrine,
                        VehicleWeapons.classifyTarget(e) == VehicleWeapons.TargetCategory.VEHICLE));
    }

    /**
     * How far a plane works from its fight, 0 for any other hull. Added to every distance, because a
     * plane covers it in seconds: extending from a tripod, it used to take the zombie under its turn.
     */
    private static double planeReach(VehicleEntity v) {
        return HullFacts.isPlaneHull(v) ? SewvConfig.PLANE_MAX_RANGE.get() : 0.0;
    }

    private List<LivingEntity> ordered(VehicleEntity v, List<LivingEntity> candidates) {
        List<LivingEntity> out = new java.util.ArrayList<>(candidates.size());
        for (TargetRanker.Candidate<LivingEntity> c : rank(v, candidates)) out.add(c.ref);
        return out;
    }

    /** A unit, a player, or anything riding a hull: what a crew may hold a lock on without seeing it. */
    public static boolean isCombatant(LivingEntity e) {
        return e instanceof AbstractUnit || e instanceof Player || e.getVehicle() instanceof VehicleEntity;
    }

    /** Every {@link #BLIND_RECHECK_TICKS} the lock goes unseen, move the gun to the nearest target in plain view. */
    private void switchOffBlindLock(VehicleEntity v) {
        LivingEntity current = this.unit.getTarget();
        if (current == null || !EasyMode.vehicleTargetRequireLos() || DriveHelicopterGoal.inFiringRun(v)
                || ContactSight.sees(this.unit, current)) {
            this.blindTicks = 0;
            return;
        }
        if (++this.blindTicks < BLIND_RECHECK_TICKS) return;
        this.blindTicks = 0;
        LivingEntity seen = scanCylinder(v, false); // quiet: only an actual switch is worth a log line
        if (seen == null || seen == current || !ContactSight.sees(this.unit, seen)) return;
        SewvDiag.scan("VehicleTargetScanGoal.blindSwitch unit={}#{} from={}#{} to={}#{}",
                this.unit.getClass().getSimpleName(), this.unit.getId(),
                current.getClass().getSimpleName(), current.getId(),
                seen.getClass().getSimpleName(), seen.getId());
        this.unit.setTarget(seen);
        this.ticksWithoutLos = 0;
    }

    /**
     * The shooter that just landed a heavy hit on this hull, if the crew should turn on it
     * ({@link HullPressure#shouldRetaliate}); else null. A rocket on the hull never reaches the crew's own
     * hurt-by goal, since the hull takes the damage, so without this a crew under AT fire felt the hits (and
     * backed off on the pressure they raise) while its gun stayed on whatever it had locked before.
     */
    @Nullable
    private LivingEntity retaliationTarget(VehicleEntity v) {
        LivingEntity shooter = HullPressure.recentHeavyAttacker(v, this.unit.level().getGameTime());
        if (shooter == null || !isValidTarget(v, shooter)) return null;
        LivingEntity current = this.unit.getTarget();
        // Already on it: shouldRetaliate answers false, so no ray is worth casting.
        if (shooter == current) return null;
        boolean hasCurrent = current != null && current.isAlive();
        boolean currentArmour = hasCurrent
                && VehicleWeapons.classifyTarget(current) == VehicleWeapons.TargetCategory.VEHICLE;
        boolean closer = !hasCurrent || v.distanceToSqr(shooter) < v.distanceToSqr(current);
        // The hook stamps the living gunner (MixinVehicleHullPressure). Eye sight never
        // reaches a man inside a turret, and a hull-down crew's own eyes are behind the berm
        // the muzzle is shooting over. "Visible" here is the fire gate's line: the same
        // answer as whether turning the gun would actually let it shoot.
        boolean shooterVisible = gunSeesShooter(v, shooter);
        // shouldRetaliate reads the current target's line only for a farther armour lock;
        // that verdict is the one the fire gate has just cached for this seat.
        boolean currentVisible = shooterVisible && currentArmour && !closer && gunSees(v, current, true);
        boolean act = HullPressure.shouldRetaliate(shooterVisible, false, currentVisible, currentArmour, closer);
        return act ? shooter : null;
    }

    /**
     * {@link #gunSees} for the heavy hitter, remembered for the fire gate's cache window. The
     * gate's per-seat slot holds the current target, so writing the shooter there would evict it.
     */
    private boolean gunSeesShooter(VehicleEntity v, LivingEntity shooter) {
        long now = this.unit.level().getGameTime();
        int ttl;
        try {
            ttl = SewvConfig.AI_LOS_CACHE_TICKS.get();
        } catch (Throwable ignored) {
            ttl = 8;
        }
        if (this.retShooterId == shooter.getId() && this.retHullId == v.getId()
                && this.retCheckedAt != Long.MIN_VALUE && now >= this.retCheckedAt
                && now - this.retCheckedAt < ttl) {
            return this.retShooterSeen;
        }
        boolean seen = gunSees(v, shooter, false);
        this.retShooterId = shooter.getId();
        this.retHullId = v.getId();
        this.retCheckedAt = now;
        this.retShooterSeen = seen;
        return seen;
    }

    /** This seat's gun can lay on {@code who}. A seat with no weapon falls back to eye sight. */
    private boolean gunSees(VehicleEntity v, LivingEntity who, boolean cached) {
        int seat = v.getSeatIndex(this.unit);
        if (seat >= 0 && v.hasWeapon(seat) && v instanceof IAiFireTracker tracker) {
            return cached
                    ? !tracker.tacz_sewv$lineOfFireBlockedCached(this.unit, who)
                    : !tracker.tacz_sewv$lineOfFireBlocked(this.unit, who);
        }
        return ContactSight.sees(this.unit, who);
    }

    @Override
    public void stop() {
        // Vanilla TargetGoal contract: releasing the TARGET flag clears the target,
        // so whichever target goal runs next (retaliation, order-driven) starts clean.
        this.unit.setTarget(null);
        this.vehicle = null;
        this.pendingTarget = null;
        this.ticksWithoutLos = 0;
    }

    // Nearest valid enemy inside the cylinder: AABB query for the bounding box,
    // then the horizontal-distance filter rounds the corners off into a cylinder.
    // LOS raycasts (when enabled) only run down the sorted list until the first
    // visible candidate, not against everything found.
    private LivingEntity scanCylinder(VehicleEntity v, boolean log) {
        List<LivingEntity> candidates = collectCylinderCandidates(v, DriveHelicopterGoal.inFiringRun(v));
        if (log) SewvDiag.scan(
                "VehicleTargetScanGoal.scanCylinder unit={}#{} rawCandidates={} ids={}",
                this.unit.getClass().getSimpleName(), this.unit.getId(),
                candidates.size(),
                candidates.stream().map(e -> e.getClass().getSimpleName() + "#" + e.getId()).toList());
        // Priority-stack order (hurtable first, rank-weighted distance, focus fire inside its row),
        // then the first candidate the crew can actually see. Raycasts only run until one passes.
        candidates = ordered(v, candidates);
        // Easy Mode soft priority: if any non-player combatant is in range, prefer them over
        // the player unless this crew was just hurt by that player (retaliation).
        EasyModePlayerEvents.preferNonPlayers(this.unit, candidates);
        // Mid firing-run reacquire must not demand LOS every scan interval — the same
        // pitch/bank that flickered the lock would block re-lock for the whole pass.
        // DEFERRED(firing-run-los): whether the bank/pitch compensation belongs at acquisition (here) or at
        // fire-time is UNRESOLVED and on hold. Leave this exemption as it is; the fire-time gate in
        // MixinVehicleFireCooldown is currently uncompensated and "fire-time is strictly stronger than
        // acquisition" depends on that staying true. See docs/fire-los-audit.md.
boolean needLos = EasyMode.vehicleTargetRequireLos()
                && !DriveHelicopterGoal.inFiringRun(v);
        LivingEntity foliageOnly = null;
        // A board contact beyond the close band may be locked without a raycast, but only as a last resort: the
        // nearest-first order used to hand the gun to a closer hull hiding behind a ridge (board-known, so "seen")
        // over a farther one standing in the open, and the fire gate then refused every shot at it.
        LivingEntity blindKnown = null;
        for (LivingEntity candidate : candidates) {
            boolean los = !needLos || ContactSight.sees(this.unit, candidate);
            if (los) {
                if (log) SewvDiag.scan("VehicleTargetScanGoal.scanCylinder PICK unit={}#{} candidate={}#{} needLos={}",
                        this.unit.getClass().getSimpleName(), this.unit.getId(),
                        candidate.getClass().getSimpleName(), candidate.getId(), needLos);
                return candidate;
            }
            // Blind locks are for combatants only. A mob the side saw once (a Drowned underwater, say) is not worth
            // a gun pointed at a wall; six crews held one for 20 s while a hostile hull was the real fight.
            if (blindKnown == null && isCombatant(candidate) && waivesLos(candidate)) {
                blindKnown = candidate;
                continue;
            }
            // Leaves only: presence without a lock → DISTANT_CONTACT via AwarenessCues, keep looking
            // for a clear engageable candidate further down the list.
            if (needLos && ContactSight.between(this.unit, candidate) == ContactSight.Kind.UNCERTAIN) {
                if (foliageOnly == null) foliageOnly = candidate;
                if (log) SewvDiag.scan("VehicleTargetScanGoal.scanCylinder FOLIAGE unit={}#{} candidate={}#{}",
                        this.unit.getClass().getSimpleName(), this.unit.getId(),
                        candidate.getClass().getSimpleName(), candidate.getId());
            } else {
                if (log) SewvDiag.scan("VehicleTargetScanGoal.scanCylinder SKIP_LOS unit={}#{} candidate={}#{}",
                        this.unit.getClass().getSimpleName(), this.unit.getId(),
                        candidate.getClass().getSimpleName(), candidate.getId());
            }
        }
        if (blindKnown != null) {
            if (log) SewvDiag.scan("VehicleTargetScanGoal.scanCylinder PICK_BLIND unit={}#{} candidate={}#{} (board, no LOS)",
                    this.unit.getClass().getSimpleName(), this.unit.getId(),
                    blindKnown.getClass().getSimpleName(), blindKnown.getId());
            return blindKnown;
        }
        if (foliageOnly != null) {
            AwarenessCues.offerFoliageContact(v, foliageOnly);
        }
        if (log) SewvDiag.scan("VehicleTargetScanGoal.scanCylinder NO_PICK unit={}#{} (empty or all failed LOS)",
                this.unit.getClass().getSimpleName(), this.unit.getId());
        return null;
    }

    /**
     * Debug probe at abandon time: is there still a valid enemy in the mounted scan
     * cylinder, and can the pilot see it? Separates false losses (inRange=true) from
     * genuine end-of-fight (inRange=false). Includes the min-range dead zone so an
     * overfly-close live target still counts as something we should have kept.
     */
    public record RelockProbe(boolean inRange, boolean hasLos, int id) {
        static final RelockProbe NONE = new RelockProbe(false, false, -1);
    }

    /** Nearest valid in-cylinder enemy for abandon diagnostics — never assigns a target. */
    public static RelockProbe probeRelock(AbstractUnit unit, VehicleEntity v) {
        LivingEntity best = findHandoffTarget(unit, v);
        if (best == null) return RelockProbe.NONE;
        boolean los = ContactSight.sees(unit, best);
        return new RelockProbe(true, los, best.getId());
    }

    /**
     * Best handoff / relock candidate in the mounted cylinder. During a firing run
     * LOS is not required (same rule as mid-pass reacquire); otherwise respects
     * {@link SewvConfig#VEHICLE_TARGET_REQUIRE_LOS}. Never assigns the target.
     */
    @Nullable
    public static LivingEntity findHandoffTarget(AbstractUnit unit, VehicleEntity v) {
        if (unit == null || v == null) return null;
        try {
            VehicleTargetScanGoal probe = new VehicleTargetScanGoal(unit);
            probe.vehicle = v;
            // DEFERRED(firing-run-los): whether the bank/pitch compensation belongs at acquisition (here) or at
            // fire-time is UNRESOLVED and on hold. Leave this exemption as it is; the fire-time gate in
            // MixinVehicleFireCooldown is currently uncompensated and "fire-time is strictly stronger than
            // acquisition" depends on that staying true. See docs/fire-los-audit.md.
boolean inRun = DriveHelicopterGoal.inFiringRun(v);
            List<LivingEntity> candidates = probe.collectCylinderCandidates(v, true);
            if (candidates.isEmpty()) return null;
            candidates = probe.ordered(v, candidates);
            boolean needLos = EasyMode.vehicleTargetRequireLos() && !inRun;
            for (LivingEntity candidate : candidates) {
                if (!needLos || ContactSight.sees(unit, candidate)) {
                    return candidate;
                }
            }
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * @param includeClose when true, keep candidates inside {@link VehicleMinRangeGoal}'s
     *                     dead zone (firing-run overfly / abandon probe). Acquisition while
     *                     idle still excludes them so MinRange doesn't thrash the lock.
     */
    private List<LivingEntity> collectCylinderCandidates(VehicleEntity v, boolean includeClose) {
        double radius = EasyMode.scanRadius(this.unit, VehicleScanBand.radius(v, SewvConfig.VEHICLE_TARGET_SCAN_RADIUS.get()));
        double radiusSq = radius * radius;
        // Shared per-hull LivingEntity fill — driver scan and Facts force counts reuse it.
        List<LivingEntity> raw = HullLocalScan.livingInScanCylinder(v);
        List<LivingEntity> out = new java.util.ArrayList<>(Math.min(raw.size(), 16));
        for (LivingEntity e : raw) {
            if (!isValidTarget(v, e)) continue;
            double distSq = horizontalDistSq(v, e);
            if (distSq > radiusSq) continue;
            if (!includeClose && GunReach.tooClose(v, this.unit, e)) continue;
            out.add(e);
        }

        // Contacts the crew's side already knows are candidates out to wideScanRadius, not just the scan
        // radius: that is the whole reach of wide detection, and nothing scans out there. Each still passes
        // isValidTarget, the vertical band and the dead zone, exactly like a scan-found candidate.
        // Easy Mode: a slowed hostile crew sees only its own cylinder, not its side's board.
        List<LivingEntity> known = EasyMode.wideScanAllowed(this.unit)
                ? ContactBoard.contactsFor(this.unit, DIRECT_FIRE_MIN) : List.of();
        if (!known.isEmpty()) {
            double wide = Math.max(wideRadius(radius), planeReach(v));
            double wideSq = wide * wide;
            double up = VehicleScanBand.upward(v);
            double down = VehicleScanBand.halfHeight() + altitudeSlack(v);
            for (LivingEntity e : known) {
                if (out.contains(e)) continue;
                double dy = e.getY() - v.getY();
                if (dy > up || -dy > down) continue;
                if (!isValidTarget(v, e)) continue;
                double distSq = horizontalDistSq(v, e);
                if (distSq > wideSq) continue;
                if (!includeClose && GunReach.tooClose(v, this.unit, e)) continue;
                out.add(e);
            }
        }
        return out;
    }

    /** The contact-board LOS waiver, which Easy Mode withholds from a slowed hostile crew. */
    private boolean waivesLos(LivingEntity e) {
        return EasyMode.wideScanAllowed(this.unit) && ContactBoard.waivesLos(this.unit, e, DIRECT_FIRE_MIN);
    }

    /** How far board contacts are admitted: the wide radius when wide scan is on, else the scan radius. */
    private static double wideRadius(double scanRadius) {
        try {
            return SewvConfig.WIDE_SCAN_ENABLED.get()
                    ? Math.max(scanRadius, SewvConfig.WIDE_SCAN_RADIUS.get()) : scanRadius;
        } catch (Throwable unbaked) {
            return scanRadius;
        }
    }

    // Mirrors SEM's faction doctrine (from its vanilla target goals): RU/US fight
    // players, the opposing factions and hostile mobs (plus iron golems); PMC crews
    // fight RU/US and hostile mobs but never auto-target players or other PMCs.
    // AbstractUnit extends Monster, so the Enemy check covers opposing units too —
    // each branch just has to carve its own faction back out.
    private boolean isValidTarget(VehicleEntity v, LivingEntity e) {
        if (e == this.unit || !e.isAlive() || !e.isAttackable()) {
            return false;
        }
        if (e.getVehicle() == v) return false; // riding our own hull — crewmate or min-range hugger
        if (PlaneRoleFilter.rejects(this.unit, e)) return false;
        // A TOW's own scan only ever freelances onto armor — a launcher round on an infantryman
        // is a wasted missile. Infantry/monsters remain reachable, just not through this scan:
        // a radio fire mission (FireMissionSupport) sets the target through SEM's own
        // AttackSpecificTargetGoal (PMC) or a direct setTarget (RU/US), both of which run at a
        // higher goal priority than this scan and are never routed through isValidTarget here.
        if (TowSupport.isCrewing(this.unit)
                && VehicleWeapons.classifyTarget(e) != VehicleWeapons.TargetCategory.VEHICLE) {
            return false;
        }
        // Area task commitment: only lock contacts inside the ordered ground (rect / disk).
        // The scan cylinder reaches far past a sweep AABB; without this a distant zombie steals
        // the lock, quiet never settles, and Sweep & Advance never claims.
        if (this.unit instanceof PmcUnitEntity pmc
                && PatrolSupport.holdsCourseThroughContact(pmc)
                && !PatrolSupport.isInsideAreaTask(pmc, e)
                && !ReturnFire.pastLimits(pmc, e)) {
            return false;
        }
        if (com.neoalive.tacz_sewv.fob.FobSupport.refusesTarget(this.unit, e)) return false;
        // Honour SEM's per-faction friendly flag before the explicit Player branch below would
        // otherwise lock any player — the reported "friendly US helicopter fires on the player"
        // bug. Excludes friendly players/PMC here (not just at setTarget) so the scan skips them
        // and moves on to the next candidate rather than spinning on one it can never lock.
        boolean nonHostile = VehicleTargeting.isNonHostile(this.unit, e);
        if (nonHostile) {
            // PMC↔PMC and PMC↔Player are the gaps under investigation (invasion enemy lists).
            if (this.unit instanceof PmcUnitEntity
                    && (e instanceof PmcUnitEntity || e instanceof Player)) {
                SewvDiag.scan(
                        "VehicleTargetScanGoal.isValidTarget REJECT isNonHostile=true unit={}#{} cand={}#{}",
                        this.unit.getClass().getSimpleName(), this.unit.getId(),
                        e.getClass().getSimpleName(), e.getId());
            }
            return false;
        }

        if (this.unit instanceof PmcUnitEntity) {
            // SEM doctrine: PMC never auto-targets other PMC — except Stage 4 ENEMY pairs,
            // which isNonHostile already admits and which must reach the candidate list.
            if (e instanceof PmcUnitEntity) {
                if (VehicleTargeting.isDiplomacyEnemy(this.unit, e)) {
                    SewvDiag.scan(
                            "VehicleTargetScanGoal.isValidTarget ALLOW diplomacyEnemy Pmc "
                                    + "unit={}#{} cand={}#{} isNonHostile=false instanceofEnemy={}",
                            this.unit.getClass().getSimpleName(), this.unit.getId(),
                            e.getClass().getSimpleName(), e.getId(),
                            e instanceof Enemy);
                    return VehicleTargeting.categoryAllowed(this.unit, e);
                }
                SewvDiag.scan(
                        "VehicleTargetScanGoal.isValidTarget REJECT hardPmcExclusion "
                                + "unit={}#{} cand={}#{} isNonHostile=false instanceofEnemy={} "
                                + "diplomacyEnemy=false -> DROP (ALLY/NEUTRAL/unresolved)",
                        this.unit.getClass().getSimpleName(), this.unit.getId(),
                        e.getClass().getSimpleName(), e.getId(),
                        e instanceof Enemy);
                return false;
            }
            return VehicleTargeting.categoryAllowed(this.unit, e);
        }
        if (e instanceof Player p) {
            if (p.isCreative() || p.isSpectator()) return false;
            // Easy Mode respawn grace: no proactive lock until grace ends, unless this crew
            // was hurt by the player (retaliation).
            if (EasyModePlayerEvents.refusesPlayer(this.unit, p)) return false;
            return true;
        }
        if (e instanceof IronGolem) return true;
        if (this.unit instanceof RUunitEntity) {
            return VehicleTargeting.categoryAllowed(this.unit, e) && !(e instanceof RUunitEntity);
        }
        if (this.unit instanceof USunitEntity) {
            return VehicleTargeting.categoryAllowed(this.unit, e) && !(e instanceof USunitEntity);
        }
        return false;
    }

    // Extra downward reach for flying vehicles: their height above the terrain
    // surface. Zero for ground vehicles (hull sits on the surface) and for a heli
    // parked on the ground, growing exactly as fast as the aircraft climbs, so the
    // cylinder's bottom face stays pinned to the ground where the targets are.
    private static double altitudeSlack(VehicleEntity v) {
        if (!HullFacts.isHelicopterHull(v) && !HullFacts.isPlaneHull(v)) return 0.0;
        int surface = v.level().getHeight(Heightmap.Types.WORLD_SURFACE, v.getBlockX(), v.getBlockZ());
        return Math.max(0.0, v.getY() - surface);
    }

    private static double horizontalDistSq(VehicleEntity v, LivingEntity e) {
        double dx = e.getX() - v.getX();
        double dz = e.getZ() - v.getZ();
        return dx * dx + dz * dz;
    }
}
