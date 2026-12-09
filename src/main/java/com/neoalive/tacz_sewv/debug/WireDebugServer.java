package com.neoalive.tacz_sewv.debug;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.network.PacketDistributor;

import com.neoalive.tacz_sewv.entity.ai.sensor.CombatantIndex;
import com.neoalive.tacz_sewv.fob.FobInstance;
import com.neoalive.tacz_sewv.fob.FobManager;
import com.neoalive.tacz_sewv.fob.FobSupport;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketWireDebugState;

/**
 * OP/creative subscribers for the in-world wireframe overlay. Heartbeats FOB XZ rects and
 * CombatantIndex points; nothing is sent when the set is empty.
 */
public final class WireDebugServer {

    private static final int HEARTBEAT_TICKS = 10;
    private static final double FOB_RADIUS = 256.0;
    private static final double COMBATANT_RADIUS = 96.0;
    private static final int MAX_COMBATANTS = 128;

    private static final Set<UUID> SUBSCRIBERS = new HashSet<>();

    private WireDebugServer() {}

    public static void set(ServerPlayer player, boolean enabled) {
        if (!enabled) {
            SUBSCRIBERS.remove(player.getUUID());
            send(player, PacketWireDebugState.clear());
            return;
        }
        if (!allowed(player)) {
            SUBSCRIBERS.remove(player.getUUID());
            send(player, PacketWireDebugState.refused());
            return;
        }
        SUBSCRIBERS.add(player.getUUID());
        send(player, build(player));
    }

    private static boolean allowed(ServerPlayer player) {
        return player.hasPermissions(2) || player.isCreative() || player.isSpectator();
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || SUBSCRIBERS.isEmpty()) return;
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % HEARTBEAT_TICKS != 0) return;
        for (UUID id : SUBSCRIBERS.toArray(new UUID[0])) {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player == null || !allowed(player)) {
                SUBSCRIBERS.remove(id);
                if (player != null) send(player, PacketWireDebugState.clear());
                continue;
            }
            send(player, build(player));
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            SUBSCRIBERS.remove(player.getUUID());
        }
    }

    @SubscribeEvent
    public static void onStop(ServerStoppedEvent event) {
        SUBSCRIBERS.clear();
    }

    private static PacketWireDebugState build(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        List<PacketWireDebugState.FobEntry> fobs = new ArrayList<>();
        double px = player.getX();
        double pz = player.getZ();
        for (FobInstance fob : FobManager.get(level).all()) {
            if (fob.commandPos == null) continue;
            double dx = fob.commandPos.getX() + 0.5 - px;
            double dz = fob.commandPos.getZ() + 0.5 - pz;
            if (dx * dx + dz * dz > FOB_RADIUS * FOB_RADIUS) continue;
            if (fob.cachedMasterAabb == null) {
                FobSupport.refreshCachedAabbs(fob, level);
            }
            float bandY = fob.commandPos.getY() + 0.5f;
            fobs.add(new PacketWireDebugState.FobEntry(
                    bandY,
                    boxOrNull(fob.cachedBufferAabb),
                    boxOrNull(fob.cachedMasterAabb),
                    boxOrNull(fob.cachedStockpileAabb),
                    boxOrNull(fob.cachedParkingAabb)));
        }

        List<PacketWireDebugState.Combatant> combatants = new ArrayList<>();
        CombatantIndex.Snapshot snap = CombatantIndex.snapshot(level);
        if (snap != null) {
            double py = player.getY();
            List<CombatantIndex.Entry> hit = snap.query(
                    px, pz, COMBATANT_RADIUS, py - 64.0, py + 128.0);
            int n = Math.min(hit.size(), MAX_COMBATANTS);
            for (int i = 0; i < n; i++) {
                combatants.add(new PacketWireDebugState.Combatant(hit.get(i)));
            }
        }
        return PacketWireDebugState.data(fobs, combatants);
    }

    private static PacketWireDebugState.FobBox boxOrNull(AABB box) {
        return box == null ? null : PacketWireDebugState.FobBox.of(box);
    }

    private static void send(ServerPlayer player, PacketWireDebugState packet) {
        NetworkHandler.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }
}
