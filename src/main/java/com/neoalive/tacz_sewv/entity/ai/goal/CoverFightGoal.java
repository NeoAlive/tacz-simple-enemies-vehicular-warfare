package com.neoalive.tacz_sewv.entity.ai.goal;

import java.util.EnumSet;

import javax.annotation.Nullable;

import com.tacz.guns.api.entity.IGunOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.ai.sensing.TacticalLineOfSightHelper;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.util.SoldierState;

import com.neoalive.tacz_sewv.bridge.IPmcDowned;
import com.neoalive.tacz_sewv.compat.TripodCompat;
import com.neoalive.tacz_sewv.config.EasyMode;
import com.neoalive.tacz_sewv.entity.ai.cover.FootCover;
import com.neoalive.tacz_sewv.entity.ai.cover.FootCoverRules;
import com.neoalive.tacz_sewv.entity.ai.navigation.NavBudget;
import com.neoalive.tacz_sewv.entity.ai.support.CoverHoldOrders;
import com.neoalive.tacz_sewv.entity.ai.support.DroneControl;
import com.neoalive.tacz_sewv.entity.ai.support.FollowLeash;
import com.neoalive.tacz_sewv.entity.ai.support.SuppressOrders;
import com.neoalive.tacz_sewv.entity.ai.support.TacticalRun;
import com.neoalive.tacz_sewv.entity.ai.support.UnitHolster;
import com.neoalive.tacz_sewv.entity.ai.support.UnitStance;
import com.neoalive.tacz_sewv.entity.ai.support.VehicleCrew;
import com.neoalive.tacz_sewv.entity.ai.support.WallCover;

/**
 * Infantry cover, whole: pick a spot ({@link FootCover}), run to it, then fight from it. Down for a
 * moment, up for a burst or two, down at once when hit, and forward to the next spot when the fight allows.
 *
 * <p>Replaces SEM's {@code SeekCoverGoal} and {@code PeekFromCoverGoal}, which never run any more
 * ({@code MixinSemOnFootTacticalGoals}). While this runs {@code MixinTacticalManagerGoal} keeps SEM's manager
 * out of the unit's state. Priority 2, MOVE only: the rifle goal owns LOOK and fires whenever it can see.
 */
public class CoverFightGoal extends Goal {

    private enum Phase { RUN, DOWN, UP }

    private static final double SPEED = 1.2;
    /** Blocks a tick for the step out from behind a wall and back. */
    private static final double SIDESTEP = 0.13;
    /** Ticks a second attacker still counts when picking a spot. */
    private static final int ATTACKER_MEMORY = 200;
    private static final int RETRY = 60;
    private static final int CHECK_TICKS = 20;
    private static final int OPEN_LOCK = 40;
    /**
     * Ticks a unit works its cover after its target is gone. SEM forgets a man who ducks for three seconds,
     * so two sides in good cover would otherwise both stand up and stroll off.
     */
    private static final int LINGER = 240;
    private static final int BLIND_PEEKS = 3;
    private static final double LOW_HEALTH = 0.35;
    // ponytail: one search budget for the whole server, per level if several dimensions fight at once.
    private static final int SEARCHES_PER_TICK = 4;
    private static long budgetTick;
    private static int budgetUsed;

    private final AbstractUnit unit;
    @Nullable
    private FootCover.Spot spot;
    @Nullable
    private Path path;
    private Phase phase = Phase.RUN;
    private boolean finished;
    private boolean repathed;
    private long phaseEnds;
    private long phaseBegan;
    private long nextTry;
    private long boundAt;
    private long threatAt;
    private Vec3 threat = Vec3.ZERO;
    private int lastHurt;
    private int hitsDown;
    private int blindPeeks;
    private boolean laneSeen;
    private boolean flat;
    @Nullable
    private BlockPos avoid;
    @Nullable
    private Vec3 home;

    public CoverFightGoal(AbstractUnit unit) {
        this.unit = unit;
        this.setFlags(EnumSet.of(Flag.MOVE));
    }

