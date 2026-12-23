package com.neoalive.tacz_sewv.mixin;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import com.neoalive.tacz_sewv.entity.ai.core.gunnery.GunReach;

/**
 * A firing port shoots where its gunner looks. SBW points him eye to eye with the target, then asks
 * for 4 degrees between the barrel and the target's centre seen from the port. Close in those never
 * agree and he holds fire, so a unit is laid from the port itself.
 */
@Mixin(value = VehicleEntity.class, priority = 900)
public abstract class MixinVehiclePortAim {

    @Redirect(method = "baseTick", require = 0,
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Mob;lookAt(Lnet/minecraft/world/entity/Entity;FF)V"))
    private void tacz_sewv$layFromPort(Mob mob, Entity target, float maxYaw, float maxPitch) {
        VehicleEntity hull = (VehicleEntity) (Object) this;
        if (!(mob instanceof AbstractUnit) || !GunReach.isPort(hull, hull.getSeatIndex(mob))) {
            mob.lookAt(target, maxYaw, maxPitch);
            return;
        }
        Vec3 to = target.getBoundingBox().getCenter().subtract(hull.getShootPos((LivingEntity) mob, 1.0F));
        float yaw = (float) Math.toDegrees(Math.atan2(-to.x, to.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(to.y, to.horizontalDistance()));
        mob.setYRot(Mth.approachDegrees(mob.getYRot(), yaw, maxYaw));
        mob.setXRot(Mth.approachDegrees(mob.getXRot(), pitch, maxPitch));
        mob.setYHeadRot(mob.getYRot());
    }
}
