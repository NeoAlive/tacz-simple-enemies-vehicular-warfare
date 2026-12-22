package com.neoalive.tacz_sewv.network;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import net.minecraft.ChatFormatting;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.network.NetworkEvent;

import com.neoalive.tacz_sewv.crew.OrderAuth;
import com.neoalive.tacz_sewv.entity.ai.command.platoon.PlatoonRegistry;
import com.neoalive.tacz_sewv.entity.unit.PmcCommanderEntity;

/** Switches whether the selected Commander(s) may dispatch auto-orders. */
public class PacketToggleAutoOrders {

    private final List<Integer> unitIds;

    public PacketToggleAutoOrders(List<Integer> unitIds) {
        this.unitIds = unitIds;
    }

    public PacketToggleAutoOrders(FriendlyByteBuf buf) {
        this.unitIds = PacketLists.readUnitIds(buf);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeCollection(this.unitIds, FriendlyByteBuf::writeVarInt);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            Player player = ctx.get().getSender();
            if (!(player instanceof ServerPlayer sp)) return;

            // A commander is named directly or by the hull he rides. The rest of the selection is ignored.
            Set<PmcCommanderEntity> commanders = new LinkedHashSet<>();
            for (int unitId : this.unitIds) {
                PmcCommanderEntity c = PlatoonRegistry.commanderOf(player.level().getEntity(unitId));
                if (c != null && OrderAuth.check(sp, c, "PacketToggleAutoOrders")) commanders.add(c);
            }
            // One switch for all of them: on if any is off.
            boolean on = false;
            for (PmcCommanderEntity c : commanders) on |= !c.autoOrdersEnabled();
            for (PmcCommanderEntity c : commanders) c.setAutoOrdersEnabled(on);

            String base = "message.tacz_sewv.platoon.auto_orders" + (commanders.isEmpty() ? "" : on ? ".on" : ".off");
            NetworkHandler.orderFeedback(player, "auto_orders", base, commanders.size(),
                    on ? ChatFormatting.GREEN : ChatFormatting.YELLOW);
        });
        ctx.get().setPacketHandled(true);
    }
}
