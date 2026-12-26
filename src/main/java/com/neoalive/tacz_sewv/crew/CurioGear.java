package com.neoalive.tacz_sewv.crew;

import java.util.List;

import javax.annotation.Nullable;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.RUunitEntity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.USunitEntity;
import top.theillusivec4.curios.api.CuriosApi;
import top.theillusivec4.curios.api.event.DropRulesEvent;
import top.theillusivec4.curios.api.type.capability.ICurio.DropRule;
import top.theillusivec4.curios.api.type.capability.ICuriosItemHandler;
import top.theillusivec4.curios.api.type.inventory.ICurioStacksHandler;

/**
 * Clothing worn in Curios slots (Fracture Point's uniforms, shoulder pads, backpacks and masks).
 * Those items also claim a vanilla armor slot, usually the chest, so they must be told apart before
 * anything looks at {@code getEquipmentSlot}. The unit slots come from
 * {@code data/tacz_sewv/curios/entities/unit_gear_slots.json}. {@code back} stays free for the
 * parachute.
 */
public final class CurioGear {

    private static final String UNIFORM = "uniform";
    private static final String MASK = "mask";
    private static final String BACKPACK = "backpack";

    /** Inside out, which is also the draw order. */
    public static final List<String> SLOTS = List.of(UNIFORM, "shoulderpads", BACKPACK, MASK);

    private static final List<TagKey<Item>> TAGS =
            SLOTS.stream().map(s -> ItemTags.create(new ResourceLocation("curios", s))).toList();

    /** Chance a dead RU or US unit drops a piece, vanilla's rate for worn equipment. */
    private static final float DROP_CHANCE = 0.085F;

    private CurioGear() {}

    /** The gear slot this item belongs in, or null when it is not Curios clothing. */
    @Nullable
    public static String slotOf(ItemStack stack) {
        for (int i = 0; i < TAGS.size(); i++) {
            if (stack.is(TAGS.get(i))) return SLOTS.get(i);
        }
        return null;
    }

    public static boolean isGearSlot(String slot) {
        return SLOTS.contains(slot);
    }

    /** Not every man carries a pack or hides his face. */
    static boolean optional(String slot) {
        return BACKPACK.equals(slot) || MASK.equals(slot);
    }

    /** What the unit wears in a Curios slot, or null when it has no such slot. */
    @Nullable
    public static ItemStack worn(LivingEntity entity, String slot) {
        ICuriosItemHandler curios = CuriosApi.getCuriosInventory(entity).orElse(null);
        ICurioStacksHandler handler = curios == null ? null : curios.getStacksHandler(slot).orElse(null);
        return handler == null || handler.getSlots() < 1 ? null : handler.getStacks().getStackInSlot(0);
    }

    static void wear(LivingEntity entity, String slot, ItemStack stack) {
        CuriosApi.getCuriosInventory(entity).ifPresent(c -> c.setEquippedCurio(slot, 0, stack));
    }

    /** Curios drops everything on death. A PMC's kit is the player's, issued kit mostly is not. */
    @SubscribeEvent
    public static void onDropRules(DropRulesEvent event) {
        LivingEntity unit = event.getEntity();
        if (unit instanceof PmcUnitEntity || !(unit instanceof RUunitEntity || unit instanceof USunitEntity)) return;
        event.addOverride(stack -> slotOf(stack) != null && unit.getRandom().nextFloat() >= DROP_CHANCE, DropRule.DESTROY);
    }
}
