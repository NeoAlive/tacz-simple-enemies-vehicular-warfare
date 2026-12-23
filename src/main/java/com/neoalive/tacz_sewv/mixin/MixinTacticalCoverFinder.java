package com.neoalive.tacz_sewv.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.ai.tactical.TacticalCoverFinder;
import net.nekoyuni.SimpleEnemyMod.entity.ai.tactical.TacticalCoverFinder.CoverSearchResult;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.entity.ai.navigation.NavBudget;
import com.neoalive.tacz_sewv.entity.ai.support.WallCover;
import com.neoalive.tacz_sewv.util.LoadedTerrain;

@Mixin(value = TacticalCoverFinder.class, remap = false)
public abstract class MixinTacticalCoverFinder {

    @Shadow
    private static boolean isCandidateStandable(AbstractUnit unit, BlockPos spot) {
        throw new AssertionError();
    }

    @Shadow
    private static boolean isOccupiedByUnit(AbstractUnit unit, BlockPos spot) {
        throw new AssertionError();
    }

    @Inject(method = "findCoverOrEvasion", at = @At(value = "INVOKE",
            target = "Lnet/nekoyuni/SimpleEnemyMod/config/common/TacticalAiConfig;enableFallbackEvasion()Z"),
            cancellable = true)
    private static void tacz_sewv$tryNearbyWall(AbstractUnit unit, LivingEntity threat, int radius,
                                                CallbackInfoReturnable<CoverSearchResult> cir) {
        if (!WallCover.allowsAutomatic(unit)) return;
        Level level = unit.level();
        BlockPos feet = unit.blockPosition();
        Vec3 threatEye = threat.getEyePosition();
        double eyeHeight = unit.getEyeHeight();
        int range = Math.min(3, radius);
        int pathChecks = 0;
        for (BlockPos pos : BlockPos.withinManhattan(feet, range, 1, range)) {
            if (pos.distManhattan(feet) > range || !LoadedTerrain.loadedAt(level, pos)) continue;
            Vec3 eye = Vec3.atBottomCenterOf(pos).add(0, eyeHeight, 0);
            if (WallCover.findCoverWall(level, pos, eye, threatEye) == null
                    || !isCandidateStandable(unit, pos) || isOccupiedByUnit(unit, pos)) continue;
            if (!pos.equals(feet)) {
                if (pathChecks++ == 3) break;
                Path path = NavBudget.createPath(unit, pos, 0);
                if (path == null || !path.canReach()) continue;
            }
            cir.setReturnValue(CoverSearchResult.cover(pos.immutable(), 0, "nearby_wall"));
            return;
        }
    }

    @Inject(method = "isCandidateStandable", at = @At("HEAD"), cancellable = true)
    private static void tacz_sewv$skipReserved(AbstractUnit unit, BlockPos spot, CallbackInfoReturnable<Boolean> cir) {
        if (WallCover.reserved(unit, spot)) cir.setReturnValue(false);
    }

    @Inject(method = "isOccupiedByUnit", at = @At("HEAD"), cancellable = true)
    private static void tacz_sewv$reservedEvasion(AbstractUnit unit, BlockPos spot, CallbackInfoReturnable<Boolean> cir) {
        if (WallCover.reserved(unit, spot)) cir.setReturnValue(true);
    }

    // Add the preference after SEM's eligibility checks and before its reachability sort.
    @ModifyVariable(method = "evaluateCoverCandidate", at = @At("STORE"), index = 24,
            slice = @Slice(from = @At(value = "CONSTANT", args = "doubleValue=5.5")), require = 1)
    private static double tacz_sewv$preferWallCover(double score, AbstractUnit unit, LivingEntity threat,
                                                   BlockPos spot, BlockPos origin, Vec3 threatEye, boolean hardCover) {
        if (!WallCover.allowsAutomatic(unit)) return score;
        Vec3 eye = Vec3.atBottomCenterOf(spot).add(0, unit.getEyeHeight(), 0);
        return WallCover.findCoverWall(unit.level(), spot, eye, threatEye) == null ? score : score + 22;
    }
}
