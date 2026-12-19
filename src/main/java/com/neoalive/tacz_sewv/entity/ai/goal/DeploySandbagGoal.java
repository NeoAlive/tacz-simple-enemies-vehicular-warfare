package com.neoalive.tacz_sewv.entity.ai.goal;

import java.util.EnumSet;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.entity.ai.support.SandbagDeploy;
import com.neoalive.tacz_sewv.entity.ai.support.TrenchAnim;

/**
 * RU/US combat engineers put down sandbags on their own: up to three, with a cooldown, facing the
 * nearest known enemy. Claims no flags so the rifle goal can keep firing.
 */
public class DeploySandbagGoal extends Goal {

    private static final int SCAN_INTERVAL = 40;

    private final AbstractUnit unit;
    private int scanCooldown;

    public DeploySandbagGoal(AbstractUnit unit) {
        this.unit = unit;
        this.setFlags(EnumSet.noneOf(Flag.class));
    }

    @Override
    public boolean canUse() {
        if (this.unit.level().isClientSide()) return false;
        if (!(this.unit.level() instanceof ServerLevel level)) return false;
        if (this.unit.isPassenger() || !this.unit.onGround()) return false;
        if (TrenchAnim.busy(this.unit)) return false;
        if (!SandbagDeploy.ready(this.unit, level.getGameTime())) return false;
        if (this.scanCooldown-- > 0) return false;
        this.scanCooldown = SCAN_INTERVAL;
        return SandbagDeploy.hasThreat(level, this.unit);
    }

    @Override
    public boolean canContinueToUse() {
        return false;
    }

    @Override
    public void start() {
        if (!(this.unit.level() instanceof ServerLevel level)) return;
        float yaw = SandbagDeploy.threatYaw(level, this.unit, this.unit.getYRot());
        SandbagDeploy.place(level, this.unit, yaw);
    }
}
