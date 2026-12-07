package com.neoalive.tacz_sewv.command.quick;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.crew.OrderAuth;
import com.neoalive.tacz_sewv.entity.ai.core.HullFacts;
import com.neoalive.tacz_sewv.entity.ai.support.RappelSupport;
import com.neoalive.tacz_sewv.entity.ai.support.UnloadOrders;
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
        int afloat = 0;
        for (VehicleEntity hull : hulls) {
            // An AI driver halts and puts the cargo out from the rear corners (UnloadOrders, DriveVehicleGoal);
            // a player-driven or driverless hull lets them out where it stands.
            if (hull.getFirstPassenger() instanceof AbstractUnit) {
                if (hull.isInWater()) {
                    afloat++;
                    continue;
                }
                int cargo = cargoOf(issuer, hull);
                if (cargo > 0) {
                    UnloadOrders.request(hull);
                    unloaded += cargo;
                }
                continue;
            }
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
        if (afloat > 0) {
            issuer.displayClientMessage(Component.translatable("message.tacz_sewv.unload.afloat", afloat)
                    .withStyle(ChatFormatting.GRAY), true);
        }
    }

    /** Owned cargo riders the hull would put out. */
    private static int cargoOf(ServerPlayer issuer, VehicleEntity hull) {
        int n = 0;
        for (Entity passenger : hull.getPassengers()) {
            if (passenger instanceof PmcUnitEntity pmc && RappelSupport.isRappelEligible(hull, pmc)
                    && OrderAuth.owns(issuer, pmc, "QuickUnload")) {
                n++;
            }
        }
        return n;
    }
}
