package com.neoalive.tacz_sewv.network;

import java.util.function.Supplier;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import com.neoalive.tacz_sewv.client.gui.PoolMenuScreen;

/** Server to client: open the /sewv pool chooser. */
public class PacketOpenPoolMenu {

    public PacketOpenPoolMenu() {}

    public PacketOpenPoolMenu(FriendlyByteBuf buf) {}

    public void encode(FriendlyByteBuf buf) {}

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> PoolMenuScreen::open));
        ctx.get().setPacketHandled(true);
    }
}
