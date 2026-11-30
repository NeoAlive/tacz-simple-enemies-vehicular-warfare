package com.neoalive.tacz_sewv.mixin.perf;

import com.atsuishio.superbwarfare.client.renderer.entity.GeoVehicleRenderer;
import com.atsuishio.superbwarfare.client.renderer.entity.VehicleRenderer;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.client.renderer.culling.Frustum;
import net.nekoyuni.SimpleEnemyMod.client.system.ClientGlowManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.client.perf.ClientPerfCounters;
import com.neoalive.tacz_sewv.client.perf.IVehicleSeen;
import com.neoalive.tacz_sewv.client.perf.VehicleClientLod;
import com.neoalive.tacz_sewv.compat.embeddium.EmbeddiumCompat;
import com.neoalive.tacz_sewv.config.PerfFlags;

/**
 * SBW's renderers run their own distance and frustum test and never call super, so Embeddium's
 * occlusion check never reaches a hull. Adds it after SBW's answer, and stamps the hull as drawn
 * for {@link VehicleClientLod}. The Embeddium test reads the culling box, so it waits for the full
 * box ({@code vehicleCullingBox}); the vanilla one would hide turrets.
 */
@Mixin(value = {GeoVehicleRenderer.class, VehicleRenderer.class}, remap = false)
public abstract class MixinVehicleRendererCull {

    @Inject(
            method = "shouldRender(Lcom/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity;Lnet/minecraft/client/renderer/culling/Frustum;DDD)Z",
            at = @At("RETURN"),
            cancellable = true,
            remap = false,
            require = 0)
    private void tacz_sewv$occlusionCull(VehicleEntity vehicle, Frustum frustum, double camX, double camY,
                                         double camZ, CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValueZ()) return;
        if (PerfFlags.embeddiumOcclusionCull() && PerfFlags.vehicleCullingBox() && !vehicle.noCulling
                && !VehicleClientLod.isLocal(vehicle) && !ClientGlowManager.shouldGlow(vehicle.getId())
                && !EmbeddiumCompat.entityVisible(vehicle)) {
            ClientPerfCounters.hullsOccluded++;
            cir.setReturnValue(false);
            return;
        }
        if (vehicle instanceof IVehicleSeen seen) {
            seen.tacz_sewv$markSeen(vehicle.level().getGameTime());
        }
    }
}
