package com.neoalive.tacz_sewv.entity.ai.command.commander;

import java.util.List;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.debug.SewvDiag;
import com.neoalive.tacz_sewv.order.OrderReport;

/** One line to the owner per order: who, what, how many, and why. */
final class CommanderReport {

    private CommanderReport() {}

    static void given(CommanderFacts facts, CommanderOrder order, List<PmcUnitEntity> took, String reason) {
        SewvDiag.command("commander {} orders {} units={} reason={}", facts.commander.getId(), order.key, took.size(), reason);
        if (!SewvConfig.COMMANDER_REPORTS.get()) return;
        OrderReport.ok(facts.owner, Component.empty()
                .append(facts.commander.getDisplayName().copy().withStyle(ChatFormatting.GOLD))
                .append(Component.literal(": ").withStyle(ChatFormatting.DARK_GRAY))
                .append(Component.translatable("message.tacz_sewv.commander.given",
                        Component.translatable("gui.tacz_sewv.commander.order." + order.key).withStyle(ChatFormatting.WHITE),
                        CommanderFacts.bodiesOf(took),
                        Component.translatable("gui.tacz_sewv.commander.reason." + reason)).withStyle(ChatFormatting.GRAY)));
    }
}
