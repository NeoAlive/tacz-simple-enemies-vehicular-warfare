package com.neoalive.tacz_sewv.client;

import java.util.HashMap;
import java.util.Map;

import com.github.mcmodderanchor.simplebedrockmodel.v1.client.renderer.ICustomArmorRenderer;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.HierarchicalModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.DyeableLeatherItem;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.ForgeHooksClient;
import net.nekoyuni.SimpleEnemyMod.compat.geckolib.GeckoCompat;
import net.nekoyuni.SimpleEnemyMod.compat.geckolib.GeckoCompatClient;
import net.nekoyuni.SimpleEnemyMod.entity.client.pmc_unit.PmcUnitRenderer;

import com.neoalive.tacz_sewv.client.perf.CameraDistance;
import com.neoalive.tacz_sewv.config.PerfFlags;

/**
 * Renders armor that supplies its own model (SuperbWarfare's helmets and vests, which are
 * simplebedrockmodel geometry) on a SimpleEnemyMod unit.
 *
 * <p><b>Why SEM's own layer can't.</b> {@code UniversalArmorLayer} assumes the model it gets back
 * from the Forge hook is a plain {@link HumanoidModel} whose {@code head}/{@code body}/limb parts
 * are what actually get drawn, so it poses those parts and then renders under
 * {@code translateToBody()} plus a hand-tuned {@code -0.85} block lift and ~2x part scales. A
 * bedrock armor renderer draws none of that: it draws its own bone tree, and it reads the pose
 * <em>once</em>, inside the hook call, off the {@code original} model handed to it. Everything SEM
 * does afterwards lands on parts that are never drawn, and the pose the armor did capture is
 * SEM's shared dummy model in whatever state the previous piece left it. That is the displacement
 * — helmets on the chest, vests low.
 *
 * <p><b>The contract the bedrock renderer actually wants</b> (read out of
 * {@code GeoArmorRenderer.preparePose} against the jar): each armor bone is placed at
 * {@code bindPivot + (originalPart.pos - bindPivot)}, i.e. exactly {@code originalPart.pos}, with
 * {@code originalPart}'s rotation. The bind pivot cancels, so the pose is purely relative to
 * whatever the PoseStack is at. That is why this layer feeds it the unit's part transforms
 * <em>local to the {@code unit} bone</em> and pushes {@code fakeRoot} and {@code unit} onto the
 * stack instead: the parent chain then does the composition, no offset table needed. SEM's units
 * are vanilla-proportioned ({@code UnitModelDefinitions} builds a standard humanoid, just parented
 * under a {@code fakeRoot} at (0,6,-1) and leaned 5°), so the armor lands on the body with no
 * fudge factors at all.
 *
 * <p>Plain texture armor is drawn here too, except on PMC: SEM attaches its armor layer to
 * {@code PmcUnitRenderer} alone, so on every other unit it would be worn and invisible. GeckoLib armor is skipped here on purpose — see {@link GeckoArmorLayer} for the
 * RU/US / support / commander path, and SEM's own gecko layer for PMC. SBW's kit is bedrock and is
 * the point of this layer.
 */
public class BedrockArmorLayer<T extends LivingEntity, M extends EntityModel<T>> extends RenderLayer<T, M> {

    private static final EquipmentSlot[] ARMOR_SLOTS = {
            EquipmentSlot.FEET, EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD
    };

    private static final Map<String, ResourceLocation> TEXTURES = new HashMap<>();

    /**
     * Carries the wearer's pose into the Forge hook and nothing else — its geometry is never
     * drawn. Baked from the vanilla armor layer for the same reason the bedrock renderer bakes it:
     * the bind pivots have to be the standard humanoid ones for the deltas to mean anything.
     */
    private final HumanoidModel<LivingEntity> pose =
            new HumanoidModel<>(Minecraft.getInstance().getEntityModels().bakeLayer(ModelLayers.PLAYER_INNER_ARMOR));

