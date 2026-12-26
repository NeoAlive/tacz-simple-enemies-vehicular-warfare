package com.neoalive.tacz_sewv.mixin;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.control.LookControl;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.entity.ai.core.gunnery.GunReach;

/**
 * Keeps the pitch the hull laid a port gunner to. SBW reads his look at the end of the tick, after
 * this reset has levelled it, so every shot from a gunship left flat. An idle look goal levels it
 * too, so with a target the hull alone turns him.
 */
@Mixin(LookControl.class)
public abstract class MixinLookControlPort {

    @Shadow @Final protected Mob mob;

    @Inject(method = "resetXRotOnTick", at = @At("HEAD"), cancellable = true)
    private void tacz_sewv$keepPortPitch(CallbackInfoReturnable<Boolean> cir) {
        if (tacz_sewv$portGunner()) cir.setReturnValue(false);
    }

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void tacz_sewv$hullLaysPort(CallbackInfo ci) {
        if (this.mob.getTarget() != null && tacz_sewv$portGunner()) ci.cancel();
    }

    @Unique
    private boolean tacz_sewv$portGunner() {
        return this.mob instanceof AbstractUnit && this.mob.getVehicle() instanceof VehicleEntity hull
                && GunReach.isPort(hull, hull.getSeatIndex(this.mob)) && hull.hasWeapon(hull.getSeatIndex(this.mob));
    }
}
