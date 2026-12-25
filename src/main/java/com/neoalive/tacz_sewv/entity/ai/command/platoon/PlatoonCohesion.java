package com.neoalive.tacz_sewv.entity.ai.command.platoon;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.nekoyuni.SimpleEnemyMod.entity.ai.orders.OrderType;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.bridge.IFormationMember;
import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.entity.ai.command.CrewAssignment;
import com.neoalive.tacz_sewv.entity.ai.command.platoon.PlatoonRules.Domain;
import com.neoalive.tacz_sewv.entity.ai.core.HullFacts;
import com.neoalive.tacz_sewv.entity.ai.core.VehicleTargeting;
import com.neoalive.tacz_sewv.entity.ai.support.OrderStandDown;
import com.neoalive.tacz_sewv.fob.FobSupport;

/**
 * Keeps idle platoon members near their commander. Always measured from him, so a member parked on Hold
 * never pulls the others. He himself is never moved. Planes have no leash.
 */
public final class PlatoonCohesion {

    private PlatoonCohesion() {}

    /** Nothing else has a claim on this unit: no contact, order, task, formation, battle plan or FOB. */
    public static boolean isFree(PmcUnitEntity unit) {
        if (unit.getTarget() != null || unit.getOrder() != OrderType.FREE_FIRE) return false;
        if (VehicleTargeting.underStandingOrder(unit) || OrderStandDown.hasStandingTask(unit)) return false;
        IFormationMember member = (IFormationMember) unit;
        if (member.sewv$getFormationGroup() != 0L || member.sewv$getFormationLeads() != 0L) return false;
        return !inBattlePlan(unit.getId()) && !FobSupport.blocksOrders(unit);
    }

    /** The idle hold every parked hull is given is not a battle plan. */
    public static boolean inBattlePlan(int unitId) {
        return CrewAssignment.of(unitId) != null && !CrewAssignment.isIdleTasked(unitId);
    }

    public static double leash(@Nullable VehicleEntity hull) {
        return PlatoonRules.leash(SewvConfig.PLATOON_COHESION_RADIUS.get(),
                hull != null && HullFacts.isHelicopterHull(hull));
    }

    /**
     * What this member gathers on: its commander, or the hull he rides. Null when it has none, or he is somewhere
     * it cannot follow: another domain, or airborne while it is not a helicopter.
     */
    @Nullable
    public static Entity anchor(PmcUnitEntity unit, @Nullable VehicleEntity hull) {
        if (!(unit.level() instanceof ServerLevel level)) return null;
        Platoon platoon = PlatoonRegistry.platoonOf(level, unit.getId());
        if (platoon == null || platoon.commanderId() == unit.getId()) return null;
        Entity commander = level.getEntity(platoon.commanderId());
        if (commander == null || !commander.isAlive()) return null;
        Entity body = commander.getRootVehicle();
        if (body == unit.getRootVehicle()) return null;
        VehicleEntity ride = body instanceof VehicleEntity v ? v : null;
        Domain own = hull == null ? Domain.LAND : PlatoonRegistry.domainOf(hull);
        Domain his = ride == null ? Domain.LAND : PlatoonRegistry.domainOf(ride);
        if (own == Domain.AIR || own != his) return null;
        boolean heli = hull != null && HullFacts.isHelicopterHull(hull);
        if (!heli && ride != null && HullFacts.isHelicopterHull(ride) && !ride.onGround()) return null;
        return body;
    }

    /** Where an idle driver that has strayed past its leash should go, or null. */
    @Nullable
    public static BlockPos rally(PmcUnitEntity driver, VehicleEntity hull) {
        // A parked hull would leave the pad for him and be sent straight back.
        Entity body = FobSupport.keepsHull(hull) ? null : anchor(driver, hull);
        if (body == null || !(driver.level() instanceof ServerLevel level)) return null;
        Platoon platoon = PlatoonRegistry.platoonOf(level, driver.getId());
        double dist = Math.hypot(hull.getX() - body.getX(), hull.getZ() - body.getZ());
        if (!PlatoonRules.rally(platoon.rallying.contains(driver.getId()), dist, leash(hull)) || !isFree(driver)) {
            platoon.rallying.remove(driver.getId());
            return null;
        }
        platoon.rallying.add(driver.getId());
        return body.blockPosition();
    }
}
