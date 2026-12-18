package com.neoalive.tacz_sewv.network;

import java.util.function.Supplier;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import com.neoalive.tacz_sewv.client.gui.PoolMenuScreen;

/** Server to client: open the /sewv pool chooser. */
public class PacketOpenPoolMenu {

    private final boolean global;

    public PacketOpenPoolMenu(boolean global) {
        this.global = global;
    }

    public PacketOpenPoolMenu(FriendlyByteBuf buf) {
        this(buf.readBoolean());
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeBoolean(this.global);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> PoolMenuScreen.open(this.global)));
        ctx.get().setPacketHandled(true);
    }
}
