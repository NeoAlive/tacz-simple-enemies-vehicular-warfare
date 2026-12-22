package com.neoalive.tacz_sewv.compat;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.items.IItemHandlerModifiable;
import net.minecraftforge.registries.ForgeRegistries;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.util.UnitCorpseLoot;

/**
 * Softcompat gate for Spore's three custom {@code MobCategory} instances, built by
 * {@code com.Harbinger.Spore.Core.Sentities}'s static initializer via
 * {@code MobCategory.create(name, id, classLimit, isFriendly, isPersistent, noDespawnDistance)}:
 * {@code infected} (classLimit = the mod's own {@code mob_cap} config, default 40),
 * {@code organoid} (20) and {@code experiments} (15) — all below vanilla {@code MONSTER}'s 70.
 *
 * <p>No Spore class is ever referenced (no compile dependency, no reflection): a category is
 * identified purely by {@link net.minecraft.world.entity.MobCategory#getName()}, which is a
 * plain string already exposed on every {@code EntityType}. That also means this needs no
 * {@code ModList} check to stay safe — if Spore isn't loaded, nothing in the world ever carries
 * these category names — but the check is kept anyway as the same self-documenting early-out
 * every other compat class in this package uses.
 *
 * <p>Units that die with Mycelium turn into infected through Spore's own datapack table
 * ({@code data/tacz_sewv/spore_mob_conversion/units.json}); {@link #onDeath} only saves the gear.
 */
@Mod.EventBusSubscriber(modid = TaczSewv.MODID)
public final class SporeCompat {

    public static final String MODID = "spore";

    private static final String CATEGORY_ORGANOID = "organoid";
    private static final String CATEGORY_EXPERIMENTS = "experiments";
    private static final String CATEGORY_INFECTED = "infected";

    private static final ResourceLocation MYCELIUM = new ResourceLocation(MODID, "mycelium_ef");

    private SporeCompat() {}

    public static boolean present() {
        return ModList.get().isLoaded(MODID);
    }

    /**
     * Whether {@link com.neoalive.tacz_sewv.util.WorldTargetPriority} should allow
     * {@code categoryName} by default on a fresh per-faction list, same as vanilla
     * {@code monster}. Without this, {@code infected}/{@code organoid}/{@code experiments}
     * would sit in the default EXCLUDE set (that file's default is "monster allowed, everything
     * else excluded"), and {@link com.neoalive.tacz_sewv.entity.ai.goal.StackTargetGoal}
     * would never get a chance to run — {@code categoryAllowed} rejects the target before the
     * priority stack ranks it. This only changes what a NEW per-faction list defaults to; a
     * server that already customised its list via {@code /sewv targetpriority} is untouched.
     */
    public static boolean defaultAllowsCategory(String categoryName) {
        if (!present()) return false;
        return CATEGORY_ORGANOID.equals(categoryName)
                || CATEGORY_EXPERIMENTS.equals(categoryName)
                || CATEGORY_INFECTED.equals(categoryName);
    }

    /**
     * Spore converts at NORMAL and discards the unit inside this event, so its pockets would never
     * drop. HIGH runs before that and after {@code PmcDownedSupport} (HIGHEST), whose cancel keeps a
     * PMC that only goes down out of both this and the conversion.
     */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onDeath(LivingDeathEvent event) {
        if (!present() || !(event.getEntity() instanceof PmcUnitEntity pmc) || pmc.level().isClientSide) return;
        MobEffect mycelium = ForgeRegistries.MOB_EFFECTS.getValue(MYCELIUM);
        if (mycelium == null || !pmc.hasEffect(mycelium)) return;
        pmc.syncEquipmentToInventory();
        if (!(pmc.getCapability(ForgeCapabilities.ITEM_HANDLER).resolve().orElse(null)
                instanceof IItemHandlerModifiable pockets)) return;
        for (int i = 0; i < pockets.getSlots(); i++) {
            ItemStack stack = UnitCorpseLoot.sanitizeLootStack(pockets.getStackInSlot(i));
            pockets.setStackInSlot(i, ItemStack.EMPTY);
            if (!stack.isEmpty()) pmc.spawnAtLocation(stack);
        }
    }
}
