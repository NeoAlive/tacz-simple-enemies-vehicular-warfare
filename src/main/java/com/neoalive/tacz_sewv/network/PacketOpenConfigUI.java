package com.neoalive.tacz_sewv.network;

import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import com.neoalive.tacz_sewv.client.ConfigUIClient;
import com.neoalive.tacz_sewv.config.ConfigWireCodec;

/** Server to client: open a server settings scope and the client settings. */
public record PacketOpenConfigUI(boolean canEditServer, boolean global, long revision,
                                 Map<Integer, Object> values, Map<Integer, Object> pack,
                                 Set<Integer> overrides, Set<Integer> pinned) {

    public PacketOpenConfigUI(FriendlyByteBuf buf) {
        this(buf.readBoolean(), buf.readBoolean(), buf.readVarLong(),
                ConfigWireCodec.readSnapshot(buf), ConfigWireCodec.readSnapshot(buf),
                ConfigWireCodec.readIndices(buf), ConfigWireCodec.readIndices(buf));
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeBoolean(this.canEditServer);
        buf.writeBoolean(this.global);
        buf.writeVarLong(this.revision);
        ConfigWireCodec.writeSnapshot(buf, this.values);
        ConfigWireCodec.writeSnapshot(buf, this.pack);
        buf.writeCollection(this.overrides, FriendlyByteBuf::writeVarInt);
        buf.writeCollection(this.pinned, FriendlyByteBuf::writeVarInt);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> ConfigUIClient.open(this)));
        ctx.get().setPacketHandled(true);
    }
}
