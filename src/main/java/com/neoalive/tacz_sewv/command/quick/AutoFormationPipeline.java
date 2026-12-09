package com.neoalive.tacz_sewv.command.quick;

import java.util.List;

import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.entity.ai.support.AutoFormation;
import com.neoalive.tacz_sewv.network.NetworkHandler;

/** Auto Formation on or off for the selection, which becomes one group ({@link AutoFormation}). */
public final class AutoFormationPipeline implements QuickCommandPipeline {

    @Override
    public void execute(ServerPlayer issuer, QuickCommandContext context) {
        if (!(issuer.level() instanceof ServerLevel level)) return;
        List<PmcUnitEntity> units = QuickCommandUnits.owned(issuer, level, context.unitIds(),
                context.unitRadius(SewvConfig.QUICK_LAND_RADIUS.get()));
        if (units.size() < 2) {
            NetworkHandler.orderFeedback(issuer, "auto_formation", "message.tacz_sewv.auto_formation.too_few", 0,
                    ChatFormatting.GRAY);
            return;
        }
        boolean on = AutoFormation.toggle(units, level.getGameTime());
        NetworkHandler.orderFeedback(issuer, "auto_formation",
                on ? "message.tacz_sewv.auto_formation.on" : "message.tacz_sewv.auto_formation.off", units.size(),
                ChatFormatting.GREEN, units.size());
    }
}
