package com.neoalive.tacz_sewv.mixin;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.world.damagesource.DamageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import com.neoalive.tacz_sewv.compat.TripodCompat;

/**
 * Xiaoxiang 0.0.213 burns hulls at {@code vehicleHeatRayDamageMultiplier} (32 by default).
 * Two beams then kill a T-90 in half a second. {@link TripodCompat#scaleHullHeatRay} rewrites
 * that hit to the retuned multiplier. HEAD {@code @ModifyVariable}, same shape as
 * {@link MixinVehicleEasyDamage}, so it still runs when DNV skips the damage redirect.
 */
@Mixin(VehicleEntity.class)
public abstract class MixinVehicleTripodHeatRay {

    @ModifyVariable(method = "hurt", at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 0)
    private float tacz_sewv$scaleTripodHeatRay(float amount, DamageSource source) {
        VehicleEntity hull = (VehicleEntity) (Object) this;
        if (hull.level().isClientSide()) return amount;
        return TripodCompat.scaleHullHeatRay(source, amount);
    }
}
