package com.neoalive.tacz_sewv.entity.ai.goal;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.ai.orders.OrderType;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.entity.ai.navigation.NavBudget;
import com.neoalive.tacz_sewv.entity.ai.support.FormationSubjects;
import com.neoalive.tacz_sewv.entity.ai.support.IdleAnim;
import com.neoalive.tacz_sewv.entity.ai.support.OrderStandDown;
import com.neoalive.tacz_sewv.entity.ai.support.PmcDownedSupport;
import com.neoalive.tacz_sewv.fob.FobCamp;
import com.neoalive.tacz_sewv.fob.FobInstance;
import com.neoalive.tacz_sewv.fob.FobSupport;

/**
 * Off duty at the FOB: walk to a campfire, a slab or a few mates, stay a while, then go somewhere else.
 * Runs only under FOB command with no alarm, and gives way to every goal above priority 4.
 */
public class FobCampGoal extends Goal {
    private static final double WALK_SPEED = 0.7, STEP = 0.08;
    /** Beyond the master area a stationed unit still comes home, but not from across the map. */
    private static final double HOME_RANGE = 32.0;
    private static final int WALK_LIMIT = 1200, SETTLE_TICKS = 12, SETTLE_LIMIT = 80, AVOID_TICKS = 2400;

    private final PmcUnitEntity unit;
    /** Spots this unit could not reach, with the time to try again. */
    private final Map<BlockPos, Long> avoid = new HashMap<>();
    @Nullable
    private FobInstance fob;
    @Nullable
    private FobCamp.Seat seat;
    @Nullable
    private Path path;
    private long nextTry, began, arrived, leaveAt;
    private boolean walking, seated;

    public FobCampGoal(PmcUnitEntity unit) {
        this.unit = unit;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        if (!FobSupport.isStamped(this.unit) || !(this.unit.level() instanceof ServerLevel level)) return false;
        long now = level.getGameTime();
        if (now < this.nextTry && this.nextTry - now < AVOID_TICKS) return false;
        this.nextTry = now + 40 + this.unit.getRandom().nextInt(40);
        this.fob = FobSupport.fobForEntity(this.unit, level);
        if (!offDuty()) return false;
        if (this.unit.getOrder() != OrderType.FREE_FIRE) {
            if (!FobSupport.ignoresSemOrder(this.unit)) return false;
            FormationSubjects.onDowned(this.unit);
            OrderStandDown.toIdle(this.unit);
        }
        this.avoid.values().removeIf(t -> t <= now || t - now > AVOID_TICKS);
        // A slab out of reach, on a roof say, must not leave him standing alone.
        return claim(level, now, true) || claim(level, now, false);
    }

    private boolean claim(ServerLevel level, long now, boolean objects) {
        this.seat = this.fob.camp.pick(level, this.fob, this.unit, objects, this.avoid::containsKey);
        if (this.seat == null) return false;
        this.path = NavBudget.createPath(this.unit, this.seat.walkTo(), 0);
        if (this.path != null && this.path.canReach()) return true;
        avoidSeat(now);
        this.seat = null;
        return false;
    }

    private void avoidSeat(long now) {
        this.avoid.put(this.seat.walkTo(), now + AVOID_TICKS);
        for (BlockPos p : this.seat.blocks()) this.avoid.put(p, now + AVOID_TICKS);
    }

    private boolean offDuty() {
        if (this.fob == null || !this.fob.fobCommandActive || this.fob.scrambleActive) return false;
        if (!this.fob.assignedLiving.contains(this.unit.getUUID())) return false;
        if (this.unit.isPassenger() || PmcDownedSupport.isDowned(this.unit) || !IdleAnim.calm(this.unit)) return false;
        double range = FobSupport.masterSize() / 2.0 + HOME_RANGE;
        BlockPos home = this.fob.commandPos;
        return this.unit.distanceToSqr(home.getX(), this.unit.getY(), home.getZ()) < range * range
                && !OrderStandDown.hasStandingTask(this.unit);
    }

