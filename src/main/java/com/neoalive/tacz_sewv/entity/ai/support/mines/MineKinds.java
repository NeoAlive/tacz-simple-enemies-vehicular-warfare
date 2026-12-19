package com.neoalive.tacz_sewv.entity.ai.support.mines;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;
import org.slf4j.Logger;

import com.neoalive.tacz_sewv.util.PackDataReload;

/**
 * How each mine item in the MINE pool is laid: which entity it becomes, whether it sits on the
 * ground, faces the enemy, or hangs on a wall, and how far apart two of them go. A datapack table
 * ({@code data/<ns>/sewv/mines/*.json}, item id to entry) so an addon mine needs no code. A file that
 * names an item replaces that item's whole entry.
 */
public final class MineKinds {

    private static final Logger LOGGER = LogUtils.getLogger();

    public enum Placement {
        /** Flat on the ground, no facing (TM-62, BLU-43). */
        GROUND,
        /** On the ground, yawed at the expected approach (Claymore). */
        DIRECTIONAL,
        /** On a wall face, beam across the approach lane (EDD). */
        WALL;

        @Nullable
        static Placement parse(String s) {
            try {
                return valueOf(s.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }

    public record Kind(ResourceLocation item, ResourceLocation entity, Placement placement, double spacing) {}

    private static volatile Map<ResourceLocation, Kind> active = fallback();
    private static final Set<ResourceLocation> WARNED = new HashSet<>();

    private MineKinds() {}

    /** The built-in SBW mines only. A safety net, not a second copy of the shipped table. */
    public static Map<ResourceLocation, Kind> fallback() {
        Map<ResourceLocation, Kind> out = new HashMap<>();
        put(out, "superbwarfare:tm_62", "superbwarfare:tm_62", Placement.GROUND, 4.0);
        put(out, "superbwarfare:blu_43_mine", "superbwarfare:blu_43", Placement.GROUND, 3.0);
        put(out, "superbwarfare:claymore_mine", "superbwarfare:claymore", Placement.DIRECTIONAL, 3.0);
        put(out, "superbwarfare:edd", "superbwarfare:edd", Placement.WALL, 4.0);
        return Map.copyOf(out);
    }

    private static void put(Map<ResourceLocation, Kind> out, String item, String entity, Placement p, double spacing) {
        ResourceLocation id = new ResourceLocation(item);
        out.put(id, new Kind(id, new ResourceLocation(entity), p, spacing));
    }

    /** The entry for a pool item, or null (warned once) when nothing says how to lay it. */
    @Nullable
    public static Kind of(ResourceLocation item) {
        Kind k = active.get(item);
        if (k == null && WARNED.add(item)) {
            LOGGER.warn("[sewv] Mine pool lists {} but no sewv/mines entry says how to lay it - skipped", item);
        }
        return k;
    }

    public static Map<ResourceLocation, Kind> all() {
        return active;
    }

    static Map<ResourceLocation, Kind> parse(Map<ResourceLocation, JsonElement> files) {
        Map<ResourceLocation, Kind> out = new HashMap<>(fallback());
        Map<String, ResourceLocation> owners = new HashMap<>();
        ResourceLocation builtIn = new ResourceLocation("tacz_sewv", "built_in");
        out.keySet().forEach(id -> owners.put(id.toString(), builtIn));
        for (Map.Entry<ResourceLocation, JsonElement> file : PackDataReload.ordered(files)) {
            ResourceLocation source = file.getKey();
            if (!file.getValue().isJsonObject()) {
                PackDataReload.warn("sewv/mines", source, "Expected an object");
                continue;
            }
            JsonObject root = file.getValue().getAsJsonObject();
            if (!PackDataReload.validMode("sewv/mines", source, root)) continue;
            boolean additive = PackDataReload.additive(root);
            for (Map.Entry<String, JsonElement> entry : root.entrySet()) {
                if ("merge".equals(entry.getKey())) continue;
                try {
                    ResourceLocation item = ResourceLocation.tryParse(entry.getKey());
                    if (item == null) throw new IllegalArgumentException("Invalid item ID");
                    if (!PackDataReload.mayApply("sewv/mines", item.toString(), source, additive, owners)) continue;
                    JsonObject row = entry.getValue().getAsJsonObject();
                    ResourceLocation entity = row.has("entity") ? ResourceLocation.tryParse(row.get("entity").getAsString()) : null;
                    Placement placement = row.has("placement") ? Placement.parse(row.get("placement").getAsString()) : null;
                    double spacing = row.has("spacing") ? row.get("spacing").getAsDouble() : 3.0;
                    if (entity == null || placement == null || !Double.isFinite(spacing)) {
                        throw new IllegalArgumentException("Expected entity, placement and finite spacing");
                    }
                    out.put(item, new Kind(item, entity, placement, Math.max(1.5, spacing)));
                    owners.put(item.toString(), source);
                } catch (RuntimeException e) {
                    PackDataReload.warn("sewv/mines", source, entry.getKey() + ": " + e.getMessage());
                }
            }
        }
        return Map.copyOf(out);
    }

    public static final class Loader extends PackDataReload {

        private static final Gson GSON = new GsonBuilder().setLenient().create();

        public Loader() {
            super(GSON, "sewv/mines");
        }

        @Override
        protected void apply(Map<ResourceLocation, JsonElement> files, ResourceManager manager,
                             ProfilerFiller profiler) {
            active = parse(files);
            WARNED.clear();
            LOGGER.info("[sewv] Loaded {} mine kinds", active.size());
        }
    }
}
