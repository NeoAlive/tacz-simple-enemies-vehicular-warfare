package com.neoalive.tacz_sewv.entity.ai.goal;

import java.util.EnumSet;

import javax.annotation.Nullable;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.entity.ai.command.platoon.Platoon;
import com.neoalive.tacz_sewv.entity.ai.command.platoon.PlatoonCohesion;
import com.neoalive.tacz_sewv.entity.ai.command.platoon.PlatoonRegistry;
import com.neoalive.tacz_sewv.entity.ai.navigation.NavBudget;
import com.neoalive.tacz_sewv.entity.ai.support.InfantrySquads;
import com.neoalive.tacz_sewv.entity.ai.support.VehicleFormation;

/**
 * Walks an idle platoon member on foot back to its slot in a wedge behind the commander once it has strayed past
 * {@code platoonCohesionRadius}. Who may be moved, and on whom, is {@link PlatoonCohesion}'s call.
 */
public class PlatoonCohesionGoal extends Goal {

    private static final double SPEED = 1.0;
    private static final int REPATH_INTERVAL = 20;
    /** Done once this close to the slot. */
    private static final double ARRIVE = 2.0;

    private final PmcUnitEntity unit;
    private Vec3 slot = Vec3.ZERO;
    private int repathCooldown;

    public PlatoonCohesionGoal(PmcUnitEntity unit) {
        this.unit = unit;
        this.setFlags(EnumSet.of(Flag.MOVE));
    }

    @Override
    public boolean canUse() {
        Entity body = body();
        return body != null && distance(body.position()) > PlatoonCohesion.leash(null) && aim(body);
    }

    /** Keep going until on the slot, not just back inside the radius, which would stop it at the edge. */
    @Override
    public boolean canContinueToUse() {
        Entity body = body();
        return body != null && aim(body) && distance(this.slot) > ARRIVE;
    }

    @Nullable
    private Entity body() {
        return this.unit.isPassenger() ? null : PlatoonCohesion.anchor(this.unit, null);
    }

    private double distance(Vec3 to) {
        return Math.hypot(this.unit.getX() - to.x, this.unit.getZ() - to.z);
    }

    private boolean aim(Entity body) {
        if (!PlatoonCohesion.isFree(this.unit) || !(this.unit.level() instanceof ServerLevel level)) return false;
        Platoon platoon = PlatoonRegistry.platoonOf(level, this.unit.getId());
        if (platoon == null) return false;
        int rank = 0;
        int members = 0;
        for (int id : platoon.memberIds()) {
            if (id == platoon.commanderId() || !(level.getEntity(id) instanceof PmcUnitEntity m) || m.isPassenger()) continue;
            members++;
            if (id < this.unit.getId()) rank++;
        }
        Vec3 f = VehicleFormation.forwardOfYaw(body.getVisualRotationYInDegrees());
        // Behind his hull, not inside it.
        Vec3 rear = body instanceof LivingEntity ? body.position() : body.position().subtract(f.scale(body.getBbWidth()));
        this.slot = InfantrySquads.slot(rear, f.x, f.z, rank, Math.max(1, members), false);
        return true;
    }

    @Override
    public void start() {
        this.repathCooldown = 0;
    }

    @Override
    public void stop() {
        this.unit.getNavigation().stop();
    }

    @Override
    public void tick() {
        this.unit.getLookControl().setLookAt(this.slot.x, this.unit.getEyeY(), this.slot.z, 30.0F, 30.0F);
        if (--this.repathCooldown > 0) return;
        this.repathCooldown = REPATH_INTERVAL;
        NavBudget.moveTo(this.unit, this.slot.x, this.slot.y, this.slot.z, SPEED);
    }
}
