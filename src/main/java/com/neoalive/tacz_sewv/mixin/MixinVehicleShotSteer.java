package com.neoalive.tacz_sewv.mixin;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.entity.ai.plane.ShotSteer;

/** The shot direction {@link ShotSteer} hands a fixed aircraft gun, by seat and by weapon name. */
@Mixin(value = VehicleEntity.class, remap = false)
public abstract class MixinVehicleShotSteer {

    @Inject(method = "getShootVec(Lnet/minecraft/world/entity/Entity;F)Lnet/minecraft/world/phys/Vec3;",
            at = @At("RETURN"), cancellable = true, remap = false)
    private void tacz_sewv$steer(Entity shooter, float partialTicks, CallbackInfoReturnable<Vec3> cir) {
        VehicleEntity self = (VehicleEntity) (Object) this;
        Vec3 aim = ShotSteer.aim(self, self.getSeatIndex(shooter));
        if (aim != null) tacz_sewv$toward(aim, self.getShootPos(shooter, partialTicks), cir);
    }

    @Inject(method = "getShootVec(Ljava/lang/String;F)Lnet/minecraft/world/phys/Vec3;",
            at = @At("RETURN"), cancellable = true, remap = false)
    private void tacz_sewv$steerNamed(String weapon, float partialTicks, CallbackInfoReturnable<Vec3> cir) {
        VehicleEntity self = (VehicleEntity) (Object) this;
        Vec3 aim = ShotSteer.aim(self, weapon);
        if (aim != null) tacz_sewv$toward(aim, self.getShootPos(weapon, partialTicks), cir);
    }

    @Unique
    private static void tacz_sewv$toward(Vec3 aim, Vec3 muzzle, CallbackInfoReturnable<Vec3> cir) {
        Vec3 line = aim.subtract(muzzle);
        if (line.lengthSqr() > 1.0E-6) cir.setReturnValue(line.normalize());
    }
}
