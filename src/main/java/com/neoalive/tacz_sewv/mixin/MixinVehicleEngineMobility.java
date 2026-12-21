package com.neoalive.tacz_sewv.mixin;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.physics.VehiclePhysics;
import kotlin.jvm.functions.Function0;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import com.neoalive.tacz_sewv.util.NpcMobility;

/**
 * Scales an AI crewed ground hull's throttle by {@link NpcMobility} (health and addon speed caps).
 *
 * <p>{@code control} reads the keys through {@code keyThrottle} three times: steering first, then the
 * wheeled throttle, then the tracked one. Only the two throttle reads are scaled. A partial
 * throttle lowers the drive force, and with it the speed the hull settles at.
 */
@Mixin(value = VehiclePhysics.class, remap = false)
public abstract class MixinVehicleEngineMobility {

    @Shadow
    private float keyThrottle(boolean forward, boolean backward) {
        throw new AssertionError();
    }

    @Redirect(method = "control", at = @At(value = "INVOKE", ordinal = 1,
            target = "Lcom/atsuishio/superbwarfare/physics/VehiclePhysics;keyThrottle(ZZ)F"))
    private float tacz_sewv$slowWheels(VehiclePhysics self, boolean forward, boolean backward,
            VehicleEntity vehicle, Function0<?> legacy) {
        return this.keyThrottle(forward, backward) * NpcMobility.driveMultiplier(vehicle);
    }

    @Redirect(method = "control", at = @At(value = "INVOKE", ordinal = 2,
            target = "Lcom/atsuishio/superbwarfare/physics/VehiclePhysics;keyThrottle(ZZ)F"))
    private float tacz_sewv$slowTracks(VehiclePhysics self, boolean forward, boolean backward,
            VehicleEntity vehicle, Function0<?> legacy) {
        return this.keyThrottle(forward, backward) * NpcMobility.driveMultiplier(vehicle);
    }
}