    /** Geometry for plain texture armor outside the legs slot, as in vanilla. */
    private final HumanoidModel<LivingEntity> outer =
            new HumanoidModel<>(Minecraft.getInstance().getEntityModels().bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR));

    private final boolean drawPlain;

    public BedrockArmorLayer(RenderLayerParent<T, M> parent) {
        super(parent);
        this.drawPlain = !(parent instanceof PmcUnitRenderer);
    }

    @Override
    public void render(PoseStack poseStack, MultiBufferSource buffer, int packedLight, T entity,
                       float limbSwing, float limbSwingAmount, float partialTicks, float ageInTicks,
                       float netHeadYaw, float headPitch) {

        if (CameraDistance.beyond(entity.getX(), entity.getY(), entity.getZ(), PerfFlags.semArmorLodDistance())) {
            return;
        }

        boolean hasArmor = false;
        for (EquipmentSlot slot : ARMOR_SLOTS) {
            ItemStack stack = entity.getItemBySlot(slot);
            if (stack.isEmpty()) continue;
            if (GeckoCompat.LOADED && GeckoCompatClient.isGeckoArmor(stack)) continue;
            if (draws(entity, stack, slot)) {
                hasArmor = true;
                break;
            }
        }
        if (!hasArmor) return;

        if (!(this.getParentModel() instanceof HierarchicalModel<?> model)) return;

        ModelPart fakeRoot = model.root();
        if (!fakeRoot.hasChild("unit")) return;
        ModelPart unit = fakeRoot.getChild("unit");

        for (EquipmentSlot slot : ARMOR_SLOTS) {
            ItemStack stack = entity.getItemBySlot(slot);
            if (stack.isEmpty()) continue;
            if (GeckoCompat.LOADED && GeckoCompatClient.isGeckoArmor(stack)) continue;
            if (!draws(entity, stack, slot)) continue;

            copyPose(unit, this.pose);

            // The carrier hands over model PROPERTIES too, not just the pose: Forge follows the hook
            // below with copyModelProperties(carrier, armor), and `young` rides along. EntityModel
            // defaults it to TRUE and only LivingEntityRenderer ever clears it — on the parent model,
            // which this carrier is not. Leave it and the armor renderer runs scaleModelForBaby on
            // itself: helmet 0.75x and a block low, everything else HALF SIZE and lower still.
            this.pose.young = entity.isBaby();

            // Reading the pose is a side effect of this call, so the carrier must already be
            // filled — this is the one moment the armor looks at the wearer.
            Model armor = ForgeHooksClient.getArmorModel(entity, stack, slot, this.pose);
            boolean plain = armor == this.pose;
            if (plain) {
                if (!this.drawPlain) continue; // SEM's layer has it
                if (slot != EquipmentSlot.LEGS) {
                    this.pose.copyPropertiesTo(this.outer);
                    armor = this.outer;
                }
            }

            ResourceLocation texture = null;
            if (!(armor instanceof ICustomArmorRenderer)) {
                texture = armorTexture(entity, stack, slot);
                if (texture == null) continue;
                if (armor instanceof HumanoidModel<?> humanoid) showSlot(humanoid, slot);
            }

            poseStack.pushPose();
            fakeRoot.translateAndRotate(poseStack);
            unit.translateAndRotate(poseStack);
            // ICustomArmorRenderer builds its own buffer from the armor texture, and
            // MixinGeoArmorRenderer can swap that for a faction PNG. A plain Java model draws with
            // whatever buffer it is given, so it needs the item's own texture.
            // Coltan swaps the per-cube mesh for a baked one inside renderArmorToBuffer.
            if (armor instanceof ICustomArmorRenderer custom) {
                custom.renderArmorToBuffer(poseStack, buffer, packedLight, OverlayTexture.NO_OVERLAY,
                        1.0F, 1.0F, 1.0F, 1.0F);
            } else {
                int tint = plain && stack.getItem() instanceof DyeableLeatherItem dye ? dye.getColor(stack) : 0xFFFFFF;
                armor.renderToBuffer(poseStack,
                        buffer.getBuffer(RenderType.armorCutoutNoCull(texture)),
                        packedLight, OverlayTexture.NO_OVERLAY,
                        (tint >> 16 & 255) / 255.0F, (tint >> 8 & 255) / 255.0F, (tint & 255) / 255.0F, 1.0F);
            }
            poseStack.popPose();
        }
    }

    private boolean draws(T entity, ItemStack stack, EquipmentSlot slot) {
        return this.drawPlain && stack.getItem() instanceof ArmorItem
                || ArmorModelSupport.hasCustomModel(entity, stack, slot, this.pose);
    }

    /** Mirrors the unit's live bone transforms onto a carrier's matching humanoid parts. */
    static void copyPose(ModelPart unit, HumanoidModel<?> pose) {
        copy(unit, "head", pose.head);
        copy(unit, "head", pose.hat);
        copy(unit, "body", pose.body);
        copy(unit, "rightArm", pose.rightArm);
        copy(unit, "leftArm", pose.leftArm);
        copy(unit, "rightLeg", pose.rightLeg);
        copy(unit, "leftLeg", pose.leftLeg);
    }

    /** Same lookup as vanilla's armor layer, null when the item names no texture. */
    private static ResourceLocation armorTexture(LivingEntity entity, ItemStack stack, EquipmentSlot slot) {
        String fallback = null;
        if (stack.getItem() instanceof ArmorItem item) {
            ResourceLocation material = ResourceLocation.tryParse(item.getMaterial().getName());
            if (material != null) {
                fallback = material.getNamespace() + ":textures/models/armor/" + material.getPath()
                        + "_layer_" + (slot == EquipmentSlot.LEGS ? 2 : 1) + ".png";
            }
        }
        String path = ForgeHooksClient.getArmorTexture(entity, stack, fallback, slot, null);
        return path == null ? null : TEXTURES.computeIfAbsent(path, ResourceLocation::tryParse);
    }

    /** Same parts per slot as vanilla, for mods that share one full body model. */
    private static void showSlot(HumanoidModel<?> model, EquipmentSlot slot) {
        model.setAllVisible(false);
        switch (slot) {
            case HEAD -> {
                model.head.visible = true;
                model.hat.visible = true;
            }
            case CHEST -> {
                model.body.visible = true;
                model.rightArm.visible = true;
                model.leftArm.visible = true;
            }
            case LEGS -> {
                model.body.visible = true;
                model.rightLeg.visible = true;
                model.leftLeg.visible = true;
            }
            case FEET -> {
                model.rightLeg.visible = true;
                model.leftLeg.visible = true;
            }
            default -> { }
        }
    }

    private static void copy(ModelPart unit, String bone, ModelPart target) {
        if (unit.hasChild(bone)) target.copyFrom(unit.getChild(bone));
    }
}
