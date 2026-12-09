package com.neoalive.tacz_sewv.mixin;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.entity.ai.plane.ShotSteer;

/** The shot direction {@link ShotSteer} hands a fixed aircraft gun for the length of one shot. */
@Mixin(value = VehicleEntity.class, remap = false)
public abstract class MixinVehicleShotSteer {

    @Inject(method = "getShootVec(Lnet/minecraft/world/entity/Entity;F)Lnet/minecraft/world/phys/Vec3;",
            at = @At("RETURN"), cancellable = true, remap = false)
    private void tacz_sewv$steer(Entity shooter, float partialTicks, CallbackInfoReturnable<Vec3> cir) {
        Vec3 dir = ShotSteer.override((VehicleEntity) (Object) this);
        if (dir != null) cir.setReturnValue(dir);
    }
}
