package com.neoalive.tacz_sewv.entity.ai.support;

import java.util.UUID;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.PacketDistributor;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.entity.ai.core.VehicleTargeting;
import com.neoalive.tacz_sewv.heli.IFlightDynamics;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketHeliRoll;

/**
 * Motion for engineer drones. SBW's physics refuses them (see FlightHook), since it only
 * flies a drone with an operator aboard. Input flags become a smoothed velocity, and an armed
 * drone goes off on whatever it runs into.
 */
public final class DroneFlight {

    /** Blocks per tick at full input. */
    private static final double FORWARD = 0.8, CLIMB = 0.5, SINK = 0.65;
    private static final double RESPONSE = 0.2;
    private static final float CRASH_YAW_STEP = 4.0F;
    private static final float MAX_TILT = 18.0F;
    private static final int HEARTBEAT_TICKS = 20;
    private static final double CONTACT_REACH = 0.6;

    private DroneFlight() {}

    /** Server, before the hull moves. The displacement of the last tick has already collided. */
    public static int serverTick(VehicleEntity drone) {
        if (drone.isWreck() || drone.getHealth() <= 0.0F) return IFlightDynamics.NONE;
        if (DroneControl.isDiveArmed(drone) && !DroneControl.inSpawnGrace(drone)) {
            Entity hit = contact(drone);
            if (hit != null || drone.horizontalCollision || drone.verticalCollision) {
                DroneSupport.detonateWarhead(drone, hit);
                if (!drone.isRemoved()) drone.destroy();
                return IFlightDynamics.FLYING;
            }
        }

        float yaw = drone.getYRot();
        if (drone.leftInputDown()) yaw -= CRASH_YAW_STEP;
        if (drone.rightInputDown()) yaw += CRASH_YAW_STEP;

        double ahead = drone.forwardInputDown() ? FORWARD : drone.backInputDown() ? -FORWARD * 0.5 : 0.0;
        double up = drone.upInputDown() ? CLIMB : drone.downInputDown() ? -SINK : 0.0;
        Vec3 facing = Vec3.directionFromRotation(0.0F, yaw);
        Vec3 wanted = new Vec3(facing.x * ahead, up, facing.z * ahead);
        Vec3 now = drone.getDeltaMovement();
        Vec3 next = now.add(wanted.subtract(now).scale(RESPONSE));
        drone.setDeltaMovement(next);
        drone.fallDistance = 0.0F;

        double along = next.x * facing.x + next.z * facing.z;
        float tilt = (float) Mth.clamp(along / FORWARD, -1.0, 1.0) * MAX_TILT;
        drone.setBodyRotationFromEuler(yaw, tilt, 0.0F);

        if (drone.tickCount % HEARTBEAT_TICKS == 1) {
            NetworkHandler.CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(() -> drone),
                    new PacketHeliRoll(drone.getId(), 0.0F));
        }
        return IFlightDynamics.FLYING;
    }

    /** What the drone is about to run into and may blow up on, or null. */
    @Nullable
    private static Entity contact(VehicleEntity drone) {
        AABB box = drone.getBoundingBox().expandTowards(drone.getDeltaMovement()).inflate(CONTACT_REACH);
        UUID ownerId = DroneControl.readOwnerId(drone);
        AbstractUnit crew = null;
        boolean crewRead = false;
        for (Entity e : drone.level().getEntities((Entity) null, box, e -> e != drone && e.isAlive()
                && (e instanceof LivingEntity || e instanceof VehicleEntity))) {
            if (e.getUUID().equals(ownerId) || e.isSpectator()) continue;
            if (!crewRead) {
                crew = DroneSupport.crewOf(drone);
                crewRead = true;
            }
            if (crew == null) return e;
            if (e instanceof LivingEntity living) {
                if (!VehicleTargeting.isNonHostile(crew, living)) return e;
            } else if (DroneSupport.hasHostilePassenger(crew, (VehicleEntity) e)) {
                return e;
            }
        }
        return null;
    }
}
