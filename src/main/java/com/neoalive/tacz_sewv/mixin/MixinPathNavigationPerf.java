package com.neoalive.tacz_sewv.mixin;

import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.pathfinder.Path;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.debug.BattlePerf;

/** Times infantry path searches for {@link BattlePerf}. */
@Mixin(PathNavigation.class)
public abstract class MixinPathNavigationPerf {

    @Shadow @Final protected Mob mob;

    @Unique private long tacz_sewv$searchStart;

    @Inject(method = "createPath(Ljava/util/Set;IZIF)Lnet/minecraft/world/level/pathfinder/Path;", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/pathfinder/PathFinder;findPath(Lnet/minecraft/world/level/PathNavigationRegion;Lnet/minecraft/world/entity/Mob;Ljava/util/Set;FIF)Lnet/minecraft/world/level/pathfinder/Path;"))
    private void tacz_sewv$searchBegins(Set<BlockPos> targets, int offset, boolean up, int accuracy, float range,
                                        CallbackInfoReturnable<Path> cir) {
        if (BattlePerf.recording()) this.tacz_sewv$searchStart = System.nanoTime();
    }

    @Inject(method = "createPath(Ljava/util/Set;IZIF)Lnet/minecraft/world/level/pathfinder/Path;", require = 0,
            at = @At("RETURN"))
    private void tacz_sewv$searchEnds(Set<BlockPos> targets, int offset, boolean up, int accuracy, float range,
                                      CallbackInfoReturnable<Path> cir) {
        if (!BattlePerf.recording()) return;
        if (this.tacz_sewv$searchStart != 0L) {
            BattlePerf.search(this.mob, cir.getReturnValue(), System.nanoTime() - this.tacz_sewv$searchStart);
            this.tacz_sewv$searchStart = 0L;
        } else if (cir.getReturnValue() != null) {
            BattlePerf.reused(this.mob);
        }
    }
}
