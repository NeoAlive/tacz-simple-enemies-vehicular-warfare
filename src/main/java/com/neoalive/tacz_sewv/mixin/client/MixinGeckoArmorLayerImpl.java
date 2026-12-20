package com.neoalive.tacz_sewv.mixin.client;

import java.util.Map;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.nekoyuni.SimpleEnemyMod.compat.geckolib.GeckoCompat;
import net.nekoyuni.SimpleEnemyMod.compat.geckolib.GeckoCompatClient;
import net.nekoyuni.SimpleEnemyMod.compat.geckolib.internal.GeckoArmorLayerImpl;
import net.nekoyuni.SimpleEnemyMod.entity.client.pmc_unit.PmcUnitModel;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import software.bernie.geckolib.renderer.GeoArmorRenderer;

import com.neoalive.tacz_sewv.client.GeckoArmorLayer;

/**
 * SEM's Gecko layer also walks Curios ({@code back→CHEST}, {@code head→HEAD}) and feeds every
 * stack into the vanilla humanoid armor path. That is fine for real GeckoLib armor in a Curios
 * slot; for SBW parachutes / thermal goggles it lights up {@code body}+arms / {@code head} with a
 * missing {@code textures/models/armor/...} — the black/purple hip box on PMC only (RU/US never
 * get this layer). Equipment slots already gate on {@code isGeckoArmor}; Curios did not.
 */
@Mixin(value = GeckoArmorLayerImpl.class, remap = false)
public abstract class MixinGeckoArmorLayerImpl {

    @Inject(method = "renderArmorPiece", at = @At("HEAD"), cancellable = true, remap = false)
    private void tacz_sewv$skipNonGeckoCurios(
            PoseStack poseStack, MultiBufferSource buffer, int packedLight, AbstractUnit entity,
            ItemStack stack, EquipmentSlot slot, float limbSwing, float limbSwingAmount,
            float partialTicks, float ageInTicks, float netHeadYaw, float headPitch, CallbackInfo ci) {

        if (!GeckoCompat.LOADED) return;
        if (stack.isEmpty() || GeckoCompatClient.isGeckoArmor(stack)) return;
        ci.cancel();
    }

    @Shadow @Final private Map<Item, HumanoidModel<?>> rendererCache;
    @Shadow @Final private HumanoidModel<?> dummyHumanoidModel;

    // SEM has pushed the piece pose and applied its adjustments. GeckoLib reads the carrier at draw time.
    @Inject(method = "renderArmorPiece", at = @At(value = "INVOKE",
            target = "Lnet/nekoyuni/SimpleEnemyMod/compat/geckolib/internal/GeckoArmorLayerImpl;getArmorResource(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/entity/EquipmentSlot;Ljava/lang/String;)Lnet/minecraft/resources/ResourceLocation;"),
            remap = false)
    private void tacz_sewv$applyUnitPose(
            PoseStack poseStack, MultiBufferSource buffer, int packedLight, AbstractUnit entity,
            ItemStack stack, EquipmentSlot slot, float limbSwing, float limbSwingAmount,
            float partialTicks, float ageInTicks, float netHeadYaw, float headPitch, CallbackInfo ci) {
        if (!(rendererCache.get(stack.getItem()) instanceof GeoArmorRenderer<?>)) return;
        if (((RenderLayer<?, ?>) (Object) this).getParentModel() instanceof PmcUnitModel<?> model) {
            GeckoArmorLayer.applyUnitPose(poseStack, model.root(), dummyHumanoidModel);
        }
    }
}
