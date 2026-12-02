package com.neoalive.tacz_sewv.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.crew.VehicleAccessLive;

/**
 * A mortar is never driven, so the last-driver stamp never reaches it. Whoever sets it down owns it,
 * stamped before the deployer adds it to the level.
 */
@Mixin(targets = "com.atsuishio.superbwarfare.item.misc.MortarDeployerItem")
public abstract class MixinMortarDeployerStamp {

    @Inject(method = "spawnDeployedEntity", at = @At("RETURN"), remap = false)
    private void tacz_sewv$stampPlacer(Level level, Player player, CallbackInfoReturnable<Entity> cir) {
        Entity placed = cir.getReturnValue();
        if (placed == null || level.isClientSide() || player == null) return;
        VehicleAccessLive.stampOnMount(placed, player);
    }
}
