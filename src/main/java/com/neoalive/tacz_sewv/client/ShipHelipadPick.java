package com.neoalive.tacz_sewv.client;

import java.util.Optional;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.tools.OBB;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Vector3d;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.compat.NeoArmsCompat;
import com.neoalive.tacz_sewv.compat.NeoArmsShipAccess;
import com.neoalive.tacz_sewv.compat.ShipHelipadInteract;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketShipHelipadAction;

/**
 * Shift+use on any part of a Neo Arms ship opens the helipad panel. SBW only OBB-tests vehicles whose
 * entity box is near the pick ray, and the ship's box is a 12 block cube at midships, so from the
 * helideck vanilla picking never finds the hull. This casts the crosshair against ship OBBs directly.
 */
@Mod.EventBusSubscriber(modid = TaczSewv.MODID, value = Dist.CLIENT)
public final class ShipHelipadPick {

    /** Ship origin to player, generous enough for the bow or stern of a long hull. */
    private static final double SHIP_SEARCH = 96.0;

    private ShipHelipadPick() {}

    @SubscribeEvent
    public static void onUse(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isUseItem() || event.getHand() != InteractionHand.MAIN_HAND || !NeoArmsCompat.present()) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || mc.gameMode == null || !player.isShiftKeyDown()) return;
        if (player.isPassenger() || player.isSpectator()) return;

        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getViewVector(1.0F).scale(mc.gameMode.getPickRange()));
        Vector3d from = new Vector3d(eye.x, eye.y, eye.z);
        Vector3d to = new Vector3d(end.x, end.y, end.z);

        VehicleEntity best = null;
        double bestSq = Double.MAX_VALUE;
        for (VehicleEntity ship : mc.level.getEntitiesOfClass(VehicleEntity.class,
                player.getBoundingBox().inflate(SHIP_SEARCH), NeoArmsShipAccess::isShip)) {
            if (!ShipHelipadInteract.handles(player, ship, InteractionHand.MAIN_HAND)) continue;
            for (OBB obb : ship.getOBBs()) {
                Optional<Vector3d> hit = obb.clip(from, to);
                if (hit.isEmpty()) continue;
                Vector3d h = hit.get();
                double d = eye.distanceToSqr(h.x, h.y, h.z);
                if (d < bestSq) {
                    bestSq = d;
                    best = ship;
                }
            }
        }
        if (best == null) return;
        // A block or another entity in front of the hull keeps its own click.
        HitResult aimed = mc.hitResult;
        if (aimed != null && aimed.getType() != HitResult.Type.MISS
                && eye.distanceToSqr(aimed.getLocation()) < bestSq
                && !(aimed instanceof net.minecraft.world.phys.EntityHitResult e && e.getEntity() == best)) {
            return;
        }
        event.setCanceled(true);
        event.setSwingHand(true);
        NetworkHandler.CHANNEL.sendToServer(
                new PacketShipHelipadAction(best.getId(), PacketShipHelipadAction.REFRESH, false));
    }
}
