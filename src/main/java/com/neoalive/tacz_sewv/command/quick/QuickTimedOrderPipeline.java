package com.neoalive.tacz_sewv.command.quick;

import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.nekoyuni.SimpleEnemyMod.entity.ai.orders.OrderType;

import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.entity.ai.support.TimedOrders;
import com.neoalive.tacz_sewv.network.NetworkHandler;

/** Cease Fire, Free Fire or Hold for a set time ({@link TimedOrders}); the plain leaves stay on {@link QuickSemOrderPipeline}. */
public final class QuickTimedOrderPipeline implements QuickCommandPipeline {

    private final OrderType order;
    private final TimedOrders.Kind kind;
    private final int seconds;

    public QuickTimedOrderPipeline(OrderType order, TimedOrders.Kind kind, int seconds) {
        this.order = order;
        this.kind = kind;
        this.seconds = seconds;
    }

    @Override
    public void execute(ServerPlayer issuer, QuickCommandContext context) {
        int ok = QuickSemOrders.apply(issuer, context.unitIds(),
                context.unitRadius(SewvConfig.QUICK_LAND_RADIUS.get()), this.order,
                pmc -> TimedOrders.write(pmc, this.kind, this.seconds));
        String id = QuickSemOrders.feedbackId(this.order);
        NetworkHandler.orderFeedback(issuer, id, "message.tacz_sewv.sem_order." + id + "_timed", ok,
                ChatFormatting.GREEN, this.seconds);
    }
}
