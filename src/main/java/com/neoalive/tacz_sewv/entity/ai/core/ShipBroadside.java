package com.neoalive.tacz_sewv.entity.ai.core;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.entity.ai.navigation.ShipFootprint;
import com.neoalive.tacz_sewv.entity.ai.support.WaterSupport;
import com.neoalive.tacz_sewv.util.LoadedTerrain;

/** A persistent side and a tangential approach for ships with a staffed broadside arc. */
public final class ShipBroadside {

    private static final double LARGE_HULL_LENGTH = 16.0;
    private static final double SWEEP = Math.toRadians(48);

    public record Station(BlockPos position, double heading, boolean onStation) {}

    private Entity target;
    private long nextPlan;
    private Station approach;
    private int side;

    @Nullable
    public Station station(VehicleEntity ship, Entity threat, double ring) {
        ShipFootprint hull = ShipFootprint.of(ship);
        if (hull.bow() + hull.stern() < LARGE_HULL_LENGTH) return null;
        int port = gunsOnSide(ship, -90);
        int starboard = gunsOnSide(ship, 90);
        if (port == 0 && starboard == 0) return null;

        double dx = ship.getX() - threat.getX();
        double dz = ship.getZ() - threat.getZ();
        double distance = Math.hypot(dx, dz);
        double bearing = Math.atan2(-dx, dz);
        double targetBearing = Math.toDegrees(bearing + Math.PI);
        float relative = Mth.wrapDegrees((float) targetBearing - ship.getYRot());
        long now = ship.level().getGameTime();
        if (this.target != threat) {
            clear();
            this.target = threat;
        }
        if (Math.abs(distance - ring) <= 7 && Math.abs(Math.abs(relative) - 90) <= 17
                && (relative < 0 ? port : starboard) > 0) {
            this.side = relative < 0 ? -1 : 1;
            this.approach = null;
            return new Station(ship.blockPosition(), Math.toRadians(ship.getYRot()), true);
        }
        if (now < this.nextPlan && this.approach != null) return this.approach;

        Station best = null;
        int bestSide = 0;
        double bestScore = -Double.MAX_VALUE;
        for (int candidateSide : new int[]{-1, 1}) {
            int guns = candidateSide < 0 ? port : starboard;
            if (guns == 0) continue;
            double stationBearing = bearing + candidateSide * SWEEP;
            double x = threat.getX() - Math.sin(stationBearing) * ring;
            double z = threat.getZ() + Math.cos(stationBearing) * ring;
            double heading = stationBearing + Math.PI - candidateSide * Math.PI / 2;
            int columnX = Mth.floor(x);
            int columnZ = Mth.floor(z);
            if (!LoadedTerrain.loadedAt(ship.level(), columnX, columnZ)
                    || !WaterSupport.navigable(ship.level(), columnX, columnZ)) continue;
            double approachYaw = Math.atan2(ship.getX() - x, z - ship.getZ());
            double turn = Math.abs(Math.IEEEremainder(approachYaw - Math.toRadians(ship.getYRot()), Math.PI * 2));
            double score = guns * 1.5 - turn + (candidateSide == this.side ? 2 : 0);
            if (score > bestScore) {
                best = new Station(BlockPos.containing(x, ship.getY(), z), heading, false);
                bestSide = candidateSide;
                bestScore = score;
            }
        }
        this.nextPlan = now + 40;
        this.approach = best;
        if (best != null) this.side = bestSide;
        return best;
    }

    private static int gunsOnSide(VehicleEntity ship, float angle) {
        int count = 0;
        if (ship.hasTurret() && !ship.getTurretBurned()
                && insideArc(angle, ship.getTurretMinYaw(), ship.getTurretMaxYaw())
                && manned(ship, ship.getTurretControllerIndex())) count++;
        if (ship.hasPassengerWeaponStation()
                && insideArc(angle, ship.getPassengerWeaponMinYaw(), ship.getPassengerWeaponMaxYaw())
                && manned(ship, ship.getPassengerWeaponStationControllerIndex())) count++;
        return count;
    }

    private static boolean manned(VehicleEntity ship, int seat) {
        if (seat < 0 || !ship.hasWeapon(seat)) return false;
        for (Entity rider : ship.getPassengers()) {
            if (rider instanceof AbstractUnit && rider.isAlive() && ship.getSeatIndex(rider) == seat) return true;
        }
        return false;
    }

    private static boolean insideArc(float angle, float min, float max) {
        return (angle >= min && angle <= max)
                || (angle + 360 >= min && angle + 360 <= max)
                || (angle - 360 >= min && angle - 360 <= max);
    }

    public void clear() {
        this.target = null;
        this.approach = null;
        this.nextPlan = 0;
        this.side = 0;
    }
}
