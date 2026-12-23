package com.neoalive.tacz_sewv.entity.ai.support;

import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.pathfinder.Path;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.entity.ai.goal.RepairGoal;

public final class TacticalRun {
    public interface Holder {
        TacticalRun sewv$run();
    }

    private static final AttributeModifier BOOST = new AttributeModifier(
            UUID.fromString("a7c3e91f-4b2d-4e8a-9f01-6d5c8b3a2e14"), "sewv_tactical_run",
            0.1D, AttributeModifier.Operation.MULTIPLY_TOTAL);

    private BlockPos destination;
    private boolean urgent;
    private float previous;
    private float blend;
    private boolean facing;
    private float course;

    public static TacticalRun of(AbstractUnit unit) {
        return ((Holder) unit).sewv$run();
    }

    public void hurry(boolean value) {
        urgent = value;
    }

    public boolean urgent() {
        return urgent;
    }

    public float weight(float partial) {
        return Mth.lerp(partial, previous, blend);
    }

    public void tick(AbstractUnit unit) {
        AttributeInstance speed = unit.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed == null) return;
        boolean boosted = speed.getModifier(BOOST.getId()) != null;
        boolean otherRun = unit.isSprinting() || RepairGoal.hasSpeedBoost(speed);
        // Movement speed modifiers are already synced to tracking clients.
        if (unit.level().isClientSide()) {
            previous = blend;
            boolean running = (boosted || otherRun) && unit.onGround();
            blend = Mth.clamp(blend + (running ? 0.25F : -0.25F), 0.0F, 1.0F);
            return;
        }

        Path path = unit.getNavigation().getPath();
        boolean navigating = path != null && !path.isDone() && !unit.isPassenger() && unit.isAlive();
        if (!navigating) {
            destination = null;
        } else {
            BlockPos target = path.getTarget();
            if (!target.equals(destination)) {
                destination = unit.blockPosition().distSqr(target) > 100.0D ? target : null;
            }
        }
        boolean run = navigating && (destination != null || urgent) && !otherRun && allowed(unit);
        if (run == boosted) return;
        if (run) speed.addTransientModifier(BOOST);
        else speed.removeModifier(BOOST.getId());
    }

    // Runs after the whole tick on both sides: SEM's aiStep pins body and head to the target
    // bearing, and vanilla's head turn then copies yRot into the body. A running unit faces its
    // course instead, eased so the turn is not a snap.
    public void faceCourse(AbstractUnit unit) {
        if (!active(unit)) {
            facing = false;
            return;
        }
        if (!facing) {
            course = unit.yBodyRot;
            facing = true;
        }
        double dx = unit.getX() - unit.xo;
        double dz = unit.getZ() - unit.zo;
        if (dx * dx + dz * dz > 0.0025D) {
            float heading = (float) (Mth.atan2(dz, dx) * (180.0D / Math.PI)) - 90.0F;
            course = Mth.approachDegrees(course, heading, 25.0F);
        }
        unit.setYRot(course);
        unit.yBodyRot = course;
        unit.setYHeadRot(course);
    }

    public static boolean active(AbstractUnit unit) {
        AttributeInstance speed = unit.getAttribute(Attributes.MOVEMENT_SPEED);
        return speed != null && (speed.getModifier(BOOST.getId()) != null
                || unit.isSprinting() || RepairGoal.hasSpeedBoost(speed)) && allowed(unit);
    }

    public static boolean allowed(AbstractUnit unit) {
        return unit.isAlive() && !unit.isPassenger() && UnitStance.state(unit) == UnitStance.STANDING
                && !unit.isInWaterOrBubble() && !unit.isFallFlying() && !DroneControl.isLocked(unit)
                && !UnitHolster.isThrowingGrenade(unit) && !UnitHolster.hideHeldItems(unit)
                && unit.getEntityData().get(PushSupport.CLIP) == PushSupport.NONE
                && !IdleAnim.commander(IdleAnim.clip(unit));
    }
}
