package com.neoalive.tacz_sewv.crew;

import java.util.List;
import java.util.Map;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.registries.ForgeRegistries;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.RUunitEntity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.USunitEntity;

import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.entity.ai.core.VehicleTargeting;
import com.neoalive.tacz_sewv.entity.unit.PmcCommanderEntity;
import com.neoalive.tacz_sewv.init.ModItems;
import com.neoalive.tacz_sewv.skin.HelmetLogoSupport;
import com.neoalive.tacz_sewv.spawn.TankSpawner;
import com.neoalive.tacz_sewv.util.WorldVehicleClasses;

public final class NpcArmor {

    private static final String ISSUED = "sewv:armor_issued";

    private static final int FIRST_ARMOR_SLOT = 2;

    private NpcArmor() {
    }

    /**
     * Mark a unit as already handled so {@link #issue} never dresses it — for a unit that must stay
     * bare on purpose (the rookie PMC a captured medic converts into), not an optimization. Must be
     * called before the unit joins the level, since {@code issue} runs off {@code EntityJoinLevelEvent}.
     */
    public static void suppress(AbstractUnit unit) {
        unit.getPersistentData().putBoolean(ISSUED, true);
    }

    public static void issue(AbstractUnit unit) {
        if (!SewvConfig.NPC_ARMOR_ENABLED.get()) return;
        // The Commander's own skin/beret is its uniform — a chest rig drawn over it would make it
        // read as an ordinary rifleman again, the same reason support units get helmet-only below.
        if (unit instanceof PmcCommanderEntity) return;

        CompoundTag data = unit.getPersistentData();
        if (data.getBoolean(ISSUED)) return;

        List<? extends String> loadout = loadoutFor(unit);
        // A medic/engineer takes the faction HELMET and nothing else. Their custom skin is the
        // uniform, and a chest rig drawn over it would make them read as ordinary riflemen again —
        // which is the whole thing the skins exist to prevent.
        boolean helmetOnly = VehicleTargeting.isSupportUnit(unit);
        boolean anyEquipped = false;
        // Pieces for the same slot are alternatives: the unit draws one of them at random (see
        // ArmorPick). A slot that is already filled — SEM puts tacz:ammo in a PMC's slot 2 (= FEET) —
        // is left alone, and so is every non-helmet slot for a support unit.
        Map<String, String> chosen = ArmorPick.choose(loadout, NpcArmor::slotOf,
                slot -> (!helmetOnly || slot.equals(EquipmentSlot.HEAD.getName())) && isBare(unit, slot),
                CurioGear::isGearSlot, unit.getRandom()::nextInt, ArmorSets.ALL);
        for (Map.Entry<String, String> pick : chosen.entrySet()) {
            Item item = resolve(pick.getValue());
            if (item == null) continue;
            if (CurioGear.optional(pick.getKey()) && unit.getRandom().nextBoolean()) continue;

            ItemStack stack = new ItemStack(item);
            if (item == ModItems.PMC_HELMET_MICH.get() && unit instanceof PmcUnitEntity pmc) {
                stampMichLogo(pmc, stack);
            }
            wear(unit, pick.getKey(), stack);
            anyEquipped = true;
        }

        // An empty loadout is a legitimate "nothing to issue" — flag it done. But a non-empty
        // loadout that equipped nothing (every id a typo, a removed addon, or every slot already
        // full) must NOT be flagged: this fires again on the next chunk load, so a config fix can
        // still retrofit the unit instead of it staying naked forever.
        if (loadout.isEmpty() || anyEquipped) {
            data.putBoolean(ISSUED, true);
        }
    }

    // Support units fall through to their faction's list like anyone else; issue() then keeps only
    // the helmet out of it, so they stay on the same config a player already tunes.
    private static List<? extends String> loadoutFor(AbstractUnit unit) {
        TankSpawner.TankFaction faction = null;
        if (unit instanceof RUunitEntity) faction = TankSpawner.TankFaction.RU;
        else if (unit instanceof USunitEntity) faction = TankSpawner.TankFaction.US;
        else if (unit instanceof PmcUnitEntity) faction = TankSpawner.TankFaction.PMC;
        if (faction == null) return List.of();
        try {
            return WorldVehicleClasses.get(unit.level()).effectiveArmor(faction);
        } catch (Throwable ignored) {
            return switch (faction) {
                case RU -> SewvConfig.RU_ARMOR.get();
                case US -> SewvConfig.US_ARMOR.get();
                case PMC -> SewvConfig.PMC_ARMOR.get();
            };
        }
    }

    private static boolean isBare(AbstractUnit unit, String slot) {
        ItemStack worn = CurioGear.isGearSlot(slot) ? CurioGear.worn(unit, slot)
                : unit.getItemBySlot(EquipmentSlot.byName(slot));
        return worn != null && worn.isEmpty();
    }

    private static void wear(AbstractUnit unit, String slotName, ItemStack stack) {
        if (CurioGear.isGearSlot(slotName)) {
            CurioGear.wear(unit, slotName, stack);
            return;
        }
        EquipmentSlot slot = EquipmentSlot.byName(slotName);
        IItemHandler inventory = unit.getCapability(ForgeCapabilities.ITEM_HANDLER).orElse(null);
        int index = FIRST_ARMOR_SLOT + slot.getIndex();

        if (inventory != null && index < inventory.getSlots()) {
            inventory.insertItem(index, stack, false);
        } else {
            unit.setItemSlot(slot, stack);
        }
    }

    private static void stampMichLogo(PmcUnitEntity unit, ItemStack stack) {
        HelmetLogoSupport.stampForUnitStack(unit, stack);
    }

    /** The {@link ArmorPick} slot of an id's item, or null when it is not a registered armor item. */
    public static String slotOf(String id) {
        if (!(resolve(id) instanceof ArmorItem armor)) return null;
        String gear = CurioGear.slotOf(new ItemStack(armor));
        return gear != null ? gear : armor.getEquipmentSlot().getName();
    }

    private static Item resolve(String id) {
        ResourceLocation key = ResourceLocation.tryParse(id);
        return key == null ? null : ForgeRegistries.ITEMS.getValue(key);
    }
}
