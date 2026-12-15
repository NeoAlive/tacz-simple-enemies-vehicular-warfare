package com.neoalive.tacz_sewv.airport;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;

import com.neoalive.tacz_sewv.compat.NeoArmsCompat;
import com.neoalive.tacz_sewv.compat.NeoArmsShipAccess;

/**
 * Neo Arms ship helipads as "land on helipad" targets. Not SavedData: a pad exists only while its
 * ship holds station, and is re-derived from the entity every time. A pad handed to a pilot is
 * remembered by block position so the flight goal can resolve the deck height and settle radius
 * for it ({@link #touchdownY}, {@link #isShipPad}).
 */
public final class ShipHelipads {

    /** Pad block to ship entity id, for pads handed out by {@link #nearestFree}. */
    private static final Map<Long, Integer> HANDED_OUT = new ConcurrentHashMap<>();
    /** A pad may drift this far (blocks) from where it was handed out and still be the same pad. */
    private static final double SAME_PAD = 2.0;

    private ShipHelipads() {}

    public record Found(BlockPos pad, double distSq) {}

    /** Nearest free pad on a station-keeping ship within {@code radius}, skipping {@code claimed}. */
    @Nullable
    public static Found nearestFree(ServerLevel level, BlockPos from, double radius, Set<BlockPos> claimed,
                                    boolean[] anyInRange) {
        if (!NeoArmsCompat.present() || radius <= 0.0) return null;
        double r2 = radius * radius;
        Found best = null;
        AABB box = new AABB(from).inflate(radius, 256.0, radius);
        for (Entity ship : level.getEntities((Entity) null, box, NeoArmsShipAccess::isShip)) {
            NeoArmsShipAccess.Pad pad = NeoArmsShipAccess.pad(ship, true);
            if (pad == null) continue;
            BlockPos pos = BlockPos.containing(pad.center());
            double d = pos.distSqr(from);
            if (d > r2) continue;
            anyInRange[0] = true;
            if (claimed.contains(pos) || NeoArmsShipAccess.parkedHelicopter(ship) != null) continue;
            if (best == null || d < best.distSq()) {
                best = new Found(pos, d);
            }
        }
        if (best != null) {
            Entity ship = shipNear(level, best.pad());
            if (ship != null) HANDED_OUT.put(best.pad().asLong(), ship.getId());
        }
        return best;
    }

    /** True when {@code pad} was handed out as a ship pad and that ship is still there. */
    public static boolean isShipPad(ServerLevel level, BlockPos pad) {
        return resolve(level, pad) != null;
    }

    /** Deck-top Y to settle at for a ship pad, or null when {@code pad} is not (or no longer) one. */
    @Nullable
    public static Double touchdownY(ServerLevel level, BlockPos pad) {
        NeoArmsShipAccess.Pad p = resolve(level, pad);
        return p == null ? null : p.center().y;
    }

    @Nullable
    private static NeoArmsShipAccess.Pad resolve(ServerLevel level, BlockPos pad) {
        Integer id = HANDED_OUT.get(pad.asLong());
        if (id == null) return null;
        Entity ship = level.getEntity(id);
        NeoArmsShipAccess.Pad p = NeoArmsShipAccess.pad(ship, false);
        if (p == null) {
            HANDED_OUT.remove(pad.asLong());
            return null;
        }
        double dx = p.center().x - (pad.getX() + 0.5);
        double dz = p.center().z - (pad.getZ() + 0.5);
        if (dx * dx + dz * dz > SAME_PAD * SAME_PAD) {
            // Ship went underway: the handed-out spot is just water now.
            HANDED_OUT.remove(pad.asLong());
            return null;
        }
        return p;
    }

    @Nullable
    private static Entity shipNear(ServerLevel level, BlockPos pad) {
        AABB box = new AABB(pad).inflate(16.0);
        for (Entity ship : level.getEntities((Entity) null, box, NeoArmsShipAccess::isShip)) {
            NeoArmsShipAccess.Pad p = NeoArmsShipAccess.pad(ship, true);
            if (p != null && BlockPos.containing(p.center()).equals(pad)) return ship;
        }
        return null;
    }
}
