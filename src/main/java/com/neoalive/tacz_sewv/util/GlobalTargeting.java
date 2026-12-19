package com.neoalive.tacz_sewv.util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraftforge.fml.loading.FMLPaths;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.entity.ai.targeting.StackEntry;
import com.neoalive.tacz_sewv.entity.ai.targeting.TargetStack;
import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;

public final class GlobalTargeting {

    public static final String FILE = "tacz_sewv-global-targeting.json";
    private static volatile Map<TankFaction, WorldTargetStack.Stack> stacks = Map.of();
    private static JsonObject loaded = new JsonObject();
    private static boolean readFailed;

    public static boolean loadFailed() {
        return readFailed;
    }

    private GlobalTargeting() {}

    public static WorldTargetStack.Stack forFaction(TankFaction faction) {
        WorldTargetStack.Stack stack = stacks.get(faction);
        return stack != null ? stack : WorldTargetStack.builtInDefault();
    }

    public static boolean contains(TankFaction faction) {
        return stacks.containsKey(faction);
    }

    public static void reload() {
        try {
            Path path = FMLPaths.CONFIGDIR.get().resolve(FILE);
            JsonObject next = Files.notExists(path) ? new JsonObject() : JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            install(next, parse(next));
        } catch (IOException | RuntimeException e) {
            readFailed = true;
            TaczSewv.LOGGER.error("Could not read {}", FILE, e);
        }
    }

    public static void install(JsonObject json, Map<TankFaction, WorldTargetStack.Stack> parsed) {
        if (!parsed.equals(stacks)) PoolEditRevision.globalChanged();
        stacks = parsed;
        loaded = json;
        readFailed = false;
        TargetStack.invalidate();
    }

    public static void clear() {
        stacks = Map.of();
        loaded = new JsonObject();
        readFailed = false;
        TargetStack.invalidate();
    }

    public static void export(Path destination) throws IOException {
        if (readFailed) throw new IOException("Global targeting failed to load");
        com.neoalive.tacz_sewv.config.PackFiles.writeJson(destination, loaded);
    }

    public static Map<TankFaction, WorldTargetStack.Stack> parse(JsonObject root) {
        Map<TankFaction, WorldTargetStack.Stack> result = new EnumMap<>(TankFaction.class);
        root.entrySet().forEach(entry -> {
            TankFaction faction = TankFaction.valueOf(entry.getKey().toUpperCase(Locale.ROOT));
            JsonObject row = entry.getValue().getAsJsonObject();
            List<String> priority = rows(row, "priority");
            List<String> excluded = rows(row, "excluded");
            result.put(faction, WorldTargetStack.clean(priority, excluded, VehiclePoolCatalogSource::isVehicleId));
        });
        return Map.copyOf(result);
    }

    private static List<String> rows(JsonObject row, String key) {
        List<String> result = new ArrayList<>();
        if (!row.has(key)) return result;
        for (JsonElement element : row.getAsJsonArray(key)) {
            if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()
                    || StackEntry.parse(element.getAsString()) == null || result.size() == WorldTargetStack.MAX_ROWS) {
                throw new IllegalArgumentException("Invalid targeting row in " + key + ": " + element);
            }
            result.add(element.getAsString());
        }
        return result;
    }
}
