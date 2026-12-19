package com.neoalive.tacz_sewv.util;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistries;

import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;
import com.neoalive.tacz_sewv.util.WorldVehiclePools.Category;

public final class DatapackVehiclePresets extends PackDataReload {

    private static final String DIRECTORY = "sewv/presets";
    private static volatile Map<String, Map<TankFaction, Map<Category, List<String>>>> active = Map.of();

    public DatapackVehiclePresets() {
        super(new Gson(), DIRECTORY);
    }

    public static Map<String, Map<TankFaction, Map<Category, List<String>>>> active() {
        return active;
    }

    @Override
    protected void apply(Map<ResourceLocation, JsonElement> files, ResourceManager manager, ProfilerFiller profiler) {
        Map<String, Map<TankFaction, Map<Category, List<String>>>> loaded = new TreeMap<>();
        Set<String> vehicles = new java.util.HashSet<>(VehiclePoolCatalogSource.scan());
        int remaining = 4096;
        for (var file : new TreeMap<>(files).entrySet()) {
            ResourceLocation source = file.getKey();
            JsonElement data = file.getValue();
            if (loaded.size() >= 32 || remaining <= 0) {
                warn(DIRECTORY, source, "Preset catalog is full");
                continue;
            }
            if (source.toString().length() > 256) {
                warn(DIRECTORY, source, "Preset ID is too long");
                continue;
            }
            try {
                JsonObject root = data.getAsJsonObject();
                boolean eligible = true;
                if (root.has("requires")) {
                    for (JsonElement requirement : root.getAsJsonArray("requires")) {
                        String mod = string(requirement);
                        if (!ModList.get().isLoaded(mod)) {
                            warn(DIRECTORY, source, "Preset disabled; missing optional mod " + mod);
                            eligible = false;
                        }
                    }
                }
                if (!eligible) continue;
                Map<TankFaction, Map<Category, List<String>>> factions = new EnumMap<>(TankFaction.class);
                root.getAsJsonObject("vehicles").entrySet().forEach(factionRow -> {
                    TankFaction faction = TankFaction.valueOf(factionRow.getKey().toUpperCase(Locale.ROOT));
                    Map<Category, List<String>> pools = new EnumMap<>(Category.class);
                    factionRow.getValue().getAsJsonObject().entrySet().forEach(row -> {
                        Category category = Category.valueOf(row.getKey().toUpperCase(Locale.ROOT));
                        Set<String> ids = new LinkedHashSet<>();
                        for (JsonElement element : row.getValue().getAsJsonArray()) {
                            ResourceLocation id = ResourceLocation.tryParse(string(element));
                            if (id == null || id.toString().length() > 256 || !(category.isItemPool() ? ForgeRegistries.ITEMS.containsKey(id)
                                    : vehicles.contains(id.toString()) || VehiclePoolCatalogSource.isVehicleId(id.toString()))) {
                                warn(DIRECTORY, source, faction + "/" + category + ": unresolved " + element);
                            } else {
                                ids.add(id.toString());
                            }
                        }
                        if (ids.size() > 512) throw new IllegalArgumentException("Too many entries in " + category);
                        if (!ids.isEmpty()) pools.put(category, List.copyOf(ids));
                    });
                    factions.put(faction, Map.copyOf(pools));
                });
                int entries = factions.values().stream().flatMap(pools -> pools.values().stream())
                        .mapToInt(List::size).sum();
                if (entries > remaining) throw new IllegalArgumentException("Preset catalog exceeds its entry limit");
                if (entries > 0) {
                    loaded.put(source.toString(), Map.copyOf(factions));
                    remaining -= entries;
                }
            } catch (RuntimeException e) {
                warn(DIRECTORY, source, "Invalid preset: " + e.getMessage());
            }
        }
        if (!loaded.equals(active)) PoolEditRevision.globalChanged();
        active = Collections.unmodifiableMap(loaded);
    }

    private static String string(JsonElement element) {
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Expected a string: " + element);
        }
        return element.getAsString();
    }
}
