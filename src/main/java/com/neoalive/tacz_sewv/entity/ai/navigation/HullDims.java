package com.neoalive.tacz_sewv.entity.ai.navigation;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.tools.OBB;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import org.joml.Matrix4d;
import org.joml.Vector3d;

import com.neoalive.tacz_sewv.compat.lv.LvCompat;
import com.neoalive.tacz_sewv.debug.PathingPerf;
import com.neoalive.tacz_sewv.entity.ai.core.HullProfile;

/**
 * Real ground plan of a hull in its own frame: half width, reach ahead of and behind the entity position, and top
 * above it.
 *
 * <p>Entity dimensions are not the hull. FCP declares its Leopard 2A4 as 3 x 2 while its collision box is 3.6 wide,
 * 7.75 long and 1.8 high, so anything sized from {@code getBbWidth()} undersized it. This reads the chassis OBBs
 * (every part {@link VehiclePathObstacles#pathPartBlocks} counts) and projects their corners onto the collision OBB's
 * own axes, which stay right on a slope. Turrets are left out: a traversed barrel is not the hull.
 *
 * <p>Cached per hull once the OBBs read sane. Before that (a hull's first tick) the entity box is returned uncached.
 */
public record HullDims(double halfWidth, double bow, double stern, double top) {

    /** Corners further than this from the entity mean the OBBs are not placed yet. */
    private static final double SANE_REACH = 48.0;

    private static final Map<Entity, HullDims> CACHE = Collections.synchronizedMap(new WeakHashMap<>());

    public double pivotRadius() {
        return Math.hypot(this.halfWidth, halfLength());
    }

    public double width() {
        return this.halfWidth * 2.0;
    }

    /** Longest reach from the entity position along the hull axis. */
    public double halfLength() {
        return Math.max(this.bow, this.stern);
    }

    /** Reach from the entity position along a heading {@code along} (cosine to the bow, signed). */
    public double reach(double along) {
        return along >= 0.0 ? this.bow : this.stern;
    }

    public static HullDims of(Entity hull) {
        PathingPerf.dimsLookups++;
        HullProfile p = LvCompat.profileOf(hull);
        if (p != null) return square(p.width() * 0.5, p.height());
        HullDims cached = CACHE.get(hull);
        if (cached != null) return cached;
        if (hull instanceof VehicleEntity v) {
            HullDims read = fromObbs(v);
            if (read != null) {
                CACHE.put(hull, read);
                return read;
            }
        }
        return square(hull.getBbWidth() * 0.5, hull.getBbHeight());
    }

    public static HullDims square(double half, double top) {
        return new HullDims(half, half, half, top);
    }

    private static HullDims fromObbs(VehicleEntity v) {
        List<OBB> obbs;
        try {
            obbs = v.getOBBs();
        } catch (Throwable broken) {
            return null;
        }
        if (obbs == null || obbs.isEmpty()) return null;
        double[][] axes = frame(v);
        int n = 0;
        double[][] corners = new double[obbs.size() * 8][];
        for (OBB obb : obbs) {
            if (!VehiclePathObstacles.pathPartBlocks(obb.part)) continue;
            for (Vector3d c : obb.getVertices()) {
                double dx = c.x - v.getX();
                double dy = c.y - v.getY();
                double dz = c.z - v.getZ();
                if (dx * dx + dy * dy + dz * dz > SANE_REACH * SANE_REACH) return null;
                corners[n++] = new double[] {
                    dot(axes[0], dx, dy, dz), dot(axes[1], dx, dy, dz), dot(axes[2], dx, dy, dz)
                };
            }
        }
        if (n == 0) return null;
        double[][] used = new double[n][];
        System.arraycopy(corners, 0, used, 0, n);
        return fromLocalCorners(used);
    }

    /** Side, up and forward axes of the hull, tilt included, else its yaw alone. */
    private static double[][] frame(VehicleEntity v) {
        float yaw = v.getYRot() * Mth.DEG_TO_RAD;
        double fx = -Mth.sin(yaw);
        double fz = Mth.cos(yaw);
        Matrix4d m = v.getVehicleTransform(1.0F);
        Vector3d side = m.transformDirection(new Vector3d(1.0, 0.0, 0.0));
        Vector3d up = m.transformDirection(new Vector3d(0.0, 1.0, 0.0));
        Vector3d forward = m.transformDirection(new Vector3d(0.0, 0.0, 1.0));
        if (!side.isFinite() || !up.isFinite() || !forward.isFinite() || forward.x * fx + forward.z * fz <= 0.0) {
            return new double[][] {{-fz, 0.0, fx}, {0.0, 1.0, 0.0}, {fx, 0.0, fz}};
        }
        return new double[][] {{side.x, side.y, side.z}, {up.x, up.y, up.z}, {forward.x, forward.y, forward.z}};
    }

    private static double dot(double[] axis, double x, double y, double z) {
        return axis[0] * x + axis[1] * y + axis[2] * z;
    }

    /** From corners already in the hull frame: {side, up, forward} relative to the entity position. */
    public static HullDims fromLocalCorners(double[][] corners) {
        double half = 0.0;
        double bow = 0.0;
        double stern = 0.0;
        double top = 0.0;
        for (double[] c : corners) {
            half = Math.max(half, Math.abs(c[0]));
            top = Math.max(top, c[1]);
            bow = Math.max(bow, c[2]);
            stern = Math.max(stern, -c[2]);
        }
        return new HullDims(half, bow, stern, top);
    }
}
