package com.neoalive.tacz_sewv.entity.ai.sensor;

import java.util.List;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.entity.ai.core.HullFacts;
import com.neoalive.tacz_sewv.entity.ai.core.VehicleTargeting;
import com.neoalive.tacz_sewv.entity.ai.navigation.HullDims;
import com.neoalive.tacz_sewv.util.LoadedTerrain;

/**
 * Terrain sensing for {@link DriveHelicopterGoal}: what an airframe must not fly into.
 *
 * <p>Probes actual blocks rather than the heightmap the collective follows, so overhangs,
 * arches and interiors are judged correctly — and allied airframes, which no block probe
 * can see and which is the whole reason helicopters used to fly through each other.
 *
 * <p>Unloaded columns are treated as blocked rather than sync-loaded: a whisker that reaches
 * past the plane's single chunk ticket must not {@code managedBlock} the server thread waiting
 * on chunk futures. Heightmap skips empty air under the slab; the far band steps coarser than
 * the near band because cruise does not need 1-block resolution at 80 blocks.
 */
public final class AirTerrainSensor extends TerrainSensor {

    /**
     * Separation bubble grown around every allied airframe on top of our own half-width.
     * Point-sampling against a bare bounding box is fine for a wall that isn't going
     * anywhere; two aircraft close at their COMBINED speed, so the bubble is what makes a
     * bearing read as blocked while there is still room to turn out of it, rather than at
     * the moment of contact.
     */
    private static final double CLEARANCE = 4.0;

    /** First this many blocks of the probe keep 1-block resolution. */
    private static final double NEAR_BAND = 16.0;
    /** Step beyond {@link #NEAR_BAND} — halves far-field samples at cruise reach. */
    private static final double FAR_STEP = 2.0;

    public AirTerrainSensor(AbstractUnit unit) {
        super(unit);
    }

    /**
     * True when flying {@code distance} blocks along {@code dir} keeps the hull slab — its
     * height, with a block of margin above and below — free of collidable blocks and of
     * allied airframes.
     */
    @Override
    public boolean headingClear(Vec3 dir, double distance) {
        Level level = this.unit.level();
        double startX = this.vehicle.getX();
        double startZ = this.vehicle.getZ();
        int yBottom = Mth.floor(this.vehicle.getY()) - 1;
        int yTop = Mth.floor(this.vehicle.getY() + this.vehicle.getBbHeight()) + 1;
        double half = halfWidth();
        // The bounding box is much narrower than a wingspan; the OBBs know the real width.
        double side = Math.max(half, HullDims.of(this.vehicle).halfWidth());
        double sideX = -dir.z * side;
        double sideZ = dir.x * side;
        boolean wide = side >= 1.0;
        List<AABB> traffic = obstacles(distance);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        for (double d = half + 1.0; d <= half + distance; ) {
            double along = d - half;
            double sampleX = startX + dir.x * d;
            double sampleZ = startZ + dir.z * d;
            if (isBlockedByAircraft(traffic, sampleX, sampleZ, yBottom, yTop)) return false;

            if (blockedAt(level, pos, sampleX, sampleZ, yBottom, yTop)) return false;
            // Wingtips every FAR_STEP blocks: a tower beside the centreline still meets the wing.
            if (wide && Math.round(along) % 2 == 0
                    && (blockedAt(level, pos, sampleX + sideX, sampleZ + sideZ, yBottom, yTop)
                            || blockedAt(level, pos, sampleX - sideX, sampleZ - sideZ, yBottom, yTop))) {
                return false;
            }

            d += along <= NEAR_BAND ? 1.0 : FAR_STEP;
        }
        return true;
    }

    private static boolean blockedAt(Level level, BlockPos.MutableBlockPos pos, double x, double z,
                                     int yBottom, int yTop) {
        int px = Mth.floor(x);
        int pz = Mth.floor(z);
        // Never getBlockState into an unloaded chunk; that path managedBlocks the server.
        if (!LoadedTerrain.loaded(level, px >> 4, pz >> 4)) return true;
        return !Double.isNaN(slabTop(level, pos, px, pz, yBottom, yTop));
    }

    /**
     * The slab probe, shared with the helicopter tactical bias ({@code heli.WorldObstacleField}):
     * whether column (px, pz) has a collidable block in [yBottom, yTop]. Returns NaN when the slab is
     * clear, else the column's WORLD_SURFACE top (trees count), which is what a climb must clear. The
     * caller checks the chunk is loaded; this never loads one.
     */
    public static double slabTop(Level level, BlockPos.MutableBlockPos pos, int px, int pz, int yBottom, int yTop) {
        // Cruise slab is usually empty air: one heightmap read beats a Y loop of collision shapes.
        int surface = level.getHeight(Heightmap.Types.WORLD_SURFACE, px, pz);
        if (surface < yBottom) return Double.NaN;
        for (int y = yBottom; y <= yTop; y++) {
            if (!level.getBlockState(pos.set(px, y, pz)).getCollisionShape(level, pos).isEmpty()) return surface;
        }
        return Double.NaN;
    }

    /**
     * Allied airframes and wrecks (still a hull hanging in the air on its way down); enemy
     * hulls are NOT, since the combat profile deliberately flies AT its target.
     *
     * <p>Restricted to helicopters on top of the ground sensor's rule: a ground hull is never
     * a flight hazard at cruise, and while the slab test would reject it anyway, keeping it
     * out of the scan means the common case — nothing but tanks below — pays nothing.
     */
    @Override
    protected List<AABB> buildObstacles(double reach) {
        double half = halfWidth();
        double horizontal = reach + half + CLEARANCE + 1.0;
        AABB search = this.vehicle.getBoundingBox()
                .inflate(horizontal, this.vehicle.getBbHeight() + CLEARANCE + 1.0, horizontal);
        return this.unit.level().getEntitiesOfClass(VehicleEntity.class, search,
                        v -> v != this.vehicle && isObstacle(v)).stream()
                .map(v -> v.getBoundingBox().inflate(half + CLEARANCE, CLEARANCE, half + CLEARANCE))
                .toList();
    }

    private boolean isObstacle(VehicleEntity other) {
        if (!HullFacts.isHelicopterHull(other) && !HullFacts.isPlaneHull(other)) return false;
        if (other.isWreck()) return true;
        return other.getFirstPassenger() instanceof AbstractUnit pilot
                && VehicleTargeting.isSameFaction(this.unit, pilot);
    }

    /**
     * Vertical containment is what keeps this from being the ground sensor's flat test: an
     * allied airframe holding station 40 blocks below shares our X/Z all day and must not
     * veto the bearing. Only traffic overlapping the slab we are about to fly through counts.
     */
    private static boolean isBlockedByAircraft(List<AABB> obstacles, double x, double z,
                                               double slabBottom, double slabTop) {
        for (AABB box : obstacles) {
            if (x >= box.minX && x <= box.maxX && z >= box.minZ && z <= box.maxZ
                    && slabTop >= box.minY && slabBottom <= box.maxY) {
                return true;
            }
        }
        return false;
    }
}
