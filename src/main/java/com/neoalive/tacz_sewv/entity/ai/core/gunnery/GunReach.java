package com.neoalive.tacz_sewv.entity.ai.core.gunnery;

import com.atsuishio.superbwarfare.data.vehicle.subdata.SeatInfo;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.joml.Vector4d;

import com.neoalive.tacz_sewv.entity.ai.core.VehicleWeapons;
import com.neoalive.tacz_sewv.entity.ai.navigation.HullDims;

/**
 * Whether a gun can lay on something right beside its own hull: past the end of the barrel, and
 * neither below nor above what the mount allows. Read only inside {@link #near}, so it costs
 * nothing for ordinary targets.
 */
public final class GunReach {

    private static final double MIN_NEAR = 5.0;
    /** Kept past the bow, or a mob at the nose of a long hull would never count as near. */
    private static final double END_MARGIN = 1.5;
    /** SBW fires within 4 degrees of its aim, so a barrel on its stop still reaches a little past it. */
    private static final double SLACK_DEG = 3.0;
    private static final double MIN_GAP = 0.3;

    private GunReach() {}

    /** Close enough that some guns may not bear. Horizontal, so a mob on the roof counts. */
    public static boolean near(VehicleEntity hull, Entity e) {
        double r = Math.max(MIN_NEAR, HullDims.of(hull).halfLength() + END_MARGIN);
        double dx = e.getX() - hull.getX();
        double dz = e.getZ() - hull.getZ();
        return dx * dx + dz * dz < r * r;
    }

    /** Too close for every loaded gun on this unit's seat. */
    public static boolean tooClose(VehicleEntity hull, Entity unit, LivingEntity target) {
        return near(hull, target) && !seatReaches(hull, hull.getSeatIndex(unit), target);
    }

    /** A gun aimed by the gunner's own look, not by a turret or a roof station. */
    public static boolean isPort(VehicleEntity hull, int seat) {
        return !(hull.hasTurret() && seat == hull.getTurretControllerIndex())
                && !(hull.hasPassengerWeaponStation() && seat == hull.getPassengerWeaponStationControllerIndex());
    }

    /** Any AI crewman aboard with a gun that bears. */
    public static boolean crewReaches(VehicleEntity hull, LivingEntity target) {
        for (Entity rider : hull.getPassengers()) {
            if (rider instanceof AbstractUnit && seatReaches(hull, hull.getSeatIndex(rider), target)) return true;
        }
        return false;
    }

    public static boolean seatReaches(VehicleEntity hull, int seat, LivingEntity target) {
        SeatInfo info = seat < 0 ? null : hull.getSeat(seat);
        int count = info == null ? 0 : info.weapons().size();
        for (int slot = 0; slot < count; slot++) {
            if (VehicleWeapons.isRealWeapon(hull, seat, slot)
                    && VehicleWeapons.hasUsableAmmo(hull, seat, slot, null)
                    && reaches(hull, seat, slot, target)) {
                return true;
            }
        }
        return false;
    }

    public static boolean reaches(VehicleEntity hull, int seat, int slot, LivingEntity target) {
        try {
            SeatInfo info = hull.getSeat(seat);
            Vec3 muzzle = hull.getShootPos(info.weapons().get(slot), 1.0F);
            Entity body = target.getVehicle() != null ? target.getVehicle() : target;
            Vec3 aim = body.getBoundingBox().getCenter();
            Vec3 pivot = muzzle;
            double min = info.getMinPitch();
            double max = info.getMaxPitch();
            if (hull.hasTurret() && seat == hull.getTurretControllerIndex()) {
                pivot = origin(hull, true);
                min = hull.getTurretMinPitch();
                max = hull.getTurretMaxPitch();
            } else if (hull.hasPassengerWeaponStation()
                    && seat == hull.getPassengerWeaponStationControllerIndex()) {
                pivot = origin(hull, false);
                min = hull.getPassengerWeaponMinPitch();
                max = hull.getPassengerWeaponMaxPitch();
            } else if (!insideYaw(hull, info, muzzle, aim)) {
                return false;
            }
            // Pitch limits are the mount's, so everything is measured against the hull's own up.
            Vec3 up = hull.getUpVec(1.0F).normalize();
            return bears(across(aim.subtract(pivot), up), aim.subtract(muzzle).dot(up),
                    across(muzzle.subtract(pivot), up), min, max);
        } catch (Exception unreadable) {
            return false;
        }
    }

    /**
     * @param along  distance from the mount's pivot to the target, across the hull
     * @param height target centre above the muzzle, negative below it
     * @param arm    distance from the pivot to the muzzle
     */
    static boolean bears(double along, double height, double arm, double minPitch, double maxPitch) {
        double gap = along - arm;
        if (gap < MIN_GAP) return false;
        double pitch = Math.toDegrees(Math.atan2(height, gap));
        return pitch >= minPitch - SLACK_DEG && pitch <= maxPitch + SLACK_DEG;
    }

    /** A gunner at a port only covers his own side. Turret and station traverse is taken as all round. */
    private static boolean insideYaw(VehicleEntity hull, SeatInfo info, Vec3 muzzle, Vec3 aim) {
        double bearing = Math.toDegrees(Math.atan2(-(aim.x - muzzle.x), aim.z - muzzle.z));
        double off = Mth.wrapDegrees(bearing - hull.getYRot() - info.getOrientation());
        return off >= info.getMinYaw() - SLACK_DEG && off <= info.getMaxYaw() + SLACK_DEG;
    }

    private static Vec3 origin(VehicleEntity hull, boolean turret) {
        Vector4d p = hull.transformPosition(
                turret ? hull.getTurretTransform(1.0F) : hull.getGunTransform(1.0F), 0.0, 0.0, 0.0);
        return new Vec3(p.x, p.y, p.z);
    }

    private static double across(Vec3 v, Vec3 up) {
        return v.subtract(up.scale(v.dot(up))).length();
    }
}
