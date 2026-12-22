package com.neoalive.tacz_sewv.client;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import javax.annotation.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import com.neoalive.tacz_sewv.entity.unit.PmcCommanderEntity;
import com.neoalive.tacz_sewv.init.ModEntities;
import com.neoalive.tacz_sewv.map.VehicleMarker;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketJoinPlatoon;

/**
 * Which commander a Join order means, for the wheel and the map. Every loaded one counts at any distance: the
 * server's unit sync reaches far past what the client tracks.
 */
public final class PlatoonJoin {

    /** {@code id} is the commander, or the hull he rides. The server resolves either. */
    public record Leader(int id, int driverId, Vec3 pos, Component name, @Nullable AABB box, int entityId) {}

    private PlatoonJoin() {}

    /** The player's loaded commanders in this dimension. */
    public static Collection<Leader> known() {
        Map<Integer, Leader> out = new HashMap<>();
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return out.values();
        Component title = ModEntities.PMC_COMMANDER.get().getDescription();
        for (VehicleMarker m : MapMarkers.markers()) {
            if (m.allegiance() != VehicleMarker.Allegiance.OWN || !m.isCommanderUnit()
                    || !m.dimension().equals(mc.level.dimension())) continue;
            out.put(m.vehicleId(), new Leader(m.vehicleId(), m.driverId(), new Vec3(m.x(), m.y() + 1.0D, m.z()), title,
                    null, m.vehicleId()));
        }
        for (Entity e : mc.level.entitiesForRendering()) {
            if (!(e instanceof PmcCommanderEntity c) || !c.isAlive() || !c.isOwnedBy(mc.player)) continue;
            Entity body = c.getRootVehicle();
            Leader synced = out.get(body.getId());
            out.put(body.getId(), new Leader(body.getId(), synced != null ? synced.driverId() : c.getId(),
                    c.getEyePosition(), c.getDisplayName(), body.getBoundingBox(), c.getId()));
        }
        return out.values();
    }

    /** The commander there is no need to ask about: the only one among the units, else the only one there is. */
    @Nullable
    public static Leader obvious(Collection<Integer> units) {
        Collection<Leader> known = known();
        List<Leader> picked = known.stream().filter(l -> units.contains(l.entityId()) || units.contains(l.driverId())
                || units.contains(l.id())).toList();
        if (picked.size() == 1) return picked.get(0);
        return picked.isEmpty() && known.size() == 1 ? known.iterator().next() : null;
    }

    /** The commander under the crosshair, else the one nearest to it. Null only when there is none. */
    @Nullable
    public static Leader aimed(Player player) {
        Vec3 eye = player.getEyePosition(1.0F);
        Vec3 look = player.getViewVector(1.0F);
        Leader hit = null;
        double closest = Double.MAX_VALUE;
        Leader near = null;
        double widest = -2.0;
        for (Leader l : known()) {
            Vec3 to = l.pos().subtract(eye);
            if (l.box() != null) {
                Optional<Vec3> at = l.box().clip(eye, eye.add(look.scale(to.length() + l.box().getSize() * 2.0)));
                if (at.isPresent() && eye.distanceTo(at.get()) < closest) {
                    closest = eye.distanceTo(at.get());
                    hit = l;
                }
            }
            double facing = to.normalize().dot(look);
            if (facing > widest) {
                widest = facing;
                near = l;
            }
        }
        return hit != null ? hit : near;
    }

    /** The commander nearest to a point on the map. */
    @Nullable
    public static Leader nearest(double x, double z) {
        return known().stream().min(Comparator.comparingDouble(l -> Math.hypot(l.pos().x - x, l.pos().z - z)))
                .orElse(null);
    }

    public static void send(List<Integer> units, Leader leader) {
        NetworkHandler.CHANNEL.sendToServer(new PacketJoinPlatoon(units, leader.id()));
    }
}
