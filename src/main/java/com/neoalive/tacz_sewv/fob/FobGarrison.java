package com.neoalive.tacz_sewv.fob;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.entity.ai.support.FormationSubjects;
import com.neoalive.tacz_sewv.entity.ai.support.MortarSupport;
import com.neoalive.tacz_sewv.entity.ai.support.OrderStandDown;
import com.neoalive.tacz_sewv.order.OrderFailure;
import com.neoalive.tacz_sewv.order.OrderReport;

/**
 * Moving a group of men in and out of the FOB's command. The FOB keeps no idea of platoons: what is stored is
 * per man ({@link FobInstance#assignedLiving}, {@link FobInstance#sortie}), so a dead commander strands nobody.
 */
public final class FobGarrison {

    private FobGarrison() {}

    /** Assigns the men and the hulls they ride, ends a sortie, and sends them to the pad. */
    public static int garrison(ServerPlayer issuer, ServerLevel level, FobInstance fob, Collection<PmcUnitEntity> units) {
        FobManager mgr = FobManager.get(level);
        Set<UUID> in = new HashSet<>();
        int done = 0;
        for (PmcUnitEntity pmc : units) {
            // A recall empties a hull the FOB does not have, in the air too, so its crew is left out.
            if (pmc.getVehicle() != null && !(pmc.getVehicle() instanceof VehicleEntity hull
                    && (fob.assignedVehicles.contains(hull.getUUID())
                            || mgr.assignVehicle(fob.commandPos, hull.getUUID(), level)))) {
                OrderReport.fail(issuer, OrderFailure.WRONG_HULL, pmc);
                continue;
            }
            if (!mgr.assignLiving(fob.commandPos, pmc.getUUID(), level)) {
                OrderReport.fail(issuer, OrderFailure.TERRITORY_POST, pmc);
                continue;
            }
            OrderStandDown.clearForNewOrder(pmc, "Garrison");
            // Or its formation would call it back once it is idle.
            FormationSubjects.onDowned(pmc);
            OrderStandDown.toIdle(pmc);
            done++;
            // A man on a mortar stays on it.
            if (!MortarSupport.hasMortarClaim(pmc)) in.add(pmc.getUUID());
        }
        FobNetworking.routeHome(level, fob, in::contains);
        return done;
    }

    /** Lets assigned men off the base's leash. They stay assigned, and only a recall brings them back. */
    public static int sortie(ServerLevel level, FobInstance fob, Collection<PmcUnitEntity> units) {
        int out = 0;
        for (PmcUnitEntity pmc : units) {
            if (!fob.garrisons(pmc.getUUID())) continue;
            fob.sortie.add(pmc.getUUID());
            fob.refillRequests.remove(pmc.getUUID());
            // Or the crew would be put out of its hull when it comes home.
            FobSupport.clearScrambleBoarded(pmc);
            if (FobSupport.hasRoutePending(pmc)) {
                FobSupport.clearRoutePending(pmc);
                OrderStandDown.toIdle(pmc);
            }
            out++;
        }
        if (out > 0) FobManager.get(level).setDirty();
        return out;
    }

    /** Takes the men, and the hulls they ride, off the FOB's lists. */
    public static int release(ServerLevel level, FobInstance fob, Collection<PmcUnitEntity> units) {
        FobManager mgr = FobManager.get(level);
        int out = 0;
        for (PmcUnitEntity pmc : units) {
            if (!fob.assignedLiving.contains(pmc.getUUID())) continue;
            if (FobSupport.hasRoutePending(pmc)) OrderStandDown.toIdle(pmc);
            mgr.unassignLiving(fob.commandPos, pmc.getUUID(), level);
            if (pmc.getVehicle() instanceof VehicleEntity hull && fob.assignedVehicles.contains(hull.getUUID())) {
                mgr.unassignVehicle(fob.commandPos, hull.getUUID(), level);
            }
            out++;
        }
        return out;
    }
}
