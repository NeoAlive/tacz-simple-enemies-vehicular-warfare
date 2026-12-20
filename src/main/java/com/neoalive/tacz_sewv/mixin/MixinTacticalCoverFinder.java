package com.neoalive.tacz_sewv.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.ai.tactical.TacticalCoverFinder;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Slice;

import com.neoalive.tacz_sewv.entity.ai.support.WallCover;

@Mixin(value = TacticalCoverFinder.class, remap = false)
public abstract class MixinTacticalCoverFinder {

    // Add the preference after SEM's eligibility checks and before its reachability sort.
    @ModifyVariable(method = "evaluateCoverCandidate", at = @At("STORE"), index = 24,
            slice = @Slice(from = @At(value = "CONSTANT", args = "doubleValue=5.5")), require = 1)
    private static double tacz_sewv$preferWallCover(double score, AbstractUnit unit, LivingEntity threat,
                                                   BlockPos spot, BlockPos origin, Vec3 threatEye, boolean hardCover) {
        if (!WallCover.usesWallCover(unit)) return score;
        Vec3 eye = Vec3.atBottomCenterOf(spot).add(0, unit.getEyeHeight(), 0);
        return WallCover.findBlockingWall(unit.level(), spot, eye, threatEye, null) == null ? score : score + 14;
    }
}
