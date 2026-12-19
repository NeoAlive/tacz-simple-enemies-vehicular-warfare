package com.neoalive.tacz_sewv.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonObject;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.fml.loading.FMLPaths;

import com.neoalive.tacz_sewv.entity.ai.utility.Doctrine;

public final class PackSettings {

    private static final LevelResource UNDO = new LevelResource("data/tacz_sewv-follow-pack-undo.json");

    private PackSettings() {}

    public static int get(CommandSourceStack source, String key) {
        ConfigEntry entry = ConfigRegistry.byKey(key);
        if (entry == null || !ServerSettings.supports(entry)) {
            source.sendFailure(Component.literal("Unknown server setting " + key));
            return 0;
        }
        Object local = ServerSettings.rawValue(source.getServer(), entry);
        Object global = ServerSettings.globalValues().get(entry.index);
        boolean overridden = ServerSettings.isLocal(entry, local);
        Object effective = overridden || global == null ? local : global;
        String layer = overridden ? ServerSettings.isPinned(entry) ? "pinned Local" : "legacy Local"
                : global != null ? "Global" : "built-in";
        PackFiles.info(source, key + " = " + effective + " (" + layer + ")");
        if (effective instanceof Boolean bool) return bool ? 1 : 0;
        if (effective instanceof Integer number) return number;
        if (effective instanceof List<?> list) return list.size();
        return 1;
    }

    public static int follow(CommandSourceStack source, String selection, boolean apply) {
        MinecraftServer server = source.getServer();
        try {
            List<ConfigEntry> selected = candidates(server, selection);
            JsonObject backup = new JsonObject();
            for (ConfigEntry entry : selected) {
                Object local = ServerSettings.rawValue(server, entry);
                Object inherited = ServerSettings.globalValues().getOrDefault(entry.index, ServerSettings.defaultValue(entry));
                PackFiles.info(source, entry.key + ": " + local + " -> " + inherited
                        + (ServerSettings.isPinned(entry) ? " (remove explicit pin)" : ""));
                JsonObject row = new JsonObject();
                row.addProperty("value", ConfigValidator.formatDraft(local));
                row.addProperty("pinned", ServerSettings.isPinned(entry));
                backup.add(entry.key, row);
            }
            if (apply && !selected.isEmpty()) {
                Path undo = server.getWorldPath(UNDO);
                Files.createDirectories(undo.getParent());
                Path temporary = Files.createTempFile(undo.getParent(), ".follow-pack-", ".tmp");
                try {
                    PackFiles.writeJson(temporary, backup);
                    Files.move(temporary, undo, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    Files.deleteIfExists(temporary);
                }
                selected.forEach(entry -> ServerSettings.resetLocal(server, entry));
                changed();
            }
            return selected.size();
        } catch (IOException | RuntimeException e) {
            source.sendFailure(Component.literal("Cannot follow pack defaults: " + e.getMessage()));
            return 0;
        }
    }

    public static int undo(CommandSourceStack source) {
        MinecraftServer server = source.getServer();
        Path undo = server.getWorldPath(UNDO);
        try {
            JsonObject backup = PackFiles.readJson(undo);
            Map<ConfigEntry, Object> values = new LinkedHashMap<>();
            Map<ConfigEntry, Boolean> pins = new LinkedHashMap<>();
            backup.entrySet().forEach(row -> {
                ConfigEntry entry = ConfigRegistry.byKey(row.getKey());
                JsonObject data = row.getValue().getAsJsonObject();
                Object value = entry == null ? null : ConfigValidator.parse(entry, data.get("value").getAsString());
                if (value == null || !ServerSettings.supports(entry)) throw new IllegalArgumentException(row.getKey());
                values.put(entry, value);
                pins.put(entry, data.get("pinned").getAsBoolean());
            });
            for (ConfigEntry entry : values.keySet()) {
                Object current = ServerSettings.rawValue(server, entry);
                if (ServerSettings.isLocal(entry, current)) {
                    throw new IllegalStateException(entry.key + " has been edited since follow-pack");
                }
            }
            values.forEach((entry, value) -> ServerSettings.writeLocal(server, entry, value, pins.get(entry)));
            changed();
            Files.delete(undo);
            PackFiles.info(source, "Restored " + values.size() + " Local setting(s)");
            return values.size();
        } catch (IOException | RuntimeException e) {
            source.sendFailure(Component.literal("Cannot restore Local settings: " + e.getMessage()));
            return 0;
        }
    }

    private static List<ConfigEntry> candidates(MinecraftServer server, String selection) throws IOException {
        List<ConfigEntry> selected = new ArrayList<>();
        if ("matched".equals(selection)) {
            Path previous;
            try (var backups = Files.list(FMLPaths.CONFIGDIR.get())) {
                previous = backups.filter(path -> path.getFileName().toString().startsWith("sewv-import-backup-"))
                        .filter(Files::isDirectory)
                        .max(java.util.Comparator.comparingLong(path -> path.toFile().lastModified())).orElse(null);
            }
            if (previous == null) throw new IOException("No previous Global profile backup");
            Map<Integer, Object> defaults = ServerSettings.read(previous.resolve(ServerSettings.GLOBAL_FILE));
            for (ConfigEntry entry : ConfigApplier.writableServerEntries()) {
                Object local = ServerSettings.rawValue(server, entry);
                if (local != null && local.equals(defaults.get(entry.index)) && ServerSettings.isLocal(entry, local)
                        && !ServerSettings.isPinned(entry)) selected.add(entry);
            }
        } else {
            for (String key : selection.split("[,\\s]+")) {
                ConfigEntry entry = ConfigRegistry.byKey(key);
                if (entry == null || !ServerSettings.supports(entry)) throw new IllegalArgumentException("Unknown server setting " + key);
                if (!selected.contains(entry) && ServerSettings.isLocal(entry, ServerSettings.rawValue(server, entry))) selected.add(entry);
            }
        }
        return selected;
    }

    private static void changed() {
        ConfigPersistence.saveServer();
        ServerSettings.changed();
        Doctrine.refreshPresets();
    }
}
