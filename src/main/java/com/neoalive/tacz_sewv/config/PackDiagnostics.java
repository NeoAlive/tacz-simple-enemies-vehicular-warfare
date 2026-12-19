package com.neoalive.tacz_sewv.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.gson.JsonObject;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.registries.ForgeRegistries;

import com.neoalive.tacz_sewv.entity.ai.targeting.StackEntry;
import com.neoalive.tacz_sewv.loadout.LoadoutLayer;
import com.neoalive.tacz_sewv.loadout.WeaponCatalogSource;
import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;
import com.neoalive.tacz_sewv.util.GlobalPools;
import com.neoalive.tacz_sewv.util.GlobalTargeting;
import com.neoalive.tacz_sewv.util.PackDataReload;
import com.neoalive.tacz_sewv.util.VehiclePoolCatalogSource;
import com.neoalive.tacz_sewv.util.WorldTargetStack;
import com.neoalive.tacz_sewv.util.WorldVehicleClasses;
import com.neoalive.tacz_sewv.util.WorldVehiclePools;
import com.neoalive.tacz_sewv.util.WorldVehiclePools.Category;

public final class PackDiagnostics {

    private PackDiagnostics() {}

    public static int check(CommandSourceStack source) {
        Path config = FMLPaths.CONFIGDIR.get();
        List<String> findings = new ArrayList<>();
        Path settings = config.resolve(ServerSettings.GLOBAL_FILE);
        if (!Files.notExists(settings)) {
            try {
                findings.addAll(unknownSettings(PackFiles.readJson(settings)));
                if (!ServerSettings.read(settings).equals(ServerSettings.globalValues())) {
                    findings.add("Info: " + settings + " differs from the active settings; use /reload");
                }
            } catch (IOException | RuntimeException e) {
                findings.add("Error: " + settings + ": " + e.getMessage());
            }
        }
        Path pools = config.resolve(GlobalPools.JSON_FILE);
        if (!Files.notExists(pools)) {
            try {
                findings.addAll(checkPools(GlobalPools.read(pools), pools.toString()));
            } catch (IOException | RuntimeException e) {
                findings.add("Error: " + pools + ": " + e.getMessage());
            }
        }
        Path targeting = config.resolve(GlobalTargeting.FILE);
        if (!Files.notExists(targeting)) {
            try {
                GlobalTargeting.parse(PackFiles.readJson(targeting));
            } catch (IOException | RuntimeException e) {
                findings.add("Error: " + targeting + ": " + e.getMessage());
            }
        }
        LoadoutLayer local = LoadoutLayer.get(source.getServer());
        if (local != null) {
            var level = source.getLevel();
            findings.addAll(checkPools(new GlobalPools.Data(WorldVehiclePools.get(level), WorldVehicleClasses.get(level), local),
                    "Local pools"));
            WorldTargetStack stacks = WorldTargetStack.inspect(level);
            for (TankFaction faction : TankFaction.values()) {
                var stack = stacks.of(faction);
                String layer = stacks.hasLocal(faction) ? "Local" : GlobalTargeting.contains(faction) ? "Global" : "built-in";
                if ("built-in".equals(layer)) continue;
                java.util.stream.Stream.concat(stack.priority().stream(), stack.excluded().stream()).forEach(raw -> {
                    StackEntry entry = StackEntry.parse(raw);
                    if (entry == null) return;
                    ResourceLocation id = ResourceLocation.tryParse(entry.value());
                    if (entry.kind() == StackEntry.Kind.TYPE && !ForgeRegistries.ENTITY_TYPES.containsKey(id)) {
                        findings.add("Warning: " + layer + " targeting " + faction + ": unresolved entity " + raw);
                    } else if (entry.kind() == StackEntry.Kind.MOD && !net.minecraftforge.fml.ModList.get().isLoaded(entry.value())) {
                        findings.add("Info: " + layer + " targeting " + faction + ": optional namespace unavailable " + raw);
                    }
                });
            }
        }
        findings.addAll(shadowed(source.getServer(), ServerSettings.globalValues()));
        findings.addAll(PackDataReload.findings());
        PackFiles.checked(findings.size());
        PackFiles.info(source, PackFiles.summary());
        findings.forEach(line -> PackFiles.info(source, line));
        PackFiles.info(source, "Client skins: check the client assets with /sewvc pack_skins");
        return findings.size();
    }

    public static List<String> localSummary(MinecraftServer server) {
        return shadowed(server, ServerSettings.globalValues());
    }

    static List<String> unknownSettings(JsonObject settings) {
        return settings.keySet().stream().filter(key -> {
            ConfigEntry entry = ConfigRegistry.byKey(key);
            return entry == null || !ServerSettings.supports(entry);
        }).map(key -> "Warning: " + ServerSettings.GLOBAL_FILE + ": unknown setting " + key).sorted().toList();
    }

    static List<String> shadowed(MinecraftServer server, Map<Integer, Object> defaults) {
        List<String> result = new ArrayList<>();
        for (ConfigEntry entry : ConfigApplier.writableServerEntries()) {
            Object global = defaults.get(entry.index);
            if (global == null) continue;
            Object local = ServerSettings.rawValue(server, entry);
            if (ServerSettings.isLocal(entry, local)) {
                result.add("Local " + entry.key + " = " + local + " shadows Global " + global
                        + (ServerSettings.isPinned(entry) ? " (pinned)" : " (legacy override)"));
            }
        }
        return result;
    }

    static List<String> checkPools(GlobalPools.Data pools, String source) {
        List<String> result = new ArrayList<>();
        Set<String> vehicles = new HashSet<>(VehiclePoolCatalogSource.scan());
        Set<String> guns = new HashSet<>(WeaponCatalogSource.gunIds());
        boolean gunIndexReady = !WeaponCatalogSource.taczGunIds().isEmpty();
        Set<String> attachments = new HashSet<>(WeaponCatalogSource.attachmentIds());
        for (TankFaction faction : TankFaction.values()) {
            String prefix = "Warning: " + source + " " + faction + " ";
            for (Category category : Category.values()) {
                for (String id : pools.vehicles().list(faction, category)) {
                    if (category.isItemPool() ? !itemExists(id) : !vehicles.contains(id) && !VehiclePoolCatalogSource.isVehicleId(id)) {
                        result.add(prefix + category + ": unresolved " + id);
                    }
                }
            }
            for (String id : pools.misc().listArmor(faction)) {
                if (!itemExists(id)) result.add(prefix + "armor: unresolved " + id);
            }
            for (var row : pools.weapons().faction(LoadoutLayer.folderOf(faction)).rows) {
                if (gunIndexReady && !guns.contains(row.gunId)) result.add(prefix + row.name + ": unresolved gun " + row.gunId);
                row.ids.forEach((key, id) -> {
                    if (id.isBlank()) return;
                    boolean attachment = WeaponCatalogSource.SLOT_OF_KEY.containsKey(key);
                    if (attachment ? gunIndexReady && !attachments.contains(id) : !itemExists(id)) {
                        result.add(prefix + row.name + ": unresolved " + key + " " + id);
                    }
                });
            }
        }
        if (!gunIndexReady) result.add("Info: TaCZ gun catalog unavailable");
        return result;
    }

    private static boolean itemExists(String id) {
        ResourceLocation key = ResourceLocation.tryParse(id);
        return key != null && ForgeRegistries.ITEMS.containsKey(key);
    }
}
