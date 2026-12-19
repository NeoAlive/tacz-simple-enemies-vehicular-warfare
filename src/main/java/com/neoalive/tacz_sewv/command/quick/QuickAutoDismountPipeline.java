package com.neoalive.tacz_sewv.command.quick;

import java.util.List;

import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.entity.ai.support.AutoDismount;
import com.neoalive.tacz_sewv.network.NetworkHandler;

/** Toggles automatic carrier dismounts for owned PMCs. */
public final class QuickAutoDismountPipeline implements QuickCommandPipeline {

    @Override
    public void execute(ServerPlayer issuer, QuickCommandContext context) {
        if (!(issuer.level() instanceof ServerLevel level)) return;
        List<PmcUnitEntity> units = QuickCommandUnits.owned(issuer, level, context.unitIds(),
                context.unitRadius(SewvConfig.QUICK_LAND_RADIUS.get()));
        if (units.isEmpty()) {
            NetworkHandler.orderFeedback(issuer, "auto_dismount", "message.tacz_sewv.auto_dismount.none", 0,
                    ChatFormatting.GRAY);
            return;
        }
        boolean enabled = units.stream().anyMatch(unit -> !AutoDismount.autoEnabled(unit));
        units.forEach(unit -> AutoDismount.setAuto(unit, enabled));
        NetworkHandler.orderFeedback(issuer, "auto_dismount",
                enabled ? "message.tacz_sewv.auto_dismount.on" : "message.tacz_sewv.auto_dismount.off",
                units.size(), ChatFormatting.GREEN);
    }
}
