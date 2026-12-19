package com.neoalive.tacz_sewv.mixin.tripod;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.compat.TripodDurability;

/**
 * Tripod Invasion shield retune ({@link TripodDurability}). Capacity 48000 is a literal in
 * tick, load, save and the boss bar, so every copy is rewritten. Hit size is scaled on the
 * six-arg {@code impact} every overload funnels into. Regen is scaled on the way out of
 * {@code regenPerTick}.
 */
@Pseudo
@Mixin(targets = "com.xiaoxiang.tripod.shield.TripodShield", remap = false)
public abstract class MixinTripodShield {

    @ModifyConstant(method = {
            "<init>", "tick", "save", "load", "updateBoss",
            "impact(Ljava/lang/Object;DLnet/minecraft/world/phys/Vec3;D"
                    + "Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/entity/Entity;)Z"
    }, constant = @Constant(floatValue = TripodDurability.VANILLA_SHIELD), remap = false)
    private float tacz_sewv$shieldCap(float original) {
        return TripodDurability.shieldCap(original);
    }

    @ModifyVariable(
            method = "impact(Ljava/lang/Object;DLnet/minecraft/world/phys/Vec3;D"
                    + "Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/entity/Entity;)Z",
            at = @At("HEAD"), argsOnly = true, ordinal = 0, remap = false)
    private double tacz_sewv$scaleShieldHit(double amount) {
        return TripodDurability.shieldHit(amount);
    }

    @Inject(method = "regenPerTick", at = @At("RETURN"), cancellable = true, remap = false)
    private void tacz_sewv$slowerRegen(CallbackInfoReturnable<Float> cir) {
        cir.setReturnValue(TripodDurability.regen(cir.getReturnValue()));
    }
}
