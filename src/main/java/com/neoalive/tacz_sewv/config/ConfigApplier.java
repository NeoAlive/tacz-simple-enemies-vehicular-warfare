package com.neoalive.tacz_sewv.config;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.PacketDistributor;

import com.neoalive.tacz_sewv.entity.ai.utility.Doctrine;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketOpenConfigUI;

public final class ConfigApplier {

    private ConfigApplier() {}

    public static void open(ServerPlayer player, boolean global) {
        boolean canEdit = player.hasPermissions(2);
        Map<Integer, Object> values = new HashMap<>();
        Set<Integer> overrides = new HashSet<>();
        Set<Integer> pinned = new HashSet<>();
        Map<Integer, Object> pack = ServerSettings.globalValues();
        if (canEdit) {
            for (ConfigEntry entry : writableServerEntries()) {
                Object fallback = pack.getOrDefault(entry.index, ServerSettings.defaultValue(entry));
                if (global) {
                    if (pack.containsKey(entry.index)) overrides.add(entry.index);
                    values.put(entry.index, fallback);
                } else {
                    Object local = ServerSettings.rawValue(player.server, entry);
                    boolean isLocal = ServerSettings.isLocal(entry, local);
                    if (isLocal) overrides.add(entry.index);
                    if (ServerSettings.isPinned(entry)) pinned.add(entry.index);
                    values.put(entry.index, isLocal ? local : fallback);
                }
            }
        }
        NetworkHandler.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                new PacketOpenConfigUI(canEdit, global, ServerSettings.revision(), values, canEdit ? pack : Map.of(), overrides, pinned));
    }

    public static Map<Integer, Object> captureClientSnapshot() {
        Map<Integer, Object> out = new HashMap<>();
        for (ConfigEntry e : ConfigRegistry.forScope(ConfigScope.CLIENT)) {
            out.put(e.index, e.read());
        }
        return out;
    }

    public static void applyClient(Map<Integer, String> drafts) {
        for (Map.Entry<Integer, String> change : drafts.entrySet()) {
            ConfigEntry entry = ConfigRegistry.byIndex(change.getKey());
            if (entry == null || entry.scope != ConfigScope.CLIENT) continue;
            Object parsed = ConfigValidator.parse(entry, change.getValue());
            if (parsed != null) entry.write(parsed);
        }
        ConfigPersistence.saveClient();
    }

    public static boolean applyServer(ServerPlayer player, boolean global, long revision,
                                      Map<Integer, String> drafts, Set<Integer> resets) {
        if (!player.hasPermissions(2)) {
            player.displayClientMessage(Component.translatable("message.tacz_sewv.config.no_permission")
                    .withStyle(ChatFormatting.RED), true);
            return false;
        }
        if (revision != ServerSettings.revision()) {
            player.displayClientMessage(Component.translatable("message.tacz_sewv.config.stale"), true);
            return false;
        }
        Map<Integer, Object> edits = new HashMap<>();
        Set<Integer> removals = new HashSet<>();
        for (Map.Entry<Integer, String> change : drafts.entrySet()) {
            ConfigEntry entry = ConfigRegistry.byIndex(change.getKey());
            if (entry == null || !ServerSettings.supports(entry)) continue;
            Object parsed = ConfigValidator.parse(entry, change.getValue());
            if (parsed == null) {
                player.displayClientMessage(Component.translatable("message.tacz_sewv.config.invalid",
                                Component.translatable(entry.labelKey()))
                        .withStyle(ChatFormatting.RED), true);
                return false;
            }
            edits.put(entry.index, parsed);
        }
        for (int id : resets) {
            ConfigEntry entry = ConfigRegistry.byIndex(id);
            if (entry != null && ServerSettings.supports(entry)) removals.add(id);
        }

        if (global) {
            if (!ServerSettings.saveGlobal(edits, removals)) {
                player.displayClientMessage(Component.translatable("message.tacz_sewv.config.profile_failed"), true);
                return false;
            }
        } else {
            MinecraftServer server = player.server;
            removals.forEach(id -> ServerSettings.resetLocal(server, ConfigRegistry.byIndex(id)));
            edits.forEach((id, value) -> ServerSettings.writeLocal(server, ConfigRegistry.byIndex(id), value, true));
            ConfigPersistence.saveServer();
        }
        ServerSettings.changed();
        Doctrine.refreshPresets();
        player.displayClientMessage(Component.translatable("message.tacz_sewv.config.saved")
                .withStyle(ChatFormatting.GREEN), true);
        return true;
    }

    public static void publish(ServerPlayer player) {
        if (!player.hasPermissions(2)) return;
        Component message = ServerSettings.publish()
                ? Component.translatable("message.tacz_sewv.config.published", "config/" + ServerSettings.EXPORT_FILE)
                : Component.translatable("message.tacz_sewv.config.profile_failed");
        player.sendSystemMessage(message);
    }

    public static List<ConfigEntry> writableServerEntries() {
        return ConfigRegistry.forScope(ConfigScope.SERVER).stream()
                .filter(ServerSettings::supports)
                .toList();
    }
}
