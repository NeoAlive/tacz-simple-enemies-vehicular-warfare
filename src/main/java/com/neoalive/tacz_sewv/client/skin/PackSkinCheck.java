package com.neoalive.tacz_sewv.client.skin;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.crew.CrewFacts;

@Mod.EventBusSubscriber(modid = TaczSewv.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class PackSkinCheck {

    private PackSkinCheck() {}

    @SubscribeEvent
    public static void register(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("sewvc").then(Commands.literal("pack_skins").executes(context -> {
            List<String> report = new ArrayList<>();
            for (Path dir : List.of(CrewSkinRegistry.unitSkinDirectory(), CrewSkinRegistry.armorDirectory(),
                    VehicleSkinRegistry.skinsDirectory())) {
                report.add((Files.isDirectory(dir) && Files.isReadable(dir) ? "Readable: " : "Missing or unreadable: ") + dir);
            }
            for (CrewFacts.Faction faction : List.of(CrewFacts.Faction.RU, CrewFacts.Faction.US, CrewFacts.Faction.PMC)) {
                String folder = faction.name().toLowerCase(Locale.ROOT) + "_unit";
                Path dir = CrewSkinRegistry.unitSkinDirectory().resolve(folder);
                if (!Files.isDirectory(dir)) report.add("Missing unit skin folder: " + dir);
                report.add(faction + " loaded infantry camo variants: " + CrewSkinRegistry.variantKeys("infantry", faction));
            }
            report.add("Loaded vehicle skins: " + VehicleSkinRegistry.size());
            report.forEach(line -> context.getSource().sendSuccess(() -> Component.literal(line), false));
            return 1;
        })));
    }
}
