package com.neoalive.tacz_sewv.entity.ai.goal;

import java.util.EnumSet;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.crew.CrewRadio;
import com.neoalive.tacz_sewv.entity.ai.support.DigFoxholeSupport;
import com.neoalive.tacz_sewv.entity.ai.support.SandbagDeploy;
import com.neoalive.tacz_sewv.entity.ai.support.TrenchAnim;

/**
 * One fortification for a Combat Engineer, played as {@code digging_in}, then {@code digging_mid} for 3 to
 * 10 s, then {@code digging_out}. A coin flip picks a foxhole or a sandbag; the block or structure is
 * placed when the out clip ends, so the unit is never dropped mid clip. A target interrupts the dig
 * and nothing is placed; the engineer may try again later.
 * Gates: lifetime dig flag, 15&nbsp;s age, inverted SBW container clearance, no fortification within
 * {@link DigFoxholeSupport#CLEARANCE_RADIUS}.
 */
public class DigFoxholeGoal extends Goal {

    private static final int MIN_AGE_TICKS = 15 * 20;
    private static final int SCAN_INTERVAL = 40;
    private static final int MID_MIN_TICKS = 3 * 20;
    private static final int MID_MAX_TICKS = 10 * 20;

    private final AbstractUnit unit;
    private int scanCooldown;
    private long midEnd;
    private float yaw;
    private boolean aborted;
    private boolean sandbag;

    public DigFoxholeGoal(AbstractUnit unit) {
        this.unit = unit;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK, Flag.JUMP));
    }

    @Override
    public boolean canUse() {
        if (this.unit.level().isClientSide()) return false;
        if (!SewvConfig.COMBAT_ENGINEER_DIG_ENABLED.get()) return false;
        if (!(this.unit.level() instanceof ServerLevel level)) return false;
        if (DigFoxholeSupport.hasDug(this.unit)) return false;
        if (this.unit.tickCount < MIN_AGE_TICKS) return false;
        if (this.unit.getTarget() != null || this.unit.isPassenger() || !this.unit.onGround()) return false;
        if (TrenchAnim.busy(this.unit)) return false;
        if (this.scanCooldown-- > 0) return false;
        this.scanCooldown = SCAN_INTERVAL;

        BlockPos footing = this.unit.blockPosition().below();
        return DigFoxholeSupport.isGroundEligible(level, footing)
                && !DigFoxholeSupport.hasNearbyFortification(level, footing, DigFoxholeSupport.CLEARANCE_RADIUS);
    }

    @Override
    public void start() {
        long now = this.unit.level().getGameTime();
        this.midEnd = now + TrenchAnim.DIG_IN_TICKS
                + MID_MIN_TICKS + this.unit.getRandom().nextInt(MID_MAX_TICKS - MID_MIN_TICKS + 1);
        this.aborted = false;
        this.sandbag = this.unit.getRandom().nextBoolean();
        this.yaw = this.unit.getYRot();
        if (this.sandbag && this.unit.level() instanceof ServerLevel level) {
            this.yaw = SandbagDeploy.threatYaw(level, this.unit, this.yaw);
            if (SandbagDeploy.spot(level, this.unit, this.yaw) == null) this.sandbag = false;
        }
        this.unit.getNavigation().stop();
        TrenchAnim.startDig(this.unit);
        CrewRadio.speakUnit(this.unit, CrewRadio.Line.UNIT_DIG);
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
        if (this.sandbag) {
            if (SandbagDeploy.place(level, this.unit, this.yaw)) DigFoxholeSupport.markDug(this.unit);
            return;
        }
        DigFoxholeSupport.place(level, this.unit);
    }
}
