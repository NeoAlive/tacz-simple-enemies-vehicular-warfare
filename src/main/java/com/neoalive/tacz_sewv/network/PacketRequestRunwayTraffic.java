package com.neoalive.tacz_sewv.network;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Supplier;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.PacketDistributor;

import com.neoalive.tacz_sewv.airport.AirportRegistry;
import com.neoalive.tacz_sewv.airport.RunwayTraffic;
import com.neoalive.tacz_sewv.block.RunwayBlockEntity;
import com.neoalive.tacz_sewv.util.LoadedTerrain;

public record PacketRequestRunwayTraffic(BlockPos pos) {

    private static final Map<ServerPlayer, Long> LAST_REQUEST = new WeakHashMap<>();

    public PacketRequestRunwayTraffic(FriendlyByteBuf buf) {
        this(buf.readBlockPos());
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeBlockPos(pos);
    }

    public void handle(Supplier<NetworkEvent.Context> context) {
        context.get().enqueueWork(() -> {
            ServerPlayer player = context.get().getSender();
            if (player == null || !player.blockPosition().closerThan(pos, 8)) return;
            var level = player.serverLevel();
            long now = level.getGameTime();
            Long last = LAST_REQUEST.get(player);
            if (last != null && now >= last && now - last < 15) return;
            LAST_REQUEST.put(player, now);
            if (!LoadedTerrain.loadedAt(level, pos) || !(level.getBlockEntity(pos) instanceof RunwayBlockEntity)) return;
            var airport = AirportRegistry.get(level).entries().get(pos.asLong());
            var packet = new PacketRunwayTraffic(pos, 0, 0, 0, 0, 0, List.of());
            if (airport != null) {
                var slots = airport.slots();
                packet = new PacketRunwayTraffic(pos, airport.length(), airport.width(), airport.headingDeg(),
                        slots.capacity(), RunwayTraffic.freeStands(level, slots),
                        RunwayTraffic.contacts(level, slots, PacketRunwayTraffic.MAX_CONTACTS));
            }
            NetworkHandler.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
        });
        context.get().setPacketHandled(true);
    }
}