    @Override
    public boolean canUse() {
        Level level = this.unit.level();
        if (level.isClientSide()) return false;
        long now = level.getGameTime();
        LivingEntity target = this.unit.getTarget();
        if (now < this.nextTry || target == null || !target.isAlive() || !allowed()) return false;
        // SEM asks for cover at the end of each flank leg, and nothing else would answer.
        if (this.unit.isFlankingActive() && this.unit.getSoldierState() != SoldierState.SEEK_COVER && !pinned()) return false;
        this.threat = FootCover.threatEye(target);
        this.threatAt = now;
        if (this.unit.distanceTo(target) < FootCoverRules.MIN_THREAT) return false;
        boolean low = kneels();
        // Straight back to the spot it just fought from, a grenade toss ends up here.
        if (this.spot != null && this.unit.distanceToSqr(this.spot.stand()) < 4.0 && FootCover.shields(level, this.spot, this.threat)
                && !WallCover.reserved(this.unit, this.spot.cell())) {
            return true;
        }
        this.spot = null;
        if (!spend(now)) {
            this.nextTry = now + 1 + this.unit.getId() % 5;
            return false;
        }
        if (pinned()) {
            CoverHoldOrders.Order order = CoverHoldOrders.active(this.unit, now);
            if (order != null && order.spot() != null) {
                this.spot = FootCover.at(level, order.spot(), this.threat, low, true);
                if (this.spot != null) return true;
            }
        }
        FootCover.Found found = search(false);
        if (found == null) {
            this.nextTry = now + retry();
            open();
            return false;
        }
        take(found);
        return true;
    }

    @Override
    public boolean canContinueToUse() {
        if (this.finished || this.spot == null || !allowed()) return false;
        long now = this.unit.level().getGameTime();
        LivingEntity target = this.unit.getTarget();
        if (target == null || !target.isAlive()) return now - this.threatAt < LINGER;
        return this.unit.distanceToSqr(target) > 16.0;
    }

    /**
     * No cover here. Only SEM's SeekCoverGoal leaves SEEK_COVER, and it needs the lock to start, so without this
     * the man stands still in the open for the whole fight. Held ground is held, he stays.
     */
    private void open() {
        if (pinned() || FollowLeash.leashed(this.unit)) return;
        WallCover.of(this.unit).openUntil = this.nextTry + 10;
        SoldierState state = this.unit.getSoldierState();
        if (state != SoldierState.SEEK_COVER && state != SoldierState.HOLD_COVER) return;
        this.unit.setSoldierState(SoldierState.SEEK_COVER);
        this.unit.lockMovementForManager(OPEN_LOCK);
    }

    /** Everything that rules cover out, target aside. */
    private boolean allowed() {
        AbstractUnit u = this.unit;
        if (!u.isAlive() || u.isPassenger() || VehicleCrew.suppressOnFootAi(u)) return false;
        if (u instanceof IPmcDowned downed && downed.sewv$isDownedSynced()) return false;
        if (CoverHoldOrders.has(u)) return CoverHoldOrders.holding(u);
        return !FollowLeash.ownsMove(u) && !UnitStance.inTrench(u) && !UnitHolster.isThrowingGrenade(u)
                && !DroneControl.isLocked(u) && !TripodCompat.holdsStandoff(u)
                && SuppressOrders.active(u, u.level().getGameTime()) == null;
    }

    /** Under Cover and Hold the ground is the player's choice, so no bounds and no wandering. */
    private boolean pinned() {
        return CoverHoldOrders.has(this.unit);
    }

    private boolean kneels() {
        return !(this.unit instanceof PmcUnitEntity pmc) || UnitStance.autoEnabled(pmc);
    }

    /** One cover search out of this tick's share, or false when it is spent. */
    static boolean spend(long now) {
        if (now != budgetTick) {
            budgetTick = now;
            budgetUsed = 0;
        }
        return budgetUsed++ < SEARCHES_PER_TICK;
    }

    private int retry() {
        int base = EasyMode.timid(this.unit) ? RETRY / 2 : RETRY;
        return base + this.unit.getRandom().nextInt(base);
    }

    @Nullable
    private FootCover.Found search(boolean bound) {
        LivingEntity target = this.unit.getTarget();
        LivingEntity attacker = this.unit.getLastHurtByMob();
        Vec3 other = attacker != null && attacker != target && attacker.isAlive()
                && this.unit.tickCount - this.unit.getLastHurtByMobTimestamp() < ATTACKER_MEMORY
                ? FootCover.threatEye(attacker) : null;
        BlockPos origin = this.unit.blockPosition();
        int radius = FootCoverRules.RADIUS;
        if (pinned() || FollowLeash.leashed(this.unit)) {
            Vec3 at = this.unit.position();
            // Held ground is where the unit stood when the shooting began, not wherever the last spot was.
            if (this.home == null || this.home.distanceToSqr(at) > 100.0) this.home = at;
            origin = BlockPos.containing(this.home.x, this.home.y + 0.1, this.home.z);
            radius = FootCoverRules.LEASHED_RADIUS;
        } else {
            this.home = null;
        }
        return FootCover.find(this.unit, origin, radius, this.threat, other, kneels(),
                target != null && target.isPassenger(), health() > LOW_HEALTH, bound, this.avoid);
    }

