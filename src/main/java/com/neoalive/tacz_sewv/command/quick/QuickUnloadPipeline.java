package com.neoalive.tacz_sewv.command.quick;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.crew.OrderAuth;
import com.neoalive.tacz_sewv.entity.ai.core.HullFacts;
import com.neoalive.tacz_sewv.entity.ai.support.RappelSupport;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.order.OrderGuard;

/**
 * Quick Unload: the ground counterpart of Paratroop. Every hull a scoped unit rides puts its owned
 * cargo (weaponless seats, the rappel filter) on the ground; driver and gunners stay aboard.
 */
public final class QuickUnloadPipeline implements QuickCommandPipeline {

    @Override
    public void execute(ServerPlayer issuer, QuickCommandContext context) {
        double radius = context.unitRadius(SewvConfig.QUICK_LAND_RADIUS.get());
        double r2 = radius * radius;
        Set<VehicleEntity> hulls = new LinkedHashSet<>();
        for (int unitId : context.unitIds()) {
            Entity e = issuer.level().getEntity(unitId);
            if (!(e instanceof PmcUnitEntity pmc) || !pmc.isAlive()) continue;
            if (pmc.distanceToSqr(issuer) > r2) continue;
            if (!(pmc.getVehicle() instanceof VehicleEntity hull)) continue;
            if (HullFacts.isPlaneHull(hull) || HullFacts.isHelicopterHull(hull)) continue;
            hulls.add(hull);
        }
        int unloaded = 0;
        for (VehicleEntity hull : hulls) {
            for (Entity passenger : List.copyOf(hull.getPassengers())) {
                if (!(passenger instanceof PmcUnitEntity pmc)) continue;
                if (!RappelSupport.isRappelEligible(hull, pmc)) continue;
                if (!OrderAuth.check(issuer, pmc, "QuickUnload")) continue;
                if (OrderGuard.rejectIfDowned(issuer, pmc)) continue;
                if (QuickDismountPipeline.dismount(pmc, "QuickUnload")) unloaded++;
            }
        }
        NetworkHandler.orderFeedback(issuer, "unload", "message.tacz_sewv.unload", unloaded,
                ChatFormatting.YELLOW, unloaded);
    }
}
