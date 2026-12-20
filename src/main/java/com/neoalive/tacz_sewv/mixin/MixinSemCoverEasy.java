package com.neoalive.tacz_sewv.mixin;

import net.minecraft.core.BlockPos;
import net.nekoyuni.SimpleEnemyMod.config.common.TacticalAiConfig;
import net.nekoyuni.SimpleEnemyMod.entity.ai.goals.SeekCoverGoal;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.util.SoldierState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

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

    @Shadow(remap = false)
    private BlockPos targetPosition;

    @Shadow(remap = false)
    private boolean targetIsCover;

    @Inject(method = "canUse", at = @At("HEAD"), cancellable = true)
    private void tacz_sewv$stayInCover(CallbackInfoReturnable<Boolean> cir) {
        if (WallCover.committed(unit)) cir.setReturnValue(false);
    }

    @Inject(method = "canUse", at = @At("RETURN"), cancellable = true)
    private void tacz_sewv$reserve(CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ() && targetIsCover && !WallCover.of(unit).seek(unit, targetPosition)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "hasReachedTarget", at = @At("RETURN"), cancellable = true, remap = false)
    private void tacz_sewv$reachWall(CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ() && targetIsCover && !targetPosition.equals(unit.blockPosition())
                && WallCover.besideWall(unit.level(), targetPosition)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "stop", at = @At("TAIL"))
    private void tacz_sewv$finishSeek(CallbackInfo ci) {
        WallCover.of(unit).finishSeek(unit);
    }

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
