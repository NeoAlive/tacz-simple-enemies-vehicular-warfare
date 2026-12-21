package com.neoalive.tacz_sewv.mixin;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.entity.vehicle.turret.VehicleTurretRuntime;
import com.atsuishio.superbwarfare.entity.vehicle.utils.VehicleWeaponUtils;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import com.neoalive.tacz_sewv.util.NpcMobility;

/**
 * Scales an AI crewed vehicle's turret slew by {@link NpcMobility}, for every turret the hull has.
 * SBW's own penalty for a knocked out turret still applies on top.
 */
@Mixin(value = VehicleWeaponUtils.class, remap = false)
public abstract class MixinVehicleTurretMobility {

    @Redirect(method = "aimTurretLocal$superbwarfare", at = @At(value = "INVOKE",
            target = "Lcom/atsuishio/superbwarfare/entity/vehicle/turret/VehicleTurretRuntime;getYawSpeed()F"))
    private float tacz_sewv$slowYaw(VehicleTurretRuntime turret, VehicleEntity vehicle,
            VehicleTurretRuntime same, float targetYaw, float targetPitch) {
        return turret.getYawSpeed() * NpcMobility.turretMultiplier(vehicle);
    }

    @Redirect(method = "aimTurretLocal$superbwarfare", at = @At(value = "INVOKE",
            target = "Lcom/atsuishio/superbwarfare/entity/vehicle/turret/VehicleTurretRuntime;getPitchSpeed()F"))
    private float tacz_sewv$slowPitch(VehicleTurretRuntime turret, VehicleEntity vehicle,
            VehicleTurretRuntime same, float targetYaw, float targetPitch) {
        return turret.getPitchSpeed() * NpcMobility.turretMultiplier(vehicle);
    }
}
