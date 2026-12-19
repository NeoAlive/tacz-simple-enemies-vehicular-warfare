package com.neoalive.tacz_sewv.entity.ai.support;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.joml.Vector3f;

import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.entity.ai.core.HullFacts;
import com.neoalive.tacz_sewv.entity.ai.core.VehicleWeapons;
import com.neoalive.tacz_sewv.entity.ai.core.VehicleWeapons.TargetCategory;

/**
 * A carrier aircraft parachutes its passengers onto enemy armour. Owned by the pilot's flight goal
 * ({@code DriveHelicopterGoal} or {@code DrivePlaneGoal}), which calls {@link #tick} every tick and
 * keeps flying meanwhile: there is no halt.
 *
 * <p>Same exit order as the IFV dismount ({@link DismountSequence}): an even load in pairs from both
 * rear corners, an odd one in single file from the corner away from the target, one step every
 * {@link DismountGeometry#EXIT_INTERVAL_TICKS}. Each man gets a parachute, is put just under the
 * hull at that corner and falls with half the hull's way on, so SBW's mob canopy arms after a few
 * blocks. Riders are what {@link RappelSupport#isRappelEligible} allows, so the pilot and players
 * stay aboard. Once down they are ordinary infantry; nobody is recalled.
 */
public final class AirDropSequence {

    private static final long COOLDOWN_TICKS = 200L;
    /** Blocks below the hull origin a jumper starts at. */
    private static final double DROP_BELOW = 2.0;
    private static final double FALL_SPEED = -0.7;
    private static final float MIN_HEALTH_FRACTION = 0.5F;

    private int[] queue;
    private int head;
    private boolean paired;
    private int side;
    private double fwdX;
    private double fwdZ;
    private DismountGeometry.Footprint footprint;
    private long nextExitAt;
    private long cooldownUntil = Long.MIN_VALUE;

    public boolean active() {
        return this.queue != null;
    }

    /** True when this hull at this moment should drop rather than rappel. */
    public static boolean outranksRappel(VehicleEntity hull, @Nullable LivingEntity target) {
        if (target == null || !target.isAlive()) return false;
        return CarrierRules.dropOutranksRappel(
                HullFacts.carrierKindOf(hull) == HullFacts.CarrierKind.ROTOR,
                VehicleWeapons.classifyTarget(target) == TargetCategory.VEHICLE,
                heightAboveGround(hull), SewvConfig.AIR_DROP_MIN_ALTITUDE.get());
    }

    /** Start if the gate opens, then step. Cheap when idle: carrier kind is cached. */
    public void tick(AbstractUnit pilot, VehicleEntity hull) {
        long now = pilot.level().getGameTime();
        if (!active()) {
            if (now < this.cooldownUntil) return;
            HullFacts.CarrierKind kind = HullFacts.carrierKindOf(hull);
            if (kind != HullFacts.CarrierKind.ROTOR && kind != HullFacts.CarrierKind.PLANE) return;
            LivingEntity target = pilot.getTarget();
            if (target == null || !target.isAlive()) return;
            if (!AutoDismount.allows(pilot)) return;
            if (!gateOpen(hull, target)) return;
            if (!begin(hull, target, now)) return;
        }
        if (now < this.nextExitAt) return;
        if (this.paired) {
            boolean right = exitNext(hull, 1);
            boolean left = exitNext(hull, -1);
            if (!right && !left) {
                finish(now);
                return;
            }
        } else if (!exitNext(hull, this.side)) {
            finish(now);
            return;
        }
        this.nextExitAt = now + DismountGeometry.EXIT_INTERVAL_TICKS;
        if (this.head >= this.queue.length) finish(now);
    }

    public void abort(long now) {
        if (active()) finish(now);
    }

    private static boolean gateOpen(VehicleEntity hull, LivingEntity target) {
        double dx = target.getX() - hull.getX();
        double dz = target.getZ() - hull.getZ();
        float max = hull.getMaxHealth();
        boolean healthy = max <= 0.0F || hull.getHealth() >= max * MIN_HEALTH_FRACTION;
        return CarrierRules.airDropGate(
                VehicleWeapons.classifyTarget(target) == TargetCategory.VEHICLE,
                dx * dx + dz * dz, SewvConfig.AIR_DROP_RADIUS.get(),
                heightAboveGround(hull), SewvConfig.AIR_DROP_MIN_ALTITUDE.get(),
                RappelSupport.hasEligiblePassenger(hull), healthy, true);
    }