    private void take(FootCover.Found found) {
        this.spot = found.spot();
        this.path = found.path();
    }

    @Override
    public void start() {
        WallCover.of(this.unit).fighting = true;
        this.finished = false;
        this.blindPeeks = 0;
        this.lastHurt = this.unit.hurtTime;
        run();
    }

    private void run() {
        long now = this.unit.level().getGameTime();
        this.phase = Phase.RUN;
        this.phaseBegan = now;
        this.repathed = false;
        this.hitsDown = 0;
        WallCover.leaveWall(this.unit);
        if (!WallCover.of(this.unit).claim(this.unit, this.spot.cell())) {
            this.finished = true;
            return;
        }
        this.unit.setCoverBlock(this.spot.cell());
        double distance = Math.sqrt(this.unit.distanceToSqr(this.spot.stand()));
        this.phaseEnds = now + 60 + (long) (distance * 10.0);
        if (distance < 0.8) {
            arrive(now);
            return;
        }
        UnitStance.order(this.unit, UnitStance.Kind.STAND);
        TacticalRun.of(this.unit).hurry(true);
        if (this.path == null) this.path = NavBudget.createPath(this.unit, this.spot.cell(), 0);
        this.unit.getNavigation().moveTo(this.path, SPEED);
        this.path = null;
    }

    private void arrive(long now) {
        this.unit.getNavigation().stop();
        TacticalRun.of(this.unit).hurry(false);
        this.flat = false;
        this.boundAt = now + 200 + this.unit.getRandom().nextInt(200);
        enter(Phase.DOWN, now, 12 + this.unit.getRandom().nextInt(12));
    }

    private void enter(Phase next, long now, int ticks) {
        this.phase = next;
        this.phaseBegan = now;
        this.phaseEnds = now + ticks;
        this.laneSeen = false;
    }

