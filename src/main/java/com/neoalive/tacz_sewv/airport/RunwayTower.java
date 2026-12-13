package com.neoalive.tacz_sewv.airport;

import java.util.HashMap;
import java.util.Map;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import com.neoalive.tacz_sewv.wing.ground.TowerQueue;

/**
 * The world side of {@link TowerQueue}: one queue per strip, keyed by its threshold, per dimension.
 * Transient. A queue forgets whoever stops asking, so a dead or unloaded aircraft frees the lane
 * on its own; only the whole map is dropped when the server stops.
 */
public final class RunwayTower {

    private static final Map<ResourceKey<Level>, Map<Long, TowerQueue>> TOWERS = new HashMap<>();

    private RunwayTower() {}

    private static TowerQueue queue(Level level, long runway) {
        return TOWERS.computeIfAbsent(level.dimension(), k -> new HashMap<>())
                .computeIfAbsent(runway, k -> new TowerQueue());
    }

    /** Ask for the lane; true when {@code hullId} holds it. */
    public static boolean request(Level level, long runway, int hullId, double priority) {
        return queue(level, runway).request(hullId, priority, level.getGameTime());
    }

    public static void release(Level level, long runway, int hullId) {
        release(level, runway, hullId, 0L);
    }

    /** As above, closing the lane for {@code gap} ticks after it (departure spacing). */
    public static void release(Level level, long runway, int hullId, long gap) {
        Map<Long, TowerQueue> byRunway = TOWERS.get(level.dimension());
        TowerQueue q = byRunway == null ? null : byRunway.get(runway);
        if (q == null) return;
        long now = level.getGameTime();
        q.release(hullId, now, gap);
        if (q.idle() && !q.closed(now)) byRunway.remove(runway);
    }

    /** Aircraft ahead of {@code hullId}: 0 holds the lane, -1 not queued. */
    public static int position(Level level, long runway, int hullId) {
        Map<Long, TowerQueue> byRunway = TOWERS.get(level.dimension());
        TowerQueue q = byRunway == null ? null : byRunway.get(runway);
        if (q == null) return -1;
        q.expire(level.getGameTime());
        return q.position(hullId);
    }

    @SubscribeEvent
    public static void onLeave(EntityLeaveLevelEvent event) {
        if (!event.getLevel().isClientSide() && event.getEntity() instanceof VehicleEntity hull) {
            RunwayTraffic.leave(hull);
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        TOWERS.clear();
    }
}
