package com.neoalive.tacz_sewv.mixin;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.world.damagesource.DamageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.neoalive.tacz_sewv.util.vehiclemelee.MobMelee;

/**
 * Mob melee against hulls, applied to the damage SBW computed and just before it is used. It rewrites
 * the local and not the {@code compute} call, because Frontline Combat Pack and Doggie's New Vehicle
 * both redirect that call and only one redirect can own it ({@link MixinVehicleDamageRedirect}).
 */
@Mixin(VehicleEntity.class)
public abstract class MixinVehicleMobMelee {

    // Float locals in hurt: 0 is the raw amount, 1 the computed one.
    @ModifyVariable(method = "hurt", at = @At(value = "INVOKE", remap = false,
            target = "Lcom/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity;setCrash(Z)V"),
            ordinal = 1, require = 0)
    private float tacz_sewv$mobMelee(float computed, DamageSource source) {
        return MobMelee.damage((VehicleEntity) (Object) this, source, computed);
    }

    @Inject(method = "baseTick", at = @At("TAIL"))
    private void tacz_sewv$claws(CallbackInfo ci) {
        MobMelee.tickHull((VehicleEntity) (Object) this);
    }
}
