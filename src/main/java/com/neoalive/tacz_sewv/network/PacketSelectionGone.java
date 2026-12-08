package com.neoalive.tacz_sewv.network;

import java.util.List;
import java.util.function.Supplier;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import com.neoalive.tacz_sewv.client.TdtSelection;

/** Server to client: selected unit ids the server no longer holds; the selection drops them. */
public final class PacketSelectionGone {

    private final List<Integer> ids;

    public PacketSelectionGone(List<Integer> ids) {
        this.ids = ids;
    }

    public PacketSelectionGone(FriendlyByteBuf buf) {
        this.ids = PacketSelectionCheck.readIds(buf);
    }

    public void encode(FriendlyByteBuf buf) {
        PacketSelectionCheck.writeIds(buf, this.ids);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> TdtSelection.dropGone(this.ids)));
        ctx.get().setPacketHandled(true);
    }
}
