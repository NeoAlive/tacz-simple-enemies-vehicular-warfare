package com.neoalive.tacz_sewv.command.quick;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import javax.annotation.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.command.quick.scavenge.ScavengeAccess;
import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.entity.ai.breach.BreachMethod;
import com.neoalive.tacz_sewv.entity.ai.breach.BreachOrders;
import com.neoalive.tacz_sewv.entity.ai.breach.BreachRules.Side;
import com.neoalive.tacz_sewv.entity.ai.breach.DoorSite;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.order.OrderReport;

/**
 * Stack Up ({@code method} null) lines the men up at the door under the crosshair. Breach sends the team
 * there in, or stacks one first when nobody stands at it. Without a door under the crosshair Breach goes to
 * every team the chosen units are in. One instance per wheel value, like Cover and Hold.
 */
public final class QuickBreachPipeline implements QuickCommandPipeline {

    private final Side side;
    @Nullable
    private final BreachMethod method;

    public QuickBreachPipeline(Side side, @Nullable BreachMethod method) {
        this.side = side;
        this.method = method;
    }

    @Override
    public void execute(ServerPlayer issuer, QuickCommandContext context) {
        String order = this.method == null ? "stack_up" : "breach";
        ServerLevel level = issuer.serverLevel();
        BlockPos door = context.aimBlock() == null ? null : DoorSite.find(level, context.aimBlock());

        if (this.method != null) {
            Set<BreachOrders.Team> teams = new LinkedHashSet<>();
            BreachOrders.Team aimed = door == null ? null : BreachOrders.teamAt(level, issuer.getUUID(), door);
            if (aimed != null) teams.add(aimed);
            if (door == null) {
                for (PmcUnitEntity pmc : units(issuer, context)) {
                    BreachOrders.Team team = BreachOrders.teamOf(pmc);
                    if (team != null) teams.add(team);
                }
            }
            if (!teams.isEmpty()) {
                int men = 0;
                for (BreachOrders.Team team : teams) men += BreachOrders.go(team, this.method);
                NetworkHandler.orderFeedback(issuer, order, "message.tacz_sewv.breach.go", men, ChatFormatting.GREEN);
                return;
            }
        }
        if (door == null) {
            refuse(issuer, order, "no_door");
            return;
        }
        List<PmcUnitEntity> men = units(issuer, context);
        if (men.isEmpty()) {
            refuse(issuer, order, "no_units");
            return;
        }
        Vec3 from = Vec3.ZERO;
        for (PmcUnitEntity pmc : men) from = from.add(pmc.position().scale(1.0 / men.size()));
        DoorSite site = DoorSite.of(level, door, from);
        if (!site.handOpened(level)) {
            refuse(issuer, order, "locked");
            return;
        }
        if (!ScavengeAccess.claimAllows(level, door, issuer.getUUID())) {
            refuse(issuer, order, "claimed");
            return;
        }
        int taken = BreachOrders.stack(level, issuer.getUUID(), men, site, this.side,
                this.method == null ? BreachMethod.KICK : this.method, this.method != null);
        if (taken == 0) {
            refuse(issuer, order, "no_room");
            return;
        }
        NetworkHandler.orderFeedback(issuer, order, "message.tacz_sewv.breach.ordered", taken, ChatFormatting.GREEN);
    }

    private static List<PmcUnitEntity> units(ServerPlayer issuer, QuickCommandContext context) {
        return new ArrayList<>(QuickCommandUnits.onFootOwned(issuer, issuer.serverLevel(), context.unitIds(),
                context.unitRadius(SewvConfig.QUICK_LAND_RADIUS.get())));
    }

    private static void refuse(ServerPlayer issuer, String order, String why) {
        OrderReport.ok(issuer, NetworkHandler.orderLine(order, null,
                Component.translatable("message.tacz_sewv.breach." + why).withStyle(ChatFormatting.GRAY)));
    }
}
