package com.neoalive.tacz_sewv.mixin;

import net.nekoyuni.SimpleEnemyMod.config.common.TacticalAiConfig;
import net.nekoyuni.SimpleEnemyMod.entity.ai.goals.SeekCoverGoal;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.util.SoldierState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import com.neoalive.tacz_sewv.config.EasyMode;
import com.neoalive.tacz_sewv.entity.ai.support.WallCover;

/**
 * SEM cover search integration.
 */
@Mixin(SeekCoverGoal.class)
public abstract class MixinSemCoverEasy {

    @Shadow(remap = false)
    @Final
    private AbstractUnit unit;

    // SEM can enter SEEK_COVER without acquiring or refreshing the movement lock.
    @Redirect(method = "canUse",
            at = @At(value = "INVOKE", target = "Lnet/nekoyuni/SimpleEnemyMod/entity/unit/AbstractUnit;isMovementLockedByManager()Z",
                    remap = false))
    private boolean tacz_sewv$allowCoverSearch(AbstractUnit candidate) {
        return candidate.isMovementLockedByManager()
                || (WallCover.usesWallCover(candidate) && candidate.getSoldierState() == SoldierState.SEEK_COVER);
    }

    @Redirect(method = "*",
            at = @At(value = "INVOKE",
                    target = "Lnet/nekoyuni/SimpleEnemyMod/config/common/TacticalAiConfig;coverSearchCooldownTicks()I"),
            remap = false, require = 0)
    private int tacz_sewv$easyCoverCooldown() {
        int base = TacticalAiConfig.coverSearchCooldownTicks();
        return EasyMode.timid(this.unit) ? Math.max(1, base / 2) : base;
    }
}
