package com.neoalive.tacz_sewv.entity.ai.navigation;

import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.tools.OBB;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import org.joml.Vector3d;

import com.neoalive.tacz_sewv.compat.lv.LvCompat;
import com.neoalive.tacz_sewv.entity.ai.core.HullProfile;

/** Horizontal collision parts relative to the ship's navigation origin. */
public record ShipFootprint(List<Part> parts, double halfBeam, double bow, double stern, double radius) {

    private static final WeakHashMap<Entity, Snapshot> CACHE = new WeakHashMap<>();

    private record Snapshot(long tick, ShipFootprint footprint) {}

    private record Part(double side, double forward, double angle, double width, double length,
                        double bottom, double top) {
        Box at(double x, double y, double z, double yaw) {
            double cos = Math.cos(yaw);
            double sin = Math.sin(yaw);
            return new Box(x + side * cos - forward * sin, z + side * sin + forward * cos,
                    Math.cos(yaw + angle), Math.sin(yaw + angle), width, length, y + bottom, y + top);
        }
    }

    /** Heading is vanilla yaw in radians. */
    public record Box(double x, double z, double cos, double sin, double width, double length,
                      double bottom, double top) {
        public boolean overlaps(Box other, double margin) {
            if (top < other.bottom || other.top < bottom) return false;
            double dx = other.x - x;
            double dz = other.z - z;
            return !separated(other, dx, dz, cos, sin, margin)
                    && !separated(other, dx, dz, -sin, cos, margin)
                    && !separated(other, dx, dz, other.cos, other.sin, margin)
                    && !separated(other, dx, dz, -other.sin, other.cos, margin);
        }

        private boolean separated(Box other, double dx, double dz, double ax, double az, double margin) {
            return Math.abs(dx * ax + dz * az) > reach(ax, az) + other.reach(ax, az) + margin;
        }

        public double reach(double dx, double dz) {
            return width * Math.abs(dx * cos + dz * sin) + length * Math.abs(dz * cos - dx * sin);
        }

        public AABB bounds() {
            double dx = reach(1, 0);
            double dz = reach(0, 1);
            return new AABB(x - dx, bottom, z - dz, x + dx, top, z + dz);
        }
    }

    public static ShipFootprint of(Entity hull) {
        long tick = hull.level().getGameTime();
        Snapshot cached = CACHE.get(hull);
        if (cached != null && cached.tick == tick) return cached.footprint;
        ShipFootprint read = read(hull);
        CACHE.put(hull, new Snapshot(tick, read));
        return read;
    }

    public int draft() {
        return bow + stern >= 16 ? 2 : 1;
    }

    public double reach(double yaw, double dirX, double dirZ) {
        double reach = 0;
        for (Part part : parts) {
            Box box = part.at(0, 0, 0, yaw);
            reach = Math.max(reach, box.x * dirX + box.z * dirZ + box.reach(dirX, dirZ));
        }
        return reach;
    }

    public static ShipFootprint read(Entity hull) {
        List<Part> parts = new ArrayList<>();
        List<OBB> boxes = hull instanceof VehicleEntity vehicle ? vehicle.getOBBs() : LvCompat.shipBoxes(hull);
        for (OBB obb : boxes) {
            if (!VehiclePathObstacles.pathPartBlocks(obb.part) || obb.extents().lengthSquared() < 1.0E-6) continue;
            Part part = project(hull, obb);
            if (Double.isFinite(part.width) && Double.isFinite(part.length)
                    && Double.isFinite(part.bottom) && Double.isFinite(part.top)) parts.add(part);
        }
        if (parts.isEmpty()) {
            HullProfile profile = LvCompat.profileOf(hull);
            double half = (profile == null ? hull.getBbWidth() : profile.width()) * 0.5;
            double height = profile == null ? hull.getBbHeight() : profile.height();
            parts.add(new Part(0, 0, 0, half, half, 0, height));
        }

        double beam = 0;
        double bow = 0;
        double stern = 0;
        double radius = 0;
        for (Part part : parts) {
            Box box = part.at(0, 0, 0, 0);
            AABB bounds = box.bounds();
            beam = Math.max(beam, Math.max(-bounds.minX, bounds.maxX));
            bow = Math.max(bow, bounds.maxZ);
            stern = Math.max(stern, -bounds.minZ);
            radius = Math.max(radius,
                    Math.hypot(box.x, box.z) + Math.hypot(box.width, box.length));
        }
        return new ShipFootprint(List.copyOf(parts), beam, bow, stern, radius);
    }

    private static Part project(Entity hull, OBB box) {
        double yaw = Math.toRadians(hull.getYRot());
        Vector3d axis = box.rotation().transform(new Vector3d(1, 0, 0));
        double angle = Math.atan2(axis.z, axis.x);
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);
        double minSide = Double.POSITIVE_INFINITY;
        double maxSide = Double.NEGATIVE_INFINITY;
        double minForward = Double.POSITIVE_INFINITY;
        double maxForward = Double.NEGATIVE_INFINITY;
        double bottom = Double.POSITIVE_INFINITY;
        double top = Double.NEGATIVE_INFINITY;
        for (Vector3d vertex : box.getVertices()) {
            double dx = vertex.x - hull.getX();
            double dz = vertex.z - hull.getZ();
            double side = dx * cos + dz * sin;
            double forward = dz * cos - dx * sin;
            minSide = Math.min(minSide, side);
            maxSide = Math.max(maxSide, side);
            minForward = Math.min(minForward, forward);
            maxForward = Math.max(maxForward, forward);
            bottom = Math.min(bottom, vertex.y - hull.getY());
            top = Math.max(top, vertex.y - hull.getY());
        }
        double side = (minSide + maxSide) * 0.5;
        double forward = (minForward + maxForward) * 0.5;
        double relative = angle - yaw;
        double rc = Math.cos(relative);
        double rs = Math.sin(relative);
        return new Part(side * rc - forward * rs, side * rs + forward * rc, relative,
                (maxSide - minSide) * 0.5, (maxForward - minForward) * 0.5, bottom, top);
    }

    public List<Box> at(double x, double y, double z, double yaw) {
        List<Box> boxes = new ArrayList<>(parts.size());
        for (Part part : parts) boxes.add(part.at(x, y, z, yaw));
        return boxes;
    }

    public AABB boundsAt(double x, double y, double z, double yaw) {
        AABB bounds = null;
        for (Part part : parts) {
            AABB next = part.at(x, y, z, yaw).bounds();
            bounds = bounds == null ? next : bounds.minmax(next);
        }
        return bounds;
    }
}
