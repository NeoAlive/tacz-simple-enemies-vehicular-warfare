package com.neoalive.tacz_sewv.entity.ai.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.physics.VehiclePhysicsSettings;
import com.atsuishio.superbwarfare.tools.OBB;
import net.minecraft.util.Mth;
import org.joml.Vector3d;

import com.neoalive.tacz_sewv.entity.ai.navigation.HullDims;

/**
 * Turning and pace of a ground hull read from SBW's physics data, in blocks and ticks. The wheelbase
 * only exists in the placed wheel boxes, so a hull read before its first physics tick gets an
 * estimate from its length and is asked again.
 */
final class GroundSpec {

    private static final double MPS = 1.0 / 20.0;
    /** SBW: axles closer than this are one, and four or more axles steer the first two. */
    private static final double SAME_AXLE = 0.05;
    private static final int TWO_STEERED_FROM = 4;
    private static final double MIN_WHEELBASE = 0.6;
    private static final double SANE_REACH = 48.0;
    /** Tyres slip, so a hull turns wider than its geometry. */
    private static final double TYRE_SHARE = 0.85;
    /** Skidding belts swing the hull slower than their speed difference. */
    private static final double SKID_SHARE = 0.6;
    private static final double GAUGE_SHARE = 0.8;
    private static final double DEFAULT_PIVOT_MPS = 3.5;
    private static final double DEFAULT_FORWARD_MPS = 20.0;
    private static final double DEFAULT_BACK_SHARE = 0.65;

    private static final Map<VehicleEntity, Double> WHEELBASE = Collections.synchronizedMap(new WeakHashMap<>());

    private GroundSpec() {}

    /** Full lock curvature at a crawl, 1/blocks. NaN when unreadable. */
    static double wheelCurvature(VehicleEntity v) {
        try {
            VehiclePhysicsSettings p = v.computed().getPhysics();
            double lock = p.getWheelSteeringAngle() * p.getSteeringScale();
            double k = Math.tan(Mth.clamp(lock, 0.0, 1.4)) / wheelbase(v) * TYRE_SHARE;
            return k > 0.0 && !Double.isInfinite(k) ? k : Double.NaN;
        } catch (Throwable unreadable) {
            return Double.NaN;
        }
    }

    static boolean wheelbaseKnown(VehicleEntity v) {
        return WHEELBASE.containsKey(v);
    }

    private static double wheelbase(VehicleEntity v) {
        Double known = WHEELBASE.get(v);
        if (known != null) return known;
        double read = readWheelbase(v);
        if (read >= MIN_WHEELBASE) {
            WHEELBASE.put(v, read);
            return read;
        }
        HullDims d = HullDims.of(v);
        return Math.max(MIN_WHEELBASE, 0.6 * (d.bow() + d.stern()));
    }

    private static double readWheelbase(VehicleEntity v) {
        float yaw = v.getYRot() * Mth.DEG_TO_RAD;
        double fx = -Mth.sin(yaw);
        double fz = Mth.cos(yaw);
        List<Double> along = new ArrayList<>();
        for (OBB obb : v.getOBBs()) {
            if (obb.part != OBB.Part.WHEEL_LEFT && obb.part != OBB.Part.WHEEL_RIGHT) continue;
            double x = 0.0;
            double z = 0.0;
            Vector3d[] corners = obb.getVertices();
            for (Vector3d c : corners) {
                x += (c.x - v.getX()) / corners.length;
                z += (c.z - v.getZ()) / corners.length;
            }
            if (!(x * x + z * z < SANE_REACH * SANE_REACH)) return Double.NaN;
            along.add(x * fx + z * fz);
        }
        return wheelbaseOf(along);
    }

    /** From wheel offsets along the hull: leading axle to the middle of the axles that do not steer. */
    static double wheelbaseOf(List<Double> wheels) {
        List<Double> sorted = new ArrayList<>(wheels);
        sorted.sort(Collections.reverseOrder());
        List<Double> axles = new ArrayList<>();
        for (double z : sorted) {
            if (axles.isEmpty() || axles.get(axles.size() - 1) - z > SAME_AXLE) axles.add(z);
        }
        if (axles.size() < 2) return Double.NaN;
        int steered = axles.size() >= TWO_STEERED_FROM ? 2 : 1;
        double fixed = 0.0;
        for (int i = steered; i < axles.size(); i++) fixed += axles.get(i);
        return axles.get(0) - fixed / (axles.size() - steered);
    }

    /** Settled swing of a tracked hull turning in place, degrees per tick. */
    static double pivotRate(VehicleEntity v) {
        try {
            VehiclePhysicsSettings p = v.computed().getPhysics();
            Double mps = p.getTransmission() == null ? null : p.getTransmission().getPivotSpeedMps();
            if (mps == null && p.getTracked() != null) mps = p.getTracked().getDrivetrain().getPivotSpeedMps();
            double belt = mps == null ? DEFAULT_PIVOT_MPS : mps;
            double halfGauge = Math.max(0.5, HullDims.of(v).halfWidth() * GAUGE_SHARE);
            double rate = Math.toDegrees(belt / halfGauge) * MPS * SKID_SHARE;
            return rate > 0.0 && !Double.isInfinite(rate) ? rate : Double.NaN;
        } catch (Throwable unreadable) {
            return Double.NaN;
        }
    }

    /** Top speed ahead, blocks per tick. */
    static double forwardSpeed(VehicleEntity v) {
        try {
            VehiclePhysicsSettings p = v.computed().getPhysics();
            Double mps = p.getTransmission() == null ? null : p.getTransmission().getMaxForwardSpeedMps();
            if (mps == null && p.getTracked() != null) mps = p.getTracked().getDrivetrain().getMaxSpeed();
            return positive((mps == null ? DEFAULT_FORWARD_MPS : mps) * MPS);
        } catch (Throwable unreadable) {
            return Double.NaN;
        }
    }

    /** Top speed astern, blocks per tick, a magnitude. */
    static double backwardSpeed(VehicleEntity v) {
        try {
            VehiclePhysicsSettings p = v.computed().getPhysics();
            Double mps = p.getTransmission() == null ? null : p.getTransmission().getMaxReverseSpeedMps();
            return positive(mps == null ? forwardSpeed(v) * DEFAULT_BACK_SHARE : Math.abs(mps) * MPS);
        } catch (Throwable unreadable) {
            return Double.NaN;
        }
    }

    private static double positive(double x) {
        return x > 0.0 && !Double.isInfinite(x) ? x : Double.NaN;
    }
}