    /** The hull's own column is loaded, so the heightmap read cannot load a chunk. */
    private static double heightAboveGround(VehicleEntity hull) {
        Level level = hull.level();
        int ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                Mth.floor(hull.getX()), Mth.floor(hull.getZ()));
        return hull.getY() - ground;
    }

    private boolean begin(VehicleEntity hull, LivingEntity target, long now) {
        List<int[]> riders = new ArrayList<>();
        for (Entity passenger : hull.getPassengers()) {
            if (!RappelSupport.isRappelEligible(hull, passenger)) continue;
            riders.add(new int[] {hull.getSeatIndex(passenger), passenger.getId()});
        }
        if (riders.isEmpty()) {
            this.cooldownUntil = now + COOLDOWN_TICKS;
            return false;
        }
        riders.sort((a, b) -> Integer.compare(a[0], b[0]));
        this.queue = new int[riders.size()];
        for (int i = 0; i < this.queue.length; i++) this.queue[i] = riders.get(i)[1];
        this.head = 0;
        this.paired = this.queue.length % 2 == 0;

        Vector3f f = hull.getForwardDirection();
        double len = Math.sqrt(f.x() * f.x() + f.z() * f.z());
        if (len < 1.0E-6) {
            float yaw = hull.getYRot() * Mth.DEG_TO_RAD;
            this.fwdX = -Mth.sin(yaw);
            this.fwdZ = Mth.cos(yaw);
        } else {
            this.fwdX = f.x() / len;
            this.fwdZ = f.z() / len;
        }
        this.footprint = DismountGeometry.footprint(null, 0, this.fwdX, this.fwdZ, hull.getBbWidth() * 0.5);
        int away = DismountGeometry.awaySide(this.fwdX, this.fwdZ,
                target.getX() - hull.getX(), target.getZ() - hull.getZ());
        this.side = away != 0 ? away : DismountGeometry.paritySide(hull.getId());
        this.nextExitAt = now;
        return true;
    }

    private void finish(long now) {
        this.queue = null;
        this.footprint = null;
        this.cooldownUntil = now + COOLDOWN_TICKS;
    }

    private boolean exitNext(VehicleEntity hull, int corner) {
        while (this.head < this.queue.length) {
            Entity e = hull.level().getEntity(this.queue[this.head++]);
            if (!(e instanceof AbstractUnit rider) || !rider.isAlive() || rider.getVehicle() != hull) continue;
            jump(hull, rider, corner);
            return true;
        }
        return false;
    }

    private void jump(VehicleEntity hull, AbstractUnit rider, int corner) {
        BailOutSupport.equipParachute(rider);
        rider.stopRiding();
        double[] off = DismountGeometry.cornerOffset(this.footprint, corner, this.fwdX, this.fwdZ);
        double x = hull.getX() + off[0];
        double y = hull.getY() - DROP_BELOW;
        double z = hull.getZ() + off[1];
        // A fouled spot under the hull (a tree, a roof) leaves SBW's own dismount point.
        if (BailOutSupport.isPassable(hull.level(), BlockPos.containing(x, y, z))
                && BailOutSupport.isPassable(hull.level(), BlockPos.containing(x, y + 1, z))) {
            double[] out = DismountGeometry.outward(corner, this.fwdX, this.fwdZ);
            float yaw = (float) (Mth.atan2(-out[0], out[1]) * Mth.RAD_TO_DEG);
            rider.moveTo(x, y, z, yaw, rider.getXRot());
            rider.setYBodyRot(yaw);
            rider.setYHeadRot(yaw);
        }
        Vec3 way = hull.getDeltaMovement();
        rider.setDeltaMovement(way.x * 0.5, FALL_SPEED, way.z * 0.5);
        rider.fallDistance = 0.0F;
        rider.hurtMarked = true;
    }
}
