package com.neoalive.tacz_sewv.mixin;

import java.util.UUID;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.entity.ai.core.HullFacts;
import com.neoalive.tacz_sewv.entity.ai.plane.PlaneWeapons;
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

    /**
     * SBW fires for any mob driver whose barrel is within 4 degrees of its target. For a pilot that
     * skipped the seeker lock, the lead and the bomb sight, so the drive goal is the only trigger.
     * The same goes for a back seat holding a fixed store. Real gunner stations keep SBW's loop.
     */
    @Redirect(method = "baseTick", remap = true, at = @At(value = "INVOKE", remap = false,
            target = "Lcom/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity;vehicleShoot(Lnet/minecraft/world/entity/LivingEntity;Ljava/util/UUID;Lnet/minecraft/world/phys/Vec3;)V"))
    private void tacz_sewv$pilotFiresFromTheGoal(VehicleEntity hull, LivingEntity shooter, UUID target, Vec3 pos) {
        if (shooter instanceof AbstractUnit && HullFacts.isPlaneHull(hull) && (shooter == hull.getFirstPassenger()
                || PlaneWeapons.fixedStore(hull, hull.getSeatIndex(shooter)))) return;
        hull.vehicleShoot(shooter, target, pos);
    }
}
