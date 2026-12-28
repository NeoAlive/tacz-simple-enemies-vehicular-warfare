package com.neoalive.tacz_sewv.mixin;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.ai.tactical.TacticalCoverFinder;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.util.LoadedClip;

/**
 * SEM's cover search casts a ray between the threat and the four neighbours of every spot, twice, so one search asks
 * for the same ray up to eight times. Keep each answer for the length of the search, and read loaded chunks only.
 */
@Mixin(value = TacticalCoverFinder.class, remap = false)
public abstract class MixinSemCoverRays {

    @Unique
    private static final Map<Vec3, Boolean> sewv$rays = new HashMap<>();

    /** The threat's eyes, one end of every ray in the running search. */
    @Unique
    private static Vec3 sewv$eyes = Vec3.ZERO;

    @Inject(method = "findCoverOrEvasion", at = @At("HEAD"), require = 0)
    private static void tacz_sewv$newSearch(AbstractUnit unit, LivingEntity threat, int searchRadius,
                                            CallbackInfoReturnable<?> cir) {
        sewv$rays.clear();
        if (threat != null) sewv$eyes = threat.getEyePosition();
    }

    @Inject(method = "hasClearHardCoverAwareRay", at = @At("HEAD"), cancellable = true, require = 0)
    private static void tacz_sewv$knownRay(Level level, Vec3 from, Vec3 to, AbstractUnit unit,
                                           CallbackInfoReturnable<Boolean> cir) {
        Boolean known = sewv$rays.get(from.equals(sewv$eyes) ? to : from);
        if (known != null) cir.setReturnValue(known);
    }

    @Inject(method = "hasClearHardCoverAwareRay", at = @At("RETURN"), require = 0)
    private static void tacz_sewv$keepRay(Level level, Vec3 from, Vec3 to, AbstractUnit unit,
                                          CallbackInfoReturnable<Boolean> cir) {
        sewv$rays.put(from.equals(sewv$eyes) ? to : from, cir.getReturnValueZ());
    }

    @Redirect(method = "hasClearHardCoverAwareRay", require = 0,
            at = @At(value = "INVOKE", remap = true,
                    target = "Lnet/minecraft/world/level/Level;clip(Lnet/minecraft/world/level/ClipContext;)Lnet/minecraft/world/phys/BlockHitResult;"))
    private static BlockHitResult tacz_sewv$loadedClip(Level level, ClipContext context) {
        return LoadedClip.clip(level, context);
    }

    @Redirect(method = {"hasClearHardCoverAwareRay", "findHardBlockingCoverBlock"}, require = 0,
            at = @At(value = "INVOKE", remap = true,
                    target = "Lnet/minecraft/world/level/Level;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private static BlockState tacz_sewv$loadedBlock(Level level, BlockPos pos) {
        return LoadedClip.blockAt(level, pos);
    }
}
