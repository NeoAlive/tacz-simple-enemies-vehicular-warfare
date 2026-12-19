package com.neoalive.tacz_sewv.network;

import java.util.Map;
import java.util.function.Supplier;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;
import com.neoalive.tacz_sewv.util.PoolEditRevision;
import com.neoalive.tacz_sewv.util.PoolEditorAccess;
import com.neoalive.tacz_sewv.util.VehiclePoolCatalogSource;
import com.neoalive.tacz_sewv.util.WorldTargetStack;

/** Client to server: replace every faction's target priority stack with the editor's copy. */
public class PacketUpdateTargetStack {

    private final Map<TankFaction, WorldTargetStack.Stack> stacks;
    private final int editedMask;
    private final int inheritMask;
    private final long revision;

    public PacketUpdateTargetStack(Map<TankFaction, WorldTargetStack.Stack> stacks, int editedMask,
                                   int inheritMask, long revision) {
        this.stacks = stacks;
        this.editedMask = editedMask;
        this.inheritMask = inheritMask;
        this.revision = revision;
    }

    public PacketUpdateTargetStack(FriendlyByteBuf buf) {
        this(PacketOpenTargetStack.readStacks(buf), buf.readVarInt(), buf.readVarInt(), buf.readVarLong());
    }

    public void encode(FriendlyByteBuf buf) {
        PacketOpenTargetStack.writeStacks(buf, this.stacks);
        buf.writeVarInt(this.editedMask);
        buf.writeVarInt(this.inheritMask);
        buf.writeVarLong(this.revision);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer player = ctx.get().getSender();
            if (player == null || !PoolEditorAccess.mayEdit(player)) return;
            if (PoolEditRevision.current(player, false) != this.revision) {
                player.displayClientMessage(Component.translatable("message.tacz_sewv.target_stack.edit_stale"), true);
                return;
            }
            WorldTargetStack data = WorldTargetStack.get(player.serverLevel());
            for (TankFaction f : TankFaction.values()) {
                WorldTargetStack.Stack s = this.stacks.get(f);
                int bit = 1 << f.ordinal();
                if ((this.inheritMask & bit) != 0) {
                    data.inherit(f);
                    continue;
                }
                if ((this.editedMask & bit) == 0 || s == null) continue;
                // Parsed and cleaned again here: the client's copy is never trusted.
                data.set(f, s.priority(), s.excluded(), VehiclePoolCatalogSource::isVehicleId);
            }
            PoolEditRevision.changed(player, false);
            player.displayClientMessage(Component.translatable("message.tacz_sewv.target_stack.saved"), true);
        });
        ctx.get().setPacketHandled(true);
    }
}
