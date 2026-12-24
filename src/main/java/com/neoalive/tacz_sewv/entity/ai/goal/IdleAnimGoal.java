package com.neoalive.tacz_sewv.entity.ai.goal;

import java.util.EnumSet;

import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.entity.ai.support.IdleAnim;
import com.neoalive.tacz_sewv.entity.ai.support.IdleClips;
import com.neoalive.tacz_sewv.entity.ai.support.UnitStance;

/**
 * Starts and ends a calm idle. Two instances sit at priority 6, under SEM's combat and order goals:
 * one holds MOVE and LOOK so SEM's stroll and patrol (7) and look goals (8, 9) wait, the other holds
 * nothing and serves units whose MOVE a higher goal keeps while they stand still (a squad member at
 * its slot, a PMC following a player who stopped). Any movement ends that one.
 */
public class IdleAnimGoal extends Goal {
    private static final int STILL_TICKS = 60;
    private static final double MOVED = 0.35;
    private static final float START_CHANCE = 0.35F;
    /** Share of halts spent on an idle. It keeps MOVE, so any more and SEM's stroll starves. */
    private static final float HALT_CHANCE = 0.25F;

    private final AbstractUnit unit;
    private final boolean ownsMove;
    private Vec3 lastPos;
    private long stillSince;
    /** This halt had its roll. Only a walk earns the next one. */
    private boolean rolled;
    private Vec3 startPos;
    private ItemStack startItem = ItemStack.EMPTY;
    private Object startOrder;
    private long holdUntil;

    public IdleAnimGoal(AbstractUnit unit, boolean ownsMove) {
        this.unit = unit;
        this.ownsMove = ownsMove;
        this.setFlags(ownsMove ? EnumSet.of(Flag.MOVE, Flag.LOOK) : EnumSet.noneOf(Flag.class));
    }

    @Override
    public boolean canUse() {
        if (this.unit.level().isClientSide || IdleAnim.playing(this.unit)) return false;
        long now = this.unit.level().getGameTime();
        Vec3 pos = this.unit.position();
        if (this.lastPos == null || horizontal(pos, this.lastPos) > 0.05) {
            this.stillSince = now;
            this.rolled = false;
        }
        this.lastPos = pos;
        if (now - this.stillSince < STILL_TICKS || now < IdleAnim.nextTry(this.unit)) return false;
        if (!IdleAnim.calm(this.unit) || !IdleAnim.eligible(this.unit)) return false;
        if (!this.unit.getNavigation().isDone()) return false;
        if (this.ownsMove == higherMoveRunning()) return false;
        if (!this.ownsMove) return this.unit.getRandom().nextFloat() < START_CHANCE;
        if (this.rolled) return false;
        this.rolled = true;
        return this.unit.getRandom().nextFloat() < HALT_CHANCE;
    }

    @Override
    public void start() {
        ItemStack main = this.unit.getMainHandItem();
        byte clip = IdleClips.pick(IdleAnim.pistol(main), this.unit.getRandom().nextFloat());
        IdleAnim.start(this.unit, clip);
        long now = this.unit.level().getGameTime();
        this.holdUntil = now + IdleAnim.inTicks(clip) + IdleClips.hold(clip, this.unit.getRandom().nextFloat());
        this.startPos = this.unit.position();
        this.startItem = main.copy();
        this.startOrder = this.unit instanceof PmcUnitEntity pmc ? pmc.getOrder() : null;
        if (this.ownsMove) this.unit.getNavigation().stop();
    }

    @Override
    public boolean canContinueToUse() {
        if (!IdleAnim.playing(this.unit)) return false;
        if (!UnitStance.footed(this.unit)) {
            IdleAnim.abort(this.unit);
            return false;
        }
        if (interrupted()) {
            IdleAnim.stop(this.unit, true);
        } else if (!IdleAnim.exiting(this.unit) && this.unit.level().getGameTime() >= this.holdUntil) {
            IdleAnim.stop(this.unit, false);
        }
        return true;
    }

    @Override
    public void tick() {
        if (!IdleAnim.exiting(this.unit)) IdleAnim.touch(this.unit);
    }

    @Override
    public void stop() {
        // Preempted by an order or a fight: the exit plays on, driven by IdleAnim.tick.
        if (IdleAnim.playing(this.unit)) IdleAnim.stop(this.unit, true);
        this.stillSince = this.unit.level().getGameTime();
    }

    private boolean interrupted() {
        if (!IdleAnim.calm(this.unit) || !IdleAnim.eligible(this.unit)) return true;
        if (horizontal(this.unit.position(), this.startPos) > MOVED) return true;
        if (!this.ownsMove && !this.unit.getNavigation().isDone()) return true;
        if (!ItemStack.isSameItem(this.unit.getMainHandItem(), this.startItem)) return true;
        return this.unit instanceof PmcUnitEntity pmc && pmc.getOrder() != this.startOrder;
    }

    private boolean higherMoveRunning() {
        for (WrappedGoal g : this.unit.goalSelector.getAvailableGoals()) {
            if (g.isRunning() && g.getGoal() != this && g.getPriority() < 6 && g.getFlags().contains(Flag.MOVE)) {
                return true;
            }
        }
        return false;
    }

    private static double horizontal(Vec3 a, Vec3 b) {
        double dx = a.x - b.x, dz = a.z - b.z;
        return Math.sqrt(dx * dx + dz * dz);
    }
}