    @Override
    public void stop() {
        WallCover.of(this.unit).fighting = false;
        this.path = null;
        this.unit.getNavigation().stop();
        TacticalRun.of(this.unit).hurry(false);
        UnitStance.order(this.unit, null);
        WallCover.leaveWall(this.unit);
        if (!pinned()) WallCover.of(this.unit).release(this.unit);
        if (this.finished) {
            this.spot = null;
            this.nextTry = this.unit.level().getGameTime() + retry();
        }
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void tick() {
        long now = this.unit.level().getGameTime();
        LivingEntity target = this.unit.getTarget();
        boolean live = target != null && target.isAlive();
        boolean sees = false;
        if (live) {
            this.threat = FootCover.threatEye(target);
            this.threatAt = now;
            // Only the peek acts on sight every tick. A man running or behind his wall can ask less often.
            sees = (this.phase == Phase.UP || (now + this.unit.getId()) % 5 == 0)
                    && TacticalLineOfSightHelper.hasFoliageTransparentLineOfSight(this.unit, target);
            if (sees) {
                this.unit.setLastKnownTargetPos(target.position());
                this.unit.setLastSeenTargetTick(now);
            }
            if ((now + this.unit.getId()) % 20 == 0) {
                this.unit.updateCombatDecisionContext(target, sees, this.unit.distanceTo(target));
            }
        }
        SoldierState state = this.phase == Phase.RUN ? SoldierState.SEEK_COVER : SoldierState.HOLD_COVER;
        if (this.unit.getSoldierState() != state) this.unit.setSoldierState(state);
        boolean hit = this.unit.hurtTime > this.lastHurt;
        this.lastHurt = this.unit.hurtTime;

        if (this.phase == Phase.RUN) {
            tickRun(now);
            return;
        }
        if (this.unit.distanceToSqr(this.spot.stand()) > 4.0) {
            run();
            return;
        }
        if ((now + this.unit.getId()) % CHECK_TICKS == 0 && !stillGood(now)) return;
        if (!live) this.unit.getLookControl().setLookAt(this.threat.x, this.threat.y, this.threat.z);
        if (this.phase == Phase.DOWN) tickDown(now, hit);
        else tickUp(now, live, hit, sees);
    }

    private void tickRun(long now) {
        double d = this.unit.distanceToSqr(this.spot.stand());
        boolean done = this.unit.getNavigation().isDone();
        if (d < 0.2 || done && d < 1.0) {
            arrive(now);
            return;
        }
        if (now < this.phaseEnds && !done) return;
        if (now < this.phaseEnds && !this.repathed) {
            this.repathed = true;
            Path again = NavBudget.createPath(this.unit, this.spot.cell(), 0);
            if (again != null && again.canReach() && this.unit.getNavigation().moveTo(again, SPEED)) return;
        }
        this.avoid = this.spot.cell();
        this.finished = true;
    }

    /** Flanked or shot through the cover: move. Quiet for long enough: move up. False when it is on its way. */
    private boolean stillGood(long now) {
        boolean covered = FootCover.shields(this.unit.level(), this.spot, this.threat);
        boolean shotOut = this.hitsDown >= 2;
        if (!covered || shotOut) {
            if (pinned() && covered || !spend(now)) return true;
            this.avoid = this.spot.cell();
            return !relocate(false, !covered);
        }
        if (now < this.boundAt || this.phase == Phase.UP) return true;
        this.boundAt = now + 160 + this.unit.getRandom().nextInt(160);
        if (pinned() || FollowLeash.leashed(this.unit) || health() < 0.5 || pressure() > 0.35
                || Math.sqrt(this.unit.distanceToSqr(this.threat)) < FootCoverRules.BOUND_STOP || !spend(now)) return true;
        return !relocate(true, false);
    }

    private boolean relocate(boolean bound, boolean must) {
        FootCover.Found found = search(bound);
        this.avoid = null;
        if (found == null) {
            this.hitsDown = 0;
            this.finished = must;
            return must;
        }
        take(found);
        run();
        return true;
    }

    private void tickDown(long now, boolean hit) {
        if (hit) this.hitsDown++;
        if (hit) this.flat = true;
        // Lying down the head reaches forward, so give it room behind the block.
        Vec3 at = this.flat && !this.spot.high() ? this.spot.stand().subtract(
                this.spot.wall().getStepX() * 0.3, 0, this.spot.wall().getStepZ() * 0.3) : this.spot.stand();
        settle(at);
        if (this.unit.distanceToSqr(at) < 0.16) WallCover.hide(this.unit, this.spot, this.flat);
        if (now < this.phaseEnds || reloading()) return;
        if (this.spot.high() && this.spot.peek() == null) return;
        enter(Phase.UP, now, FootCoverRules.up(this.unit.getRandom().nextDouble(), pressure()));
    }

    private void tickUp(long now, boolean live, boolean hit, boolean sees) {
        if (this.spot.high()) {
            WallCover.leaveWall(this.unit);
            settle(this.spot.peek());
        } else {
            settle(this.spot.stand());
            // Over a low wall a kneeling man may already have his shot with only his head out.
            boolean kneeling = UnitStance.state(this.unit) == UnitStance.KNEEL;
            if (!kneeling || !sees) UnitStance.order(this.unit, UnitStance.Kind.STAND);
        }
        this.laneSeen |= sees;
        if (!this.laneSeen && live && (now + this.unit.getId()) % 10 == 0 && now - this.phaseBegan > 15) {
            this.laneSeen = FootCover.lane(this.unit.level(), this.unit.getEyePosition(), this.threat);
        }
        boolean ducks = hit && now - this.phaseBegan > 5;
        if (now < this.phaseEnds && !ducks && !reloading()) return;
        if (!ducks && live && !this.laneSeen && ++this.blindPeeks >= BLIND_PEEKS && !pinned()) {
            // Nothing to shoot at from here. SEM's manager flanks a target it has not seen for a while.
            this.finished = true;
            return;
        }
        if (this.laneSeen) this.blindPeeks = 0;
        this.flat = ducks || pressure() > 0.6 || health() < LOW_HEALTH;
        enter(Phase.DOWN, now, FootCoverRules.down(this.unit.getRandom().nextDouble(), ducks ? 1.0 : pressure(), health()));
    }

    /** A sidestep that keeps facing the enemy. Navigation would turn the man and stop short. */
    private void settle(Vec3 at) {
        double dx = at.x - this.unit.getX();
        double dz = at.z - this.unit.getZ();
        double d = Math.sqrt(dx * dx + dz * dz);
        double k = d < 0.05 ? 0.0 : Math.min(SIDESTEP, d) / d;
        this.unit.setDeltaMovement(dx * k, this.unit.getDeltaMovement().y, dz * k);
    }

    private boolean reloading() {
        return IGunOperator.fromLivingEntity(this.unit).getSynReloadState().getStateType().isReloading();
    }

    private double pressure() {
        return this.unit.getGenericSuppressionLevel();
    }

    private double health() {
        return this.unit.getHealth() / this.unit.getMaxHealth();
    }
}
