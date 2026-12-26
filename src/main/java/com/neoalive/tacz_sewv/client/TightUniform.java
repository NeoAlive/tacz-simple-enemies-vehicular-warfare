package com.neoalive.tacz_sewv.client;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import net.minecraft.client.model.HierarchicalModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLivingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.crew.CurioGear;
import com.neoalive.tacz_sewv.mixin.client.AccessorModelPart;

/**
 * Hides the outer skin layer of a SEM unit under a skin tight uniform. SEM bakes that layer as a
 * second cube of the same bone, 0.25 larger than the body, and these mods model their uniform closer
 * than that, so the unit's own jacket covered it. The state is set on every draw, so one unit's
 * uniform never carries over to the next.
 */
@Mod.EventBusSubscriber(modid = TaczSewv.MODID, value = Dist.CLIENT)
public final class TightUniform {

    private static final int TORSO = 1;
    private static final int LEGS = 2;

    private static final String[] TORSO_BONES = {"body", "rightArm", "leftArm"};
    private static final String[] LEG_BONES = {"rightLeg", "leftLeg"};

    private static final Map<Item, Integer> COVERS = new IdentityHashMap<>();
    private static final Map<HierarchicalModel<?>, Skin> SKINS = new WeakHashMap<>();

    private TightUniform() {}

    /** The full cube list of each limb, and the mask the model is set to now. */
    private static final class Skin {
        final Map<ModelPart, List<ModelPart.Cube>> cubes = new HashMap<>();
        int hidden;
    }

    @SubscribeEvent
    public static void onRender(RenderLivingEvent.Pre<?, ?> event) {
        if (!(event.getEntity() instanceof AbstractUnit unit)
                || !(event.getRenderer().getModel() instanceof HierarchicalModel<?> model)) return;
        int covered = covers(unit.getItemBySlot(EquipmentSlot.CHEST)) | covers(unit.getItemBySlot(EquipmentSlot.LEGS));
        ItemStack uniform = CurioGear.worn(unit, "uniform");
        if (uniform != null && !uniform.isEmpty()) covered |= TORSO;

        Skin skin = SKINS.computeIfAbsent(model, m -> new Skin());
        if (skin.hidden == covered || !model.root().hasChild("unit")) return;
        skin.hidden = covered;
        ModelPart bones = model.root().getChild("unit");
        show(skin, bones, TORSO_BONES, (covered & TORSO) == 0);
        show(skin, bones, LEG_BONES, (covered & LEGS) == 0);
    }

    private static void show(Skin skin, ModelPart bones, String[] names, boolean outer) {
        for (String name : names) {
            if (!bones.hasChild(name)) continue;
            ModelPart bone = bones.getChild(name);
            AccessorModelPart access = (AccessorModelPart) (Object) bone;
            List<ModelPart.Cube> all = skin.cubes.computeIfAbsent(bone, b -> access.tacz_sewv$getCubes());
            if (all.size() == 2) access.tacz_sewv$setCubes(outer ? all : all.subList(0, 1));
        }
    }

    private static int covers(ItemStack stack) {
        return stack.isEmpty() ? 0 : COVERS.computeIfAbsent(stack.getItem(), TightUniform::measure);
    }

    /** ponytail: named by mod and suffix, since nothing in an armor model says how close it fits. */
    private static int measure(Item item) {
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(item);
        if (id == null) return 0;
        String path = id.getPath();
        boolean legs = path.endsWith("_leggings") || path.contains("_leggings_");
        return switch (id.getNamespace()) {
            // A chestplate named after a vest alone has no sleeves.
            case "mm_armor" -> legs ? LEGS : path.endsWith("_chestplate")
                    && path.substring(0, path.length() - 11).matches(".*(uniform|chestplate).*") ? TORSO : 0;
            case "bertsarmor" -> item instanceof net.minecraft.world.item.ArmorItem a
                    && a.getEquipmentSlot() == EquipmentSlot.LEGS ? TORSO | LEGS : 0;
            case "tacteq", "packengine" -> legs ? LEGS : 0;
            default -> 0;
        };
    }
}
