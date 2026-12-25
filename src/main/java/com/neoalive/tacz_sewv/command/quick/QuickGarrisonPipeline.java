package com.neoalive.tacz_sewv.command.quick;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.entity.ai.command.platoon.Platoon;
import com.neoalive.tacz_sewv.entity.ai.command.platoon.PlatoonRegistry;
import com.neoalive.tacz_sewv.entity.ai.command.platoon.PlatoonRules.Domain;
import com.neoalive.tacz_sewv.fob.FobGarrison;
import com.neoalive.tacz_sewv.fob.FobInstance;
import com.neoalive.tacz_sewv.fob.FobManager;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.order.OrderFailure;
import com.neoalive.tacz_sewv.order.OrderReport;

/**
 * Garrison, Sortie and Release for whole platoons: one selected member stands for all of his. A unit already
 * assigned to the FOB with no platoon, his commander dead say, answers for himself, so he can still be recalled.
 */
public final class QuickGarrisonPipeline implements QuickCommandPipeline {

    public enum Action { GARRISON, SORTIE, RELEASE }

    private final Action action;

    public QuickGarrisonPipeline(Action action) {
        this.action = action;
    }

    @Override
    public void execute(ServerPlayer issuer, QuickCommandContext context) {
        if (!(issuer.level() instanceof ServerLevel level)) return;
        String order = "platoon_" + this.action.name().toLowerCase(Locale.ROOT);
        FobInstance fob = FobManager.get(level).getFobForOwner(issuer.getUUID());
        if (fob == null || this.action == Action.GARRISON && (!fob.valid || fob.parkingPos == null)) {
            NetworkHandler.orderFeedback(issuer, order, "message.tacz_sewv.platoon.no_fob", 0, ChatFormatting.RED);
            return;
        }

        Set<PmcUnitEntity> units = new LinkedHashSet<>();
        Set<Platoon> platoons = new LinkedHashSet<>();
        for (PmcUnitEntity pmc : QuickCommandUnits.owned(issuer, level, context.unitIds(),
                context.unitRadius(SewvConfig.QUICK_LAND_RADIUS.get()))) {
            Platoon platoon = PlatoonRegistry.platoonOf(level, pmc.getId());
            if (platoon != null) {
                platoons.add(platoon);
            } else if (fob.assignedLiving.contains(pmc.getUUID())) {
                units.add(pmc);
            } else {
                OrderReport.fail(issuer, OrderFailure.NOT_IN_PLATOON, pmc);
            }
        }
        for (Platoon platoon : platoons) {
            // Ships and planes have nowhere to stand at a base.
            if (this.action == Action.GARRISON && platoon.domain() != Domain.LAND) {
                OrderReport.fail(issuer, OrderFailure.WRONG_DOMAIN);
                continue;
            }
            if (this.action == Action.GARRISON) PlatoonRegistry.adopt(level, platoon);
            for (int id : platoon.memberIds()) {
                if (level.getEntity(id) instanceof PmcUnitEntity member) units.add(member);
            }
        }

        int done = switch (this.action) {
            case GARRISON -> FobGarrison.garrison(issuer, level, fob, units);
            case SORTIE -> FobGarrison.sortie(level, fob, units);
            case RELEASE -> FobGarrison.release(level, fob, units);
        };
        if (this.action == Action.GARRISON) PlatoonRegistry.refresh(level);
        NetworkHandler.orderFeedback(issuer, order, "message.tacz_sewv." + order.replace('_', '.'), done,
                this.action == Action.RELEASE ? ChatFormatting.YELLOW : ChatFormatting.GREEN);
    }
}
