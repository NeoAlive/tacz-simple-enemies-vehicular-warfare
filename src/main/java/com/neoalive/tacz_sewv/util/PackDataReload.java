package com.neoalive.tacz_sewv.util;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;

/** Keeps the active datapack warnings available to the pack check. */
public abstract class PackDataReload extends SimpleJsonResourceReloadListener {

    private static final Map<String, List<String>> FINDINGS = new ConcurrentHashMap<>();
    private final String table;
    private final Gson gson;

    private static final class Resources extends TreeMap<ResourceLocation, JsonElement> {
        private final Map<ResourceLocation, Integer> priority = new java.util.HashMap<>();
    }

    protected PackDataReload(Gson gson, String table) {
        super(gson, table);
        this.table = table;
        this.gson = gson;
    }

    @Override
    protected Map<ResourceLocation, JsonElement> prepare(ResourceManager manager, ProfilerFiller profiler) {
        FINDINGS.remove(table);
        FileToIdConverter converter = FileToIdConverter.json(table);
        Resources files = new Resources();
        List<String> packOrder = manager.listPacks().map(pack -> pack.packId()).toList();
        converter.listMatchingResources(manager).forEach((path, resource) -> {
            try (var reader = resource.openAsReader()) {
                ResourceLocation key = converter.fileToId(path);
                JsonElement json = net.minecraft.util.GsonHelper.fromJson(this.gson, reader, JsonElement.class);
                if (json == null || json.isJsonNull()) throw new IllegalArgumentException("Expected a JSON document");
                files.put(key, json);
                files.priority.put(key, packOrder.indexOf(resource.sourcePackId()));
            } catch (IOException | RuntimeException e) {
                warn(table, path + " (" + resource.sourcePackId() + ")", "Invalid JSON: " + e.getMessage());
            }
        });
        return files;
    }

    public static List<Map.Entry<ResourceLocation, JsonElement>> ordered(Map<ResourceLocation, JsonElement> files) {
        return files.entrySet().stream().sorted(java.util.Comparator
                .<Map.Entry<ResourceLocation, JsonElement>, Boolean>comparing(entry ->
                        entry.getValue().isJsonObject() && entry.getValue().getAsJsonObject().has("merge"))
                .thenComparingInt(entry -> files instanceof Resources resources && entry.getValue().isJsonObject()
                        && entry.getValue().getAsJsonObject().has("merge")
                        ? resources.priority.getOrDefault(entry.getKey(), -1) : -1)
                .thenComparing(Map.Entry::getKey)).toList();
    }

    public static void warn(String table, Object source, String problem) {
        String message = table + " " + source + ": " + problem;
        FINDINGS.computeIfAbsent(table, key -> Collections.synchronizedList(new ArrayList<>())).add(message);
        com.neoalive.tacz_sewv.TaczSewv.LOGGER.warn("{}", message);
    }

    public static List<String> findings() {
        return FINDINGS.values().stream().flatMap(list -> {
            synchronized (list) {
                return List.copyOf(list).stream();
            }
        }).sorted().toList();
    }

    public static boolean validMode(String table, ResourceLocation source, JsonObject root) {
        JsonElement element = root.get("merge");
        if (element == null || new com.google.gson.JsonPrimitive("add").equals(element)
                || new com.google.gson.JsonPrimitive("replace").equals(element)) return true;
        warn(table, source, "Unknown merge mode " + element);
        return false;
    }

    public static boolean additive(JsonObject root) {
        return new com.google.gson.JsonPrimitive("add").equals(root.get("merge"));
    }

    public static boolean mayApply(String table, String key, ResourceLocation source, boolean additive,
                                   Map<String, ResourceLocation> owners) {
        ResourceLocation previous = owners.get(key);
        if (!additive || previous == null) return true;
        warn(table, source, "Add conflicts with " + previous + " at " + key + "; use replace to override");
        return false;
    }
}
