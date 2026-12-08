package com.neoalive.tacz_sewv.network;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.PacketDistributor;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.invasion.PmcOwnerSupport;

/**
 * Client to server: which of these selected unit ids, ones the client cannot see, are gone for good. A unit
 * that unloads comes back with a new network id, so an id no level holds can never be ordered again, whether
 * the unit died out of view or not. Answered with {@link PacketSelectionGone}.
 */
public final class PacketSelectionCheck {

    static final int MAX_IDS = 512;

    private final List<Integer> ids;

    public PacketSelectionCheck(List<Integer> ids) {
        this.ids = ids;
    }

    public PacketSelectionCheck(FriendlyByteBuf buf) {
        this.ids = readIds(buf);
    }

    public void encode(FriendlyByteBuf buf) {
        writeIds(buf, this.ids);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer player = ctx.get().getSender();
            if (player == null) return;
            List<Integer> gone = new ArrayList<>();
            for (int id : this.ids) {
                if (!liveOwned(player, id)) gone.add(id);
            }
            if (!gone.isEmpty()) {
                NetworkHandler.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new PacketSelectionGone(gone));
            }
        });
        ctx.get().setPacketHandled(true);
    }

    /** A live PMC of this player's in any loaded level; a downed unit is alive and still counts. */
    private static boolean liveOwned(ServerPlayer player, int id) {
        for (ServerLevel level : player.server.getAllLevels()) {
            if (level.getEntity(id) instanceof PmcUnitEntity pmc) {
                return pmc.isAlive() && PmcOwnerSupport.isOwner(player, pmc);
            }
        }
        return false;
    }

    static List<Integer> readIds(FriendlyByteBuf buf) {
        int n = buf.readVarInt();
        if (n < 0 || n > MAX_IDS) throw new IllegalArgumentException("id list size out of range: " + n);
        List<Integer> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) out.add(buf.readVarInt());
        return out;
    }

    static void writeIds(FriendlyByteBuf buf, List<Integer> ids) {
        int n = Math.min(ids.size(), MAX_IDS);
        buf.writeVarInt(n);
        for (int i = 0; i < n; i++) buf.writeVarInt(ids.get(i));
    }
}
