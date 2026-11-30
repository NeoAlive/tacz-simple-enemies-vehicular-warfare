package com.neoalive.tacz_sewv.mixin.client;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import com.atsuishio.superbwarfare.data.vehicle.VehicleData;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.nekoyuni.SimpleEnemyMod.client.system.ClientGlowManager;
import net.nekoyuni.SimpleEnemyMod.entity.client.pmc_unit.PmcUnitRenderer;
import net.nekoyuni.SimpleEnemyMod.entity.client.ru_unit.RUunitRenderer;
import net.nekoyuni.SimpleEnemyMod.entity.client.us_unit.USunitRenderer;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.client.perf.ClientPerfCounters;
import com.neoalive.tacz_sewv.client.skin.CrewSkinRegistry;
import com.neoalive.tacz_sewv.compat.embeddium.EmbeddiumCompat;
import com.neoalive.tacz_sewv.config.PerfFlags;
import com.neoalive.tacz_sewv.entity.client.pmc_commander.PmcCommanderRenderer;

/**
 * Two jobs on SEM's unit renderers. Hides any mounted unit whose seat encloses it
 * ({@code getHidePassenger}), and swaps in a {@link CrewSkinRegistry} uniform (camo pool,
 * SEM variant override, or role default). One mixin for all three unit renderers — they share no
 * SEM base class (each extends MobRenderer directly), so the entity parameter's type differs
 * per target and is {@code @Coerce}d to the common {@link AbstractUnit}.
 *
 * <p>The texture inject does not reach this mod's own medic/engineer types: their renderers
 * ({@code RuSupportRenderer}/{@code UsSupportRenderer}) override {@code getTextureLocation} and
 * never call super, so they consult the registry themselves.
 */
@Mixin({PmcUnitRenderer.class, RUunitRenderer.class, USunitRenderer.class, PmcCommanderRenderer.class})
public abstract class MixinUnitRenderer {

    @Unique
    private static final Map<EntityType<?>, boolean[]> TACZ_SEWV$HIDDEN_SEATS = new IdentityHashMap<>();

    /**
     * No override from {@link CrewSkinRegistry#bodySkin} → no cancel, and SEM's own
     * {@code <FACTION>UNIT_TEXTURES[getVariant()]} runs untouched.
     */
    @Inject(method = "getTextureLocation", at = @At("HEAD"), cancellable = true, remap = false)
    private void tacz_sewv$pooledUniform(@Coerce AbstractUnit entity, CallbackInfoReturnable<ResourceLocation> cir) {
        ResourceLocation skin = CrewSkinRegistry.bodySkin(entity);
        if (skin != null) {
            cir.setReturnValue(skin);
        }
    }

    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true, remap = false)
    private void tacz_sewv$hideMountedInEnclosedSeat(
            @Coerce AbstractUnit entity, Frustum frustum, double camX, double camY, double camZ,
            CallbackInfoReturnable<Boolean> cir) {

        if (entity.getVehicle() instanceof VehicleEntity vehicle) {
            int seat = vehicle.getTagSeatIndex(entity);
            boolean[] hidden = TACZ_SEWV$HIDDEN_SEATS.computeIfAbsent(vehicle.getType(),
                    type -> tacz_sewv$hiddenSeats(type));
            if (seat >= 0 && seat < hidden.length && hidden[seat]) {
                cir.setReturnValue(false); // enclosed seat, skip rendering entirely
            }
        }
    }

    /**
     * SEM returns true for every unit inside its render distance without the frustum test vanilla
     * runs, so units behind the camera still draw their whole layer stack. Only decides whether
     * the unit draws; nothing about how.
     */
    @Inject(method = "shouldRender", at = @At("RETURN"), cancellable = true, remap = false, require = 0)
    private void tacz_sewv$frustumCull(
            @Coerce AbstractUnit entity, Frustum frustum, double camX, double camY, double camZ,
            CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValueZ() || entity.noCulling || !PerfFlags.semUnitFrustumCull()) return;
        if (!frustum.isVisible(entity.getBoundingBoxForCulling().inflate(0.5))) {
            cir.setReturnValue(false);
            return;
        }
        // Embeddium's section occlusion test, which SEM skips by not calling super. A selected unit
        // is exempt: SEM sets its glow only while drawing it, so culling it would lose the outline.
        if (PerfFlags.embeddiumOcclusionCull() && !ClientGlowManager.shouldGlow(entity.getId())
                && !EmbeddiumCompat.entityVisible(entity)) {
            ClientPerfCounters.unitsOccluded++;
            cir.setReturnValue(false);
        }
    }

    @Unique
    private static boolean[] tacz_sewv$hiddenSeats(EntityType<?> type) {
        try {
            List<com.atsuishio.superbwarfare.data.vehicle.subdata.SeatInfo> seats =
                    VehicleData.getDefault(type).seats();
            boolean[] hidden = new boolean[seats.size()];
            for (int i = 0; i < hidden.length; i++) hidden[i] = seats.get(i).getHidePassenger();
            return hidden;
        } catch (Throwable ignored) {
            return new boolean[0];
        }
    }
}
