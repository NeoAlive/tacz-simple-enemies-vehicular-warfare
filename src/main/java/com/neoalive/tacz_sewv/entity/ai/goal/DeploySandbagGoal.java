package com.neoalive.tacz_sewv.entity.ai.goal;

import java.util.EnumSet;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.entity.ai.support.PmcDownedSupport;
import com.neoalive.tacz_sewv.entity.ai.support.SandbagDeploy;
import com.neoalive.tacz_sewv.entity.ai.support.TrenchAnim;

/**
 * A PMC combat engineer filling a Deploy Sandbag order. Same dig clips as a foxhole: the bag is
 * placed when the out clip ends. A target interrupts the dig and the order stays until it can finish.
 */
public class DeploySandbagGoal extends Goal {

    private static final int MID_MIN_TICKS = 3 * 20;
    private static final int MID_MAX_TICKS = 10 * 20;

    private final PmcUnitEntity unit;
    private long midEnd;
    private float yaw;
    private boolean aborted;

    public DeploySandbagGoal(PmcUnitEntity unit) {
        this.unit = unit;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK, Flag.JUMP));
    }

    @Override
    public boolean canUse() {
        if (this.unit.level().isClientSide() || !this.unit.isAlive()) return false;
        if (this.unit.getVehicle() != null || !this.unit.onGround()) return false;
        if (PmcDownedSupport.isDowned(this.unit)) return false;
        if (this.unit.getTarget() != null) return false;
        if (TrenchAnim.busy(this.unit)) return false;
        return SandbagDeploy.ordered(this.unit);
    }

    @Override
    public void start() {
        long now = this.unit.level().getGameTime();
        this.midEnd = now + TrenchAnim.DIG_IN_TICKS
                + MID_MIN_TICKS + this.unit.getRandom().nextInt(MID_MAX_TICKS - MID_MIN_TICKS + 1);
        this.yaw = SandbagDeploy.orderYaw(this.unit);
        this.aborted = false;
        this.unit.getNavigation().stop();
        TrenchAnim.startDig(this.unit);
    }

    @Override
    public boolean canContinueToUse() {
        long stopped = this.unit.getEntityData().get(TrenchAnim.DIG_STOPPED);
        return this.unit.isAlive()
                && (stopped < 0 || this.unit.level().getGameTime() < stopped + TrenchAnim.DIG_OUT_TICKS);
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void tick() {
        this.unit.getNavigation().stop();
        this.unit.setYRot(this.yaw);
        this.unit.yBodyRot = this.yaw;
        this.unit.yHeadRot = this.yaw;
        if (this.unit.getEntityData().get(TrenchAnim.DIG_STOPPED) >= 0) return;
        if (this.unit.getTarget() != null || this.unit.isPassenger()) {
            this.aborted = true;
            TrenchAnim.stopDig(this.unit);
        } else if (this.unit.level().getGameTime() >= this.midEnd) {
            TrenchAnim.stopDig(this.unit);
        }
    }

    @Override
    public void stop() {
        boolean finished = !this.aborted && this.unit.isAlive()
                && this.unit.getEntityData().get(TrenchAnim.DIG_STOPPED) >= 0;
        TrenchAnim.clearDig(this.unit);
        if (!finished || !(this.unit.level() instanceof ServerLevel level)) return;
        if (SandbagDeploy.place(level, this.unit, this.yaw)) SandbagDeploy.clearOrder(this.unit);
    }
}
