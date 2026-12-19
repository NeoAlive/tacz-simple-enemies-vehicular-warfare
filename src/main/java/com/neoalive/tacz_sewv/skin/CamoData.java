package com.neoalive.tacz_sewv.skin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraftforge.event.AddReloadListenerEvent;

import com.neoalive.tacz_sewv.util.PackDataReload;

public final class CamoData extends PackDataReload {

    private static final String DIRECTORY = "sewv/camo";
    private final net.minecraft.core.RegistryAccess registries;

    public CamoData(AddReloadListenerEvent event) {
        super(new Gson(), DIRECTORY);
        this.registries = event.getRegistryAccess();
    }

    @Override
    protected void apply(Map<ResourceLocation, JsonElement> files, ResourceManager manager, ProfilerFiller profiler) {
        Map<String, List<String>> rows = new LinkedHashMap<>(CamoTable.defaults());
        var biomes = registries.registryOrThrow(Registries.BIOME);
        new TreeMap<>(files).forEach((source, data) -> {
            try {
                data.getAsJsonObject().entrySet().forEach(entry -> {
                    String key = entry.getKey();
                    if (!key.matches("(ru|us|pmc)_[1-9][0-9]{0,8}")) {
                        PackDataReload.warn(DIRECTORY, source, "Invalid skin key " + key);
                        return;
                    }
                    try {
                        List<String> ids = new ArrayList<>();
                        for (JsonElement element : entry.getValue().getAsJsonArray()) {
                            if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
                                throw new IllegalArgumentException("Expected biome IDs");
                            }
                            ResourceLocation id = ResourceLocation.tryParse(element.getAsString());
                            if (id == null || !biomes.containsKey(id)) {
                                PackDataReload.warn(DIRECTORY, source, key + ": unknown biome " + element);
                            } else {
                                ids.add(id.toString());
                            }
                        }
                        if (!ids.isEmpty() || entry.getValue().getAsJsonArray().isEmpty()) rows.put(key, List.copyOf(ids));
                    } catch (RuntimeException e) {
                        PackDataReload.warn(DIRECTORY, source, key + ": " + e.getMessage());
                    }
                });
            } catch (RuntimeException e) {
                PackDataReload.warn(DIRECTORY, source, "Expected a skin table");
            }
        });
        CamoTable.install(CamoTable.build(rows));
    }
}
