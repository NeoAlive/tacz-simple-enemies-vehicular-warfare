package com.neoalive.tacz_sewv.command.quick;

import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.bridge.IVehicleBoarder;
import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.crew.OrderAuth;
import com.neoalive.tacz_sewv.entity.ai.support.MortarSupport;
import com.neoalive.tacz_sewv.entity.ai.support.OrderStandDown;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.order.OrderGuard;

/** Quick Dismount — same stand-down as the TDT dismount key, for radius units. */
public final class QuickDismountPipeline implements QuickCommandPipeline {

    @Override
    public void execute(ServerPlayer issuer, QuickCommandContext context) {
        double radius = context.unitRadius(SewvConfig.QUICK_LAND_RADIUS.get());
        double r2 = radius * radius;
        int dismounted = 0;
        // A map selection names a hull by its driver: the order is for everyone riding it.
        java.util.LinkedHashSet<PmcUnitEntity> units = new java.util.LinkedHashSet<>();
        for (int unitId : context.unitIds()) {
            Entity e = issuer.level().getEntity(unitId);
            if (!(e instanceof PmcUnitEntity pmc)) continue;
            units.add(pmc);
            Entity hull = pmc.getVehicle();
            if (context.explicit() && hull != null && hull.getFirstPassenger() == pmc) {
                for (Entity rider : hull.getPassengers()) {
                    if (rider instanceof PmcUnitEntity r) units.add(r);
                }
            }
        }
        for (PmcUnitEntity pmc : units) {
            if (!pmc.isAlive()) continue;
            if (!OrderAuth.check(issuer, pmc, "QuickDismount")) continue;
            if (pmc.distanceToSqr(issuer) > r2) continue;
            if (OrderGuard.rejectIfDowned(issuer, pmc)) continue;
            if (dismount(pmc, "QuickDismount")) dismounted++;
        }
        NetworkHandler.orderFeedback(issuer, "dismount", "message.tacz_sewv.dismount", dismounted,
                ChatFormatting.YELLOW, dismounted);
    }

    /** Off the seat and out of every task that would walk it back. True if it was riding. */
    public static boolean dismount(PmcUnitEntity pmc, String why) {
        boolean wasMounted = pmc.getVehicle() != null;
        if (wasMounted) {
            pmc.stopRiding();
        }
        IVehicleBoarder boarder = (IVehicleBoarder) pmc;
        boarder.tacz_sewv$setBoarding(false);
        boarder.tacz_sewv$setMountTargetId(-1);
        MortarSupport.releaseClaim(pmc);
        // Entrench included: a sandbag post would otherwise walk the unit straight back to its seat.
        OrderStandDown.clearForNewOrder(pmc, why);
        return wasMounted;
    }
}
