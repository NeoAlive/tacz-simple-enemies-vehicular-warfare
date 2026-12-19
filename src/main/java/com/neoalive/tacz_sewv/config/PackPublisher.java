package com.neoalive.tacz_sewv.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraftforge.fml.loading.FMLPaths;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.loadout.LoadoutEditorAccess;
import com.neoalive.tacz_sewv.loadout.LoadoutLayer;
import com.neoalive.tacz_sewv.loadout.WeaponCatalogSource;
import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;
import com.neoalive.tacz_sewv.util.GlobalPools;
import com.neoalive.tacz_sewv.util.GlobalTargeting;

public final class PackPublisher {

    private static final List<String> COMPONENTS = List.of(ServerSettings.GLOBAL_FILE, GlobalPools.JSON_FILE,
            GlobalTargeting.FILE);

    private PackPublisher() {}

    public static int publish(CommandSourceStack source, String name, String version) {
        return publish(source, name, version, false);
    }

    public static int publish(CommandSourceStack source, String name, String version, boolean semLoadouts) {
        if (!source.hasPermission(2)) return 0;
        if (name.isBlank() || version.isBlank()) {
            source.sendFailure(Component.translatable("command.tacz_sewv.pack.identity_required"));
            return 0;
        }
        try {
            Path output = export(FMLPaths.CONFIGDIR.get().resolve("sewv-export"), name.strip(), version.strip(), semLoadouts);
            source.sendSuccess(() -> Component.translatable("command.tacz_sewv.pack.published",
                    "config/sewv-export/" + output.getFileName()), false);
            return 1;
        } catch (IOException | RuntimeException e) {
            TaczSewv.LOGGER.error("Could not publish Combined Arms pack", e);
            source.sendFailure(Component.translatable("command.tacz_sewv.pack.publish_failed"));
            return 0;
        }
    }

    private static Path export(Path root, String name, String version, boolean semLoadouts) throws IOException {
        Files.createDirectories(root);
        Path staging = Files.createTempDirectory(root, ".publishing-");
        try {
            ServerSettings.exportGlobal(staging.resolve(ServerSettings.GLOBAL_FILE));
            GlobalPools.exportGlobal(staging.resolve(GlobalPools.JSON_FILE));
            GlobalTargeting.export(staging.resolve(GlobalTargeting.FILE));
            JsonObject manifest = new JsonObject();
            manifest.addProperty("schemaVersion", 1);
            manifest.addProperty("name", name);
            manifest.addProperty("version", version);
            manifest.addProperty("combinedArmsVersion", PackFiles.modVersion());
            JsonArray components = new JsonArray();
            COMPONENTS.forEach(components::add);
            manifest.add("components", components);
            if (semLoadouts) {
                JsonArray extras = new JsonArray();
                for (TankFaction faction : TankFaction.values()) {
                    String folder = LoadoutLayer.folderOf(faction);
                    JsonObject loadouts = LoadoutEditorAccess.semFile(GlobalPools.get().weapons().faction(folder),
                            row -> !WeaponCatalogSource.isSbwGun(row.gunId));
                    if (loadouts.getAsJsonObject("loadouts").size() == 0) continue;
                    String file = "sem-unit-loadouts-" + folder + ".json";
                    PackFiles.writeJson(staging.resolve(file), loadouts);
                    extras.add(file);
                }
                manifest.add("semLoadouts", extras);
            }
            PackFiles.writeJson(staging.resolve(PackFiles.MANIFEST), manifest);

            Path output = root.resolve(staging.getFileName().toString().replace(".publishing-", "pack-"));
            return Files.move(staging, output, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | RuntimeException e) {
            try {
                try (var files = Files.list(staging)) {
                    for (Path file : files.toList()) Files.deleteIfExists(file);
                }
                Files.deleteIfExists(staging);
            } catch (IOException cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
    }
}
