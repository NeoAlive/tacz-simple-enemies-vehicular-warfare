package com.neoalive.tacz_sewv.network;

import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import com.neoalive.tacz_sewv.config.ConfigApplier;
import com.neoalive.tacz_sewv.config.ConfigWireCodec;

/** Client to server: apply settings edited in the selected server scope. */
public record PacketSaveConfigUI(boolean global, long revision, Map<Integer, String> changes, Set<Integer> resets) {

    public PacketSaveConfigUI(FriendlyByteBuf buf) {
        this(buf.readBoolean(), buf.readVarLong(), ConfigWireCodec.readDraftChanges(buf),
                ConfigWireCodec.readIndices(buf));
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeBoolean(this.global);
        buf.writeVarLong(this.revision);
        ConfigWireCodec.writeDraftChanges(buf, this.changes);
        buf.writeCollection(this.resets, FriendlyByteBuf::writeVarInt);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            var player = ctx.get().getSender();
            if (player != null) ConfigApplier.applyServer(player, this.global, this.revision, this.changes, this.resets);
        });
        ctx.get().setPacketHandled(true);
    }
}
