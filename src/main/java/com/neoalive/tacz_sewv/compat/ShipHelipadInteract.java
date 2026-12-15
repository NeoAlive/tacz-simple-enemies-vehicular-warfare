package com.neoalive.tacz_sewv.compat;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.network.PacketOpenShipHelipadGui;

/**
 * Shift+right-click on a Neo Arms ship opens the helipad panel when vanilla picking does land on the
 * hull. Most clicks never get here (the entity box is a small cube at midships) and go through
 * {@code ShipHelipadPick} instead.
 */
@Mod.EventBusSubscriber(modid = TaczSewv.MODID)
public final class ShipHelipadInteract {

    private ShipHelipadInteract() {}

    @SubscribeEvent
    public static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        open(event, event.getTarget());
    }

    /** Fires first. Consuming it skips the plain interact, so the panel opens once. */
    @SubscribeEvent
    public static void onEntityInteractSpecific(PlayerInteractEvent.EntityInteractSpecific event) {
        open(event, event.getTarget());
    }

    private static void open(PlayerInteractEvent event, Entity target) {
        if (!event.isCancelable() || !handles(event.getEntity(), target, event.getHand())) return;
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
        if (event.getEntity() instanceof ServerPlayer player) {
            PacketOpenShipHelipadGui.send(player, target);
        }
    }

    public static boolean handles(Player player, Entity target, InteractionHand hand) {
        return hand == InteractionHand.MAIN_HAND
                && player.isShiftKeyDown()
                && !player.isSpectator()
                && player.getVehicle() != target
                && NeoArmsShipAccess.isShip(target);
    }
}
