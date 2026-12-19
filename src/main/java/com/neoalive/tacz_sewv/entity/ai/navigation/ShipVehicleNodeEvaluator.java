package com.neoalive.tacz_sewv.entity.ai.navigation;

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.BlockPathTypes;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.SwimNodeEvaluator;

import com.neoalive.tacz_sewv.entity.ai.support.WaterSupport;
import com.neoalive.tacz_sewv.util.LoadedTerrain;

/** Surface routing over a beam-sized corridor, with depth and turn room as route preferences. */
public class ShipVehicleNodeEvaluator extends SwimNodeEvaluator {

    private static final int COMFORTABLE_DEPTH = 3;
    private static final int[] DX = {1, 0, -1, 0};
    private static final int[] DZ = {0, 1, 0, -1};
    private final Node[] sides = new Node[4];
    private final Long2ByteOpenHashMap depths = new Long2ByteOpenHashMap();
    private Entity hull;
    private int half;
    private int waterY;
    private int turnRoom;
    private int draft;

    public ShipVehicleNodeEvaluator() {
        super(false);
    }

    public static int halfFootprint(Entity hull) {
        return Math.max(0, Mth.ceil(ShipFootprint.of(hull).halfBeam() - 0.5));
    }

    @Override
    public void prepare(PathNavigationRegion region, Mob mob) {
        super.prepare(region, mob);
        this.hull = mob.getVehicle();
        this.half = hull == null ? 0 : halfFootprint(hull);
        var pos = hull == null ? mob.blockPosition() : hull.blockPosition();
        Integer surface = WaterSupport.navigationY(mob.level(), pos);
        this.waterY = surface == null ? pos.getY() - 1 : surface;
        this.depths.clear();
        this.turnRoom = hull == null ? 0 : Math.min(24, Mth.ceil(ShipFootprint.of(hull).radius()));
        this.draft = hull == null ? 1 : ShipFootprint.of(hull).draft();
    }

    @Override
    public Node getStart() {
        BlockPos at = hull == null ? mob.blockPosition() : hull.blockPosition();
        return getNode(at.getX() - half, waterY, at.getZ() - half);
    }

    @Override
    public void done() {
        super.done();
        this.hull = null;
        this.depths.clear();
    }

    @Override
    protected Node findAcceptedNode(int x, int y, int z) {
        int shallowest = COMFORTABLE_DEPTH;
        for (int dx = 0; dx <= 2 * half; dx++) {
            for (int dz = 0; dz <= 2 * half; dz++) {
                int depth = depth(x + dx, y, z + dz);
                if (depth < draft) return null;
                shallowest = Math.min(shallowest, depth);
            }
        }
        Node node = getNode(x, y, z);
        node.type = BlockPathTypes.WATER;
        node.costMalus = (COMFORTABLE_DEPTH - shallowest) * 2.0F;
        if (turnRoom > half + 1) {
            for (int i = 0; i < 4; i++) {
                if (depth(x + half + DX[i] * turnRoom, y, z + half + DZ[i] * turnRoom) == 0) {
                    node.costMalus += 0.75F;
                }
            }
        }
        return node;
    }

    private int depth(int x, int y, int z) {
        long key = BlockPos.asLong(x, y, z);
        byte cached = depths.get(key);
        if (cached == 0) {
            cached = (byte) (LoadedTerrain.loadedAt(mob.level(), x, z)
                    ? WaterSupport.depthAt(this.level, x, y, z, COMFORTABLE_DEPTH) + 1 : 1);
            depths.put(key, cached);
        }
        return cached - 1;
    }

    @Override
    public int getNeighbors(Node[] nodes, Node node) {
        int found = 0;
        for (int i = 0; i < 4; i++) {
            Node next = findAcceptedNode(node.x + DX[i], node.y, node.z + DZ[i]);
            sides[i] = next;
            if (isNodeValid(next)) nodes[found++] = next;
        }
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            if (sides[i] == null || sides[j] == null) continue;
            Node diagonal = findAcceptedNode(node.x + DX[i] + DX[j], node.y, node.z + DZ[i] + DZ[j]);
            if (isNodeValid(diagonal)) nodes[found++] = diagonal;
        }
        return found;
    }
}
