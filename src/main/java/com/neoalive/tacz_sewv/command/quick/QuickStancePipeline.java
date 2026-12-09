package com.neoalive.tacz_sewv.command.quick;

import java.util.List;

import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.entity.ai.support.UnitStance;
import com.neoalive.tacz_sewv.network.NetworkHandler;

/** Toggles autonomous kneeling and prone behavior for owned PMCs. */
public final class QuickStancePipeline implements QuickCommandPipeline {

    @Override
    public void execute(ServerPlayer issuer, QuickCommandContext context) {
        if (!(issuer.level() instanceof ServerLevel level)) return;
        List<PmcUnitEntity> units = QuickCommandUnits.owned(issuer, level, context.unitIds(),
                context.unitRadius(SewvConfig.QUICK_LAND_RADIUS.get()));
        if (units.isEmpty()) {
            NetworkHandler.orderFeedback(issuer, "stance", "message.tacz_sewv.stance.none", 0,
                    ChatFormatting.GRAY);
            return;
        }
        boolean enabled = units.stream().anyMatch(unit -> !UnitStance.autoEnabled(unit));
        units.forEach(unit -> UnitStance.setAuto(unit, enabled));
        NetworkHandler.orderFeedback(issuer, "stance",
                enabled ? "message.tacz_sewv.stance.on" : "message.tacz_sewv.stance.off",
                units.size(), ChatFormatting.GREEN, units.size());
    }
}
