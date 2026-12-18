package com.neoalive.tacz_sewv.util;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

import com.neoalive.tacz_sewv.loadout.LoadoutLayer;
import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;
import com.neoalive.tacz_sewv.util.VehicleTags.Tag;
import com.neoalive.tacz_sewv.util.WorldVehicleClasses.CueKind;
import com.neoalive.tacz_sewv.util.WorldVehiclePools.Category;

final class GlobalPoolsJson {

    private GlobalPoolsJson() {}

    static JsonObject encode(GlobalPools.Data data) {
        JsonObject root = new JsonObject();
        JsonObject vehicles = new JsonObject();
        JsonObject misc = new JsonObject();
        JsonObject cues = new JsonObject();
        JsonObject armor = new JsonObject();
        JsonObject weapons = new JsonObject();
        JsonObject roles = new JsonObject();
        for (TankFaction faction : TankFaction.values()) {
            JsonObject pools = new JsonObject();
            for (Category category : Category.values()) {
                pools.add(key(category), strings(data.vehicles().list(faction, category)));
            }
            vehicles.add(key(faction), pools);
            armor.add(key(faction), strings(data.misc().listArmor(faction)));
            weapons.add(key(faction), LoadoutLayer.encodeFaction(data.weapons().faction(LoadoutLayer.folderOf(faction))));
        }
        for (CueKind kind : CueKind.values()) {
            cues.add(key(kind), strings(data.misc().listCues(kind)));
        }
        data.vehicles().roleOverrides().forEach((id, masks) -> {
            JsonObject override = new JsonObject();
            override.add("add", strings(roleNames(masks[0])));
            override.add("remove", strings(roleNames(masks[1])));
            roles.add(id, override);
        });
        root.add("vehicles", vehicles);
        root.add("vehicle_roles", roles);
        misc.add("cues", cues);
        misc.add("armor", armor);
        root.add("misc", misc);
        root.add("weapons", weapons);
        return root;
    }

    static GlobalPools.Data decode(JsonObject root) {
        GlobalPools.Data data = new GlobalPools.Data(new WorldVehiclePools(), new WorldVehicleClasses(), new LoadoutLayer());
        data.resetToDefaults();
        JsonObject vehicles = object(root, "vehicles");
        JsonObject misc = object(root, "misc");
        JsonObject cues = object(misc, "cues");
        JsonObject armor = object(misc, "armor");
        JsonObject weapons = object(root, "weapons");
        for (TankFaction faction : TankFaction.values()) {
            String name = key(faction);
            JsonObject pools = object(vehicles, name);
            for (Category category : Category.values()) {
                String categoryName = key(category);
                if (pools.has(categoryName)) data.vehicles().set(faction, category, list(pools, categoryName));
            }
            if (armor.has(name)) data.misc().setArmor(faction, list(armor, name));
            if (weapons.has(name)) {
                data.weapons().set(LoadoutLayer.folderOf(faction), LoadoutLayer.decodeFaction(object(weapons, name)));
            }
        }
        for (CueKind kind : CueKind.values()) {
            if (cues.has(key(kind))) data.misc().setCues(kind, list(cues, key(kind)));
        }
        Map<String, int[]> roles = new TreeMap<>();
        JsonObject roleOverrides = object(root, "vehicle_roles");
        for (String id : roleOverrides.keySet()) {
            JsonObject override = object(roleOverrides, id);
            roles.put(id, new int[] {roleMask(list(override, "add")), roleMask(list(override, "remove"))});
        }
        data.vehicles().setRoleOverrides(roles);
        return data;
    }

    private static String key(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    private static JsonObject object(JsonObject parent, String key) {
        return parent.has(key) ? parent.getAsJsonObject(key) : new JsonObject();
    }

    private static JsonArray strings(List<String> values) {
        JsonArray array = new JsonArray();
        values.forEach(array::add);
        return array;
    }

    private static List<String> list(JsonObject parent, String key) {
        if (!parent.has(key)) return List.of();
        List<String> values = new ArrayList<>();
        for (JsonElement element : parent.getAsJsonArray(key)) {
            if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
                throw new JsonParseException("Expected a string in " + key);
            }
            values.add(element.getAsString());
        }
        return values;
    }

    private static List<String> roleNames(int mask) {
        List<String> names = new ArrayList<>();
        for (Tag tag : Tag.values()) {
            if (!tag.hullClass() && VehicleTags.has(mask, tag)) names.add(key(tag));
        }
        return names;
    }

    private static int roleMask(List<String> names) {
        int mask = 0;
        for (String name : names) {
            Tag tag = Tag.valueOf(name.toUpperCase(Locale.ROOT));
            if (tag.hullClass()) throw new JsonParseException("Expected a vehicle role, found " + name);
            mask |= tag.bit();
        }
        return mask;
    }
}
