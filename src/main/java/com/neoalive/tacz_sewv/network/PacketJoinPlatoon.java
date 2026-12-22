package com.neoalive.tacz_sewv.network;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import net.minecraft.ChatFormatting;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.network.NetworkEvent;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.crew.OrderAuth;
import com.neoalive.tacz_sewv.entity.ai.command.platoon.PlatoonRegistry;
import com.neoalive.tacz_sewv.order.OrderFailure;
import com.neoalive.tacz_sewv.order.OrderReport;

/**
 * Join Platoon: the units, each with its whole hull, join the commander {@code commanderId} names. That is the
 * commander himself or the hull he rides. Each unit is judged on its own ({@link PlatoonRegistry#join}).
 */
public class PacketJoinPlatoon {

    private final List<Integer> unitIds;
    private final int commanderId;

    public PacketJoinPlatoon(List<Integer> unitIds, int commanderId) {
        this.unitIds = unitIds;
        this.commanderId = commanderId;
    }

    public PacketJoinPlatoon(FriendlyByteBuf buf) {
        this.unitIds = PacketLists.readUnitIds(buf);
        this.commanderId = buf.readVarInt();
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeCollection(this.unitIds, FriendlyByteBuf::writeVarInt);
        buf.writeVarInt(this.commanderId);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            Player player = ctx.get().getSender();
            if (!(player instanceof ServerPlayer sp)) return;

            Entity aimed = player.level().getEntity(this.commanderId);
            Set<Entity> done = new HashSet<>();
            int ordered = 0;
            for (int unitId : this.unitIds) {
                Entity e = player.level().getEntity(unitId);
                if (!(e instanceof PmcUnitEntity pmc)) {
                    OrderReport.fail(sp, OrderFailure.NOT_A_UNIT);
                    continue;
                }
                if (!OrderAuth.check(sp, pmc, "PacketJoinPlatoon")) {
                    OrderReport.fail(sp, OrderFailure.NOT_OWNED);
                    continue;
                }
                // A hull joins whole: one answer for its crew.
                if (!done.add(pmc.getRootVehicle())) continue;
                switch (PlatoonRegistry.join(sp.serverLevel(), aimed, pmc)) {
                    case OK -> ordered++;
                    case ALREADY_IN -> OrderReport.fail(sp, OrderFailure.ALREADY_IN_PLATOON, pmc);
                    case NOT_OWNED -> OrderReport.fail(sp, OrderFailure.NOT_OWNED);
                    case NO_PLATOON -> OrderReport.fail(sp, OrderFailure.NO_PLATOON_HERE);
                    case OTHER_COMMANDER -> OrderReport.fail(sp, OrderFailure.OTHER_COMMANDER, pmc);
                    case WRONG_DOMAIN -> OrderReport.fail(sp, OrderFailure.WRONG_DOMAIN, pmc);
                    case FULL -> OrderReport.fail(sp, OrderFailure.PLATOON_FULL, pmc);
                }
            }
            PlatoonRegistry.refresh(sp.serverLevel());

            NetworkHandler.orderFeedback(player, "platoon_join", "message.tacz_sewv.platoon.join", ordered, ChatFormatting.GREEN);
        });
        ctx.get().setPacketHandled(true);
    }
}
