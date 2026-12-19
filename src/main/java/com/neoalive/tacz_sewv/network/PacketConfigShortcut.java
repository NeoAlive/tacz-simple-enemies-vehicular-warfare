package com.neoalive.tacz_sewv.network;

import java.util.function.Supplier;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.PacketDistributor;

import com.neoalive.tacz_sewv.config.ConfigApplier;
import com.neoalive.tacz_sewv.config.PackPublisher;
import com.neoalive.tacz_sewv.invasion.MiscEditorAccess;
import com.neoalive.tacz_sewv.util.PoolEditorAccess;
import com.neoalive.tacz_sewv.util.TargetPriorityAccess;

/** Client → server: config and pool editor shortcuts. */
public class PacketConfigShortcut {

    private final String action;

    public PacketConfigShortcut(String action) {
        this.action = action;
    }

    public PacketConfigShortcut(FriendlyByteBuf buf) {
        this.action = buf.readUtf();
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUtf(this.action);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            var player = ctx.get().getSender();
            if (player == null || !player.hasPermissions(2)) return;
            switch (this.action) {
                case "pool" -> PoolEditorAccess.open(player);
                case "misc" -> MiscEditorAccess.open(player);
                case "weapons" -> com.neoalive.tacz_sewv.loadout.LoadoutEditorAccess.open(player);
                case "global_pool" -> PoolEditorAccess.open(player, true);
                case "global_misc" -> MiscEditorAccess.open(player, true);
                case "global_weapons" -> com.neoalive.tacz_sewv.loadout.LoadoutEditorAccess.open(player, true);
                case "local_pools", "global_pools" -> NetworkHandler.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                        new PacketOpenPoolMenu(this.action.equals("global_pools")));
                case "clear_local_pools", "reset_global_pools" -> PoolEditorAccess.resetAll(player, this.action.equals("reset_global_pools"));
                case "local_settings", "global_settings" -> ConfigApplier.open(player, this.action.equals("global_settings"));
                case "publish_settings" -> ConfigApplier.publish(player);
                case "publish_pack" -> PackPublisher.publish(player.createCommandSourceStack(),
                        player.server.getWorldData().getLevelName(), "1.0");
                case "target_priority" -> TargetPriorityAccess.open(player);
                default -> { }
            }
        });
        ctx.get().setPacketHandled(true);
    }
}
