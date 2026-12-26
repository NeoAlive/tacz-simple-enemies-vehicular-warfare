package com.neoalive.tacz_sewv.mixin.temp;

import com.tacz.guns.api.item.IAmmo;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.items.IItemHandlerModifiable;
import net.nekoyuni.SimpleEnemyMod.entity.equipment.PmcUnitWeaponEquipper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Temp. SEM puts six magazines as one stack in the first free slot, usually the off hand. A count
 * over 127 does not survive a save. Move it to the pockets in legal stacks.
 */
@Mixin(value = PmcUnitWeaponEquipper.class, remap = false)
public class MixinPmcSpawnAmmo {

    @Inject(method = "equipRandomGun", at = @At("TAIL"))
    private static void tacz_sewv$ammoToPockets(LivingEntity unit, RandomSource random, CallbackInfo ci) {
        unit.getCapability(ForgeCapabilities.ITEM_HANDLER).ifPresent(handler -> {
            if (!(handler instanceof IItemHandlerModifiable inv)) return;
            // slots 1 to 5 are off hand and armor, 6 up are pockets
            for (int from = 1; from < 6; from++) {
                ItemStack ammo = inv.getStackInSlot(from);
                if (!(ammo.getItem() instanceof IAmmo)) continue;
                ItemStack rest = ammo.copy();
                inv.setStackInSlot(from, ItemStack.EMPTY);
                for (int to = 6; to < inv.getSlots() && !rest.isEmpty(); to++) {
                    if (inv.getStackInSlot(to).isEmpty()) {
                        inv.setStackInSlot(to, rest.split(rest.getMaxStackSize()));
                    }
                }
            }
        });
    }
}
