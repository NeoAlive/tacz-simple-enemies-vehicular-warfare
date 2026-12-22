package com.neoalive.tacz_sewv.network;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import net.minecraft.ChatFormatting;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.network.NetworkEvent;

import com.neoalive.tacz_sewv.crew.OrderAuth;
import com.neoalive.tacz_sewv.entity.ai.command.commander.CommanderEvents;
import com.neoalive.tacz_sewv.entity.ai.command.commander.CommanderLevel;
import com.neoalive.tacz_sewv.entity.ai.command.platoon.PlatoonRegistry;
import com.neoalive.tacz_sewv.entity.unit.PmcCommanderEntity;

/** Sets how much the selected Commander(s) may order on their own. */
public class PacketCommanderLevel {

    private final List<Integer> unitIds;
    private final CommanderLevel level;

    public PacketCommanderLevel(List<Integer> unitIds, CommanderLevel level) {
        this.unitIds = unitIds;
        this.level = level;
    }

    public PacketCommanderLevel(FriendlyByteBuf buf) {
        this.unitIds = PacketLists.readUnitIds(buf);
        this.level = buf.readEnum(CommanderLevel.class);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeCollection(this.unitIds, FriendlyByteBuf::writeVarInt);
        buf.writeEnum(this.level);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            Player player = ctx.get().getSender();
            if (!(player instanceof ServerPlayer sp)) return;

            // A commander is named directly or by the hull he rides. The rest of the selection is ignored.
            Set<PmcCommanderEntity> commanders = new LinkedHashSet<>();
            for (int unitId : this.unitIds) {
                PmcCommanderEntity c = PlatoonRegistry.commanderOf(player.level().getEntity(unitId));
                if (c != null && OrderAuth.check(sp, c, "PacketCommanderLevel")) commanders.add(c);
            }
            for (PmcCommanderEntity c : commanders) CommanderEvents.setLevel(c, this.level);
            NetworkHandler.orderFeedback(player, "auto_orders", "message.tacz_sewv.platoon.auto_orders", commanders.size(),
                    this.level == CommanderLevel.OFF ? ChatFormatting.YELLOW : ChatFormatting.GREEN,
                    Component.translatable("gui.tacz_sewv.wheel.scale.commander." + this.level.key));
        });
        ctx.get().setPacketHandled(true);
    }
}
