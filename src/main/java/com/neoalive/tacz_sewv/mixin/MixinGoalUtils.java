package com.neoalive.tacz_sewv.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.util.GoalUtils;
import net.minecraft.world.level.pathfinder.BlockPathTypes;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Vanilla's random destinations refuse any spot with a path cost. Units pay one on open ground so they prefer
 * trenches ({@code TrenchPathTypes.OPEN_GROUND_MALUS}), which left every stroll and patrol with nowhere to go.
 */
@Mixin(GoalUtils.class)
public abstract class MixinGoalUtils {

    @Inject(method = "hasMalus", at = @At("RETURN"), cancellable = true)
    private static void tacz_sewv$openGroundIsFine(PathfinderMob mob, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ() && mob instanceof AbstractUnit
                && WalkNodeEvaluator.getBlockPathTypeStatic(mob.level(), pos.mutable()) == BlockPathTypes.WALKABLE) {
            cir.setReturnValue(false);
        }
    }
}
