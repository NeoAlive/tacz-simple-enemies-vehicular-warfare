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
import com.neoalive.tacz_sewv.entity.unit.PmcCommanderEntity;
import com.neoalive.tacz_sewv.order.OrderFailure;
import com.neoalive.tacz_sewv.order.OrderReport;

/** Exit Platoon: the units leave, and stay out until joined again. */
public class PacketExitPlatoon {

    private final List<Integer> unitIds;

    public PacketExitPlatoon(List<Integer> unitIds) {
        this.unitIds = unitIds;
    }

    public PacketExitPlatoon(FriendlyByteBuf buf) {
        this.unitIds = PacketLists.readUnitIds(buf);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeCollection(this.unitIds, FriendlyByteBuf::writeVarInt);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            Player player = ctx.get().getSender();
            if (!(player instanceof ServerPlayer sp)) return;

            Set<Entity> done = new HashSet<>();
            int ordered = 0;
            for (int unitId : this.unitIds) {
                Entity e = player.level().getEntity(unitId);
                if (!(e instanceof PmcUnitEntity pmc)) {
                    OrderReport.fail(sp, OrderFailure.NOT_A_UNIT);
                    continue;
                }
                if (!OrderAuth.check(sp, pmc, "PacketExitPlatoon")) {
                    OrderReport.fail(sp, OrderFailure.NOT_OWNED);
                    continue;
                }
                // A hull leaves whole, so its other crewmen are already out. A commander answers for himself.
                boolean commander = pmc instanceof PmcCommanderEntity;
                if (!commander && !done.add(pmc.getRootVehicle())) continue;
                if (!PlatoonRegistry.exit(sp.serverLevel(), pmc)) {
                    OrderReport.fail(sp, OrderFailure.NOT_IN_PLATOON, pmc);
                    continue;
                }
                ordered++;
            }

            PlatoonRegistry.refresh(sp.serverLevel());

            NetworkHandler.orderFeedback(player, "platoon_exit", "message.tacz_sewv.platoon.exit", ordered, ChatFormatting.YELLOW);
        });
        ctx.get().setPacketHandled(true);
    }
}
