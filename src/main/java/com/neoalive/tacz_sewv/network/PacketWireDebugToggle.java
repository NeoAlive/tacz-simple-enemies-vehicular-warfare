package com.neoalive.tacz_sewv.network;

import java.util.function.Supplier;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import com.neoalive.tacz_sewv.debug.WireDebugServer;

/** C→S: session toggle for the OP/creative wireframe debug overlay. */
public final class PacketWireDebugToggle {

    private final boolean enabled;

    public PacketWireDebugToggle(boolean enabled) {
        this.enabled = enabled;
    }

    public PacketWireDebugToggle(FriendlyByteBuf buf) {
        this.enabled = buf.readBoolean();
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeBoolean(this.enabled);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer player = ctx.get().getSender();
            if (player == null) return;
            WireDebugServer.set(player, this.enabled);
        });
        ctx.get().setPacketHandled(true);
    }
}
