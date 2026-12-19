package com.neoalive.tacz_sewv.mixin.tripod;

import java.lang.reflect.Field;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.compat.TripodCompat;

/**
 * Fallback hull hits for Xiaoxiang builds whose {@code trace} still scans {@code LivingEntity}
 * alone ({@link TripodCompat#heatRayHullHits}). 0.0.213 already hurts vehicles itself; that
 * path is scaled on the hull by {@link TripodCompat#scaleHullHeatRay} instead. Hooked at
 * {@code trace} RETURN, the one place that has the beam's exact segment for this tick.
 *
 * <p>{@code owner} is read reflectively: its type ({@code TripodEntity}) is not on the compile
 * classpath, so a {@code @Shadow} cannot name it.
 */
@Pseudo
@Mixin(targets = "com.xiaoxiang.tripod.entity.locomotion.TripodHeatRay", remap = false)
public abstract class MixinTripodHeatRay {

    @Unique
    private static Field tacz_sewv$owner;
    @Unique
    private static boolean tacz_sewv$ownerResolved;

    @Inject(method = "trace", at = @At("RETURN"), remap = false)
    private void tacz_sewv$burnHulls(Vec3 start, Vec3 dir, int beam, CallbackInfoReturnable<Vec3> cir) {
        if (!tacz_sewv$ownerResolved) {
            tacz_sewv$ownerResolved = true;
            try {
                tacz_sewv$owner = getClass().getDeclaredField("owner");
                tacz_sewv$owner.setAccessible(true);
            } catch (Throwable renamed) {
                tacz_sewv$owner = null;
            }
        }
        if (tacz_sewv$owner == null || cir.getReturnValue() == null) return;
        try {
            if (tacz_sewv$owner.get(this) instanceof Entity tripod) {
                TripodCompat.heatRayHullHits(tripod, start, cir.getReturnValue(), beam);
            }
        } catch (IllegalAccessException unreachable) {
            // setAccessible succeeded above.
        }
    }
}
