package com.neoalive.tacz_sewv.command.quick;

import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.entity.ai.support.OrderStandDown;
import com.neoalive.tacz_sewv.entity.ai.support.SandbagDeploy;
import com.neoalive.tacz_sewv.entity.ai.support.SupportRole;
import com.neoalive.tacz_sewv.entity.ai.support.mines.MinefieldPlanner;
import com.neoalive.tacz_sewv.network.NetworkHandler;

/**
 * Deploy Sandbag: each selected combat engineer starts a dig, then puts down one bag facing the
 * nearest known enemy (else where the player looks). Same cap and cooldown as before.
 */
public final class QuickDeploySandbagPipeline implements QuickCommandPipeline {

    @Override
    public void execute(ServerPlayer issuer, QuickCommandContext context) {
        ServerLevel level = issuer.serverLevel();
        double radius = context.unitRadius(SewvConfig.QUICK_LAND_RADIUS.get());
        Vec3 look = issuer.getLookAngle();
        float lookYaw = MinefieldPlanner.yaw(look.x, look.z);
        int placed = 0;
        for (PmcUnitEntity pmc : QuickCommandUnits.onFootOwned(issuer, level, context.unitIds(), radius)) {
            if (SupportRole.of(pmc) != SupportRole.COMBAT_ENGINEER) continue;
            if (!SandbagDeploy.ready(pmc, level.getGameTime())) continue;
            float yaw = SandbagDeploy.threatYaw(level, pmc, lookYaw);
            if (SandbagDeploy.spot(level, pmc, yaw) == null) continue;
            OrderStandDown.clearForNewOrder(pmc, "DeploySandbag");
            SandbagDeploy.order(pmc, yaw);
            placed++;
        }
        if (placed == 0) {
            NetworkHandler.orderFeedback(issuer, "deploy_sandbag", "message.tacz_sewv.deploy_sandbag.none", 0,
                    ChatFormatting.GRAY);
            return;
        }
        NetworkHandler.orderFeedback(issuer, "deploy_sandbag", "message.tacz_sewv.deploy_sandbag",
                placed, ChatFormatting.GREEN, placed);
    }
}
