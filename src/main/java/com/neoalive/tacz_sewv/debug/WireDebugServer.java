package com.neoalive.tacz_sewv.debug;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.network.PacketDistributor;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.bridge.IFormationMember;
import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.entity.ai.formation.GroundSnap;
import com.neoalive.tacz_sewv.entity.ai.sensor.CombatantIndex;
import com.neoalive.tacz_sewv.entity.ai.support.AutoFormation;
import com.neoalive.tacz_sewv.entity.ai.support.VehicleFormation;
import com.neoalive.tacz_sewv.fob.FobInstance;
import com.neoalive.tacz_sewv.fob.FobManager;
import com.neoalive.tacz_sewv.fob.FobSupport;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketWireDebugState;
import com.neoalive.tacz_sewv.util.LoadedTerrain;

/**
 * OP/creative subscribers for the in-world wireframe overlay. Heartbeats FOB XZ rects,
 * CombatantIndex points and formation slots (live ones, and each auto formation's last ground
 * probe); nothing is sent when the set is empty.
 */
public final class WireDebugServer {

    private static final int HEARTBEAT_TICKS = 10;
    private static final double FOB_RADIUS = 256.0;
    private static final double COMBATANT_RADIUS = 96.0;
    private static final int MAX_COMBATANTS = 128;
    private static final double FORMATION_RADIUS = 96.0;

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
        return PacketWireDebugState.data(fobs, combatants, formations(player, level));
    }

    private static List<PacketWireDebugState.Formation> formations(ServerPlayer player, ServerLevel level) {
        List<PacketWireDebugState.Formation> out = new ArrayList<>();
        // Live: every formed unit's real slot, one entry per formation group.
        Map<Long, List<PmcUnitEntity>> groups = new HashMap<>();
        for (PmcUnitEntity pmc : level.getEntitiesOfClass(PmcUnitEntity.class,
                player.getBoundingBox().inflate(FORMATION_RADIUS), p -> p.isAlive() && VehicleFormation.forwardOf(p) != null)) {
            groups.computeIfAbsent(((IFormationMember) pmc).sewv$getFormationGroup(), k -> new ArrayList<>()).add(pmc);
        }
        for (List<PmcUnitEntity> members : groups.values()) {
            PmcUnitEntity first = members.get(0);
            ServerPlayer owner = first.getOwnerUUID() == null ? null
                    : level.getServer().getPlayerList().getPlayer(first.getOwnerUUID());
            Vec3 commander = owner != null ? owner.position() : first.position();
            Vec3 anchor = VehicleFormation.resolveAnchor(first, commander);
            Vec3 fwd = VehicleFormation.forwardOf(first);
            if (anchor == null || fwd == null) continue;
            float[] slots = new float[members.size() * 3];
            boolean[] pass = new boolean[members.size()];
            int n = 0;
            for (PmcUnitEntity pmc : members) {
                Vec3 c = VehicleFormation.formationSlotCenter(pmc, commander);
                if (c == null) continue;
                slots[n * 3] = (float) c.x;
                slots[n * 3 + 1] = groundY(level, c.x, c.z, anchor.y);
                slots[n * 3 + 2] = (float) c.z;
                pass[n++] = true;
            }
            out.add(new PacketWireDebugState.Formation(PacketWireDebugState.Formation.LIVE, (float) anchor.x,
                    (float) anchor.y, (float) anchor.z, (float) fwd.x, (float) fwd.z,
                    java.util.Arrays.copyOf(slots, n * 3), java.util.Arrays.copyOf(pass, n)));
        }
        // Auto: the probe the last re-form chose, rejected slots included.
        long now = level.getGameTime();
        int cooldown = SewvConfig.AUTO_FORMATION_COOLDOWN_TICKS.get();
        for (AutoFormation.State s : AutoFormation.states().values()) {
            if (s.anchor().distanceToSqr(player.position()) > FORMATION_RADIUS * FORMATION_RADIUS) continue;
            Vec3[] probe = s.fit().slots();
            float[] slots = new float[probe.length * 3];
            for (int i = 0; i < probe.length; i++) {
                slots[i * 3] = (float) probe[i].x;
                slots[i * 3 + 1] = groundY(level, probe[i].x, probe[i].z, s.anchor().y);
                slots[i * 3 + 2] = (float) probe[i].z;
            }
            Vec3 fwd = VehicleFormation.forwardOfYaw(s.yaw());
            byte style = now - s.formedAt() < cooldown ? PacketWireDebugState.Formation.AUTO_COOLING
                    : PacketWireDebugState.Formation.AUTO_READY;
            out.add(new PacketWireDebugState.Formation(style, (float) s.anchor().x, (float) s.anchor().y,
                    (float) s.anchor().z, (float) fwd.x, (float) fwd.z, slots, s.fit().pass()));
        }
        return out;
    }

    /** Slot boxes sit on the ground; never loads a chunk for it. */
    private static float groundY(ServerLevel level, double x, double z, double anchorY) {
        if (!LoadedTerrain.loadedAt(level, net.minecraft.util.Mth.floor(x), net.minecraft.util.Mth.floor(z))) {
            return (float) anchorY;
        }
        return (float) GroundSnap.groundY(level, x, z, anchorY);
    }

    private static PacketWireDebugState.FobBox boxOrNull(AABB box) {
        return box == null ? null : PacketWireDebugState.FobBox.of(box);
    }

    private static void send(ServerPlayer player, PacketWireDebugState packet) {
        NetworkHandler.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }
}