    @Override
    public void start() {
        long now = this.unit.level().getGameTime();
        this.began = now;
        this.arrived = -1L;
        this.seated = false;
        this.fob.camp.touch(this.unit.getUUID(), this.seat, now);
        this.walking = false;
        if (posing()) IdleAnim.stop(this.unit, false);
    }

    @Override
    public boolean canContinueToUse() {
        return this.seat != null && this.unit.getOrder() == OrderType.FREE_FIRE && offDuty()
                && this.fob == FobSupport.fobForEntity(this.unit, this.unit.level());
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void tick() {
        if (this.seat == null || !(this.unit.level() instanceof ServerLevel level)) return;
        long now = level.getGameTime();
        this.fob.camp.touch(this.unit.getUUID(), this.seat, now);
        if (now % 20 == 0 && !FobCamp.valid(level, this.seat)) {
            leave();
            return;
        }
        Vec3 at = this.seat.at();
        double dx = at.x - this.unit.getX(), dz = at.z - this.unit.getZ(), d = Math.sqrt(dx * dx + dz * dz);
        if (!this.walking) {
            // Let a standing idle put the gun back up first.
            if (posing()) return;
            this.walking = true;
            this.unit.getNavigation().moveTo(this.path, WALK_SPEED);
            return;
        }
        if (this.arrived < 0) {
            if (this.unit.getNavigation().isDone()) {
                if (d < 1.6 && Math.abs(at.y - this.unit.getY()) < 1.0) {
                    this.arrived = now;
                    boolean object = this.seat.clip() != IdleAnim.NONE;
                    this.leaveAt = now + (object ? 1200 : 600) + this.unit.getRandom().nextInt(object ? 2400 : 1200);
                } else {
                    giveUp(now);
                }
            } else if (now - this.began > WALK_LIMIT) {
                giveUp(now);
            }
            return;
        }
        double k = d < 0.03 ? 0.0 : Math.min(STEP, d) / d;
        this.unit.setDeltaMovement(dx * k, this.unit.getDeltaMovement().y, dz * k);
        this.unit.setYRot(this.seat.yaw());
        this.unit.setYBodyRot(this.seat.yaw());
        this.unit.setYHeadRot(this.seat.yaw());
        if (now >= this.leaveAt) {
            leave();
        } else if (this.seat.clip() != IdleAnim.NONE) {
            pose(now, d);
        }
    }

    private boolean posing() {
        return IdleAnim.playing(this.unit) && !IdleAnim.commander(IdleAnim.clip(this.unit));
    }

    private void pose(long now, double d) {
        if (this.seated) {
            if (IdleAnim.clip(this.unit) == this.seat.clip() && !IdleAnim.exiting(this.unit)) IdleAnim.touch(this.unit);
            else leave();
        } else if (now - this.arrived >= SETTLE_TICKS && d < 0.1 && !IdleAnim.playing(this.unit) && IdleAnim.eligible(this.unit)) {
            IdleAnim.start(this.unit, this.seat.clip());
            this.seated = true;
        } else if (now - this.arrived > SETTLE_LIMIT) {
            giveUp(now);
        }
    }

    private void giveUp(long now) {
        avoidSeat(now);
        leave();
    }

    /** Ends the stay. The goal stops on its next check. */
    private void leave() {
        this.fob.camp.release(this.unit.getUUID());
        this.seat = null;
    }

    @Override
    public void stop() {
        if (this.seat != null) leave();
        this.path = null;
        this.unit.getNavigation().stop();
        if (IdleAnim.camp(IdleAnim.clip(this.unit))) IdleAnim.stop(this.unit, !IdleAnim.calm(this.unit));
        this.nextTry = this.unit.level().getGameTime() + 20 + this.unit.getRandom().nextInt(80);
    }
}
