package com.neoalive.tacz_sewv.network;

import java.util.function.Supplier;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.PacketDistributor;

import com.neoalive.tacz_sewv.client.ShipHelipadClient;
import com.neoalive.tacz_sewv.compat.NeoArmsShipAccess;

/** Server to client: open the ship helipad panel, or refresh the one already showing that ship. */
public class PacketOpenShipHelipadGui {

    public record Snapshot(int shipId, boolean holding, boolean occupied, String heliName,
                           int heliEnergyPct, boolean charging) {}

    private final Snapshot snap;

    public PacketOpenShipHelipadGui(Snapshot snap) {
        this.snap = snap;
    }

    public PacketOpenShipHelipadGui(FriendlyByteBuf buf) {
        this.snap = new Snapshot(buf.readVarInt(), buf.readBoolean(), buf.readBoolean(),
                buf.readUtf(128), buf.readVarInt(), buf.readBoolean());
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeVarInt(this.snap.shipId());
        buf.writeBoolean(this.snap.holding());
        buf.writeBoolean(this.snap.occupied());
        buf.writeUtf(this.snap.heliName(), 128);
        buf.writeVarInt(this.snap.heliEnergyPct());
        buf.writeBoolean(this.snap.charging());
    }

    /** Build the snapshot for {@code ship} and send it to {@code player}. */
    public static void send(ServerPlayer player, Entity ship) {
        VehicleEntity heli = NeoArmsShipAccess.parkedHelicopter(ship);
        String name = "";
        int pct = -1;
        if (heli != null) {
            name = heli.getDisplayName().getString();
            if (heli.hasEnergyStorage() && heli.getMaxEnergy() > 0) {
                pct = (int) Math.round(100.0 * heli.getEnergy() / heli.getMaxEnergy());
            }
        }
        Snapshot snap = new Snapshot(ship.getId(), NeoArmsShipAccess.isStaticMode(ship), heli != null,
                name, pct, NeoArmsShipAccess.isChargingEnabled(ship));
        NetworkHandler.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new PacketOpenShipHelipadGui(snap));
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
                ShipHelipadClient.open(this.snap)));
        ctx.get().setPacketHandled(true);
    }
}
