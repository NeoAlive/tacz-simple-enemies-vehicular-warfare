package com.neoalive.tacz_sewv.config;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import javax.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.fml.loading.FMLPaths;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.entity.ai.utility.Doctrine;

/** Server config pack defaults and explicit world overrides. */
public final class ServerSettings {

    static final String GLOBAL_FILE = "tacz_sewv-global-settings.json";
    public static final String EXPORT_FILE = "sewv-export/" + GLOBAL_FILE;
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final ThreadLocal<Boolean> RAW = new ThreadLocal<>();
    private static volatile Map<Integer, Object> global = Map.of();
    private static volatile Set<String> pinned = Set.of();
    private static Map<Integer, Object> defaults = Map.of();
    private static long revision;
    private static boolean readFailed;

    public static boolean loadFailed() {
        return readFailed;
    }

    private ServerSettings() {}

    public static void prepare() {
        ConfigRegistry.bootstrap();
        Map<Integer, Object> builtIn = new HashMap<>();
        for (ConfigEntry entry : ConfigApplier.writableServerEntries()) {
            Object value = ConfigValidator.parse(entry, entry.defaultDraftString());
            if (value != null) builtIn.put(entry.index, value);
        }
        defaults = Map.copyOf(builtIn);
        pinned = Set.of();
        global = Map.of();
        reload();
    }

    public static void start(MinecraftServer server) {
        pinned = pins(server).snapshot();
        Doctrine.refreshPresets();
    }

    public static void stop() {
        pinned = Set.of();
        global = Map.of();
    }

    public static void reload() {
        Path path = FMLPaths.CONFIGDIR.get().resolve(GLOBAL_FILE);
        try {
            install(read(path));
            return;
        } catch (IOException | RuntimeException e) {
            readFailed = true;
            TaczSewv.LOGGER.error("Could not read global server settings from {}", path, e);
        }
        Doctrine.refreshPresets();
    }

    static void install(Map<Integer, Object> values) {
        if (!global.equals(values)) changed();
        global = values;
        readFailed = false;
        Doctrine.refreshPresets();
    }

    static Map<Integer, Object> read(Path file) throws IOException {
        if (Files.notExists(file)) return Map.of();
        Map<Integer, Object> result = new HashMap<>();
        try (Reader reader = Files.newBufferedReader(file)) {
            JsonObject config = JsonParser.parseReader(reader).getAsJsonObject();
            for (var field : config.entrySet()) {
                ConfigEntry entry = ConfigRegistry.byKey(field.getKey());
                if (entry == null || !supports(entry)) {
                    TaczSewv.LOGGER.warn("Ignoring unknown global server setting {}", field.getKey());
                    continue;
                }
                boolean list = entry.type == ConfigValueType.MULTILINE_IDS;
                if (list ? !field.getValue().isJsonArray() : !field.getValue().isJsonPrimitive()) {
                    throw new IOException("Invalid global server setting " + field.getKey());
                }
                if (list && field.getValue().getAsJsonArray().asList().stream()
                        .anyMatch(value -> !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())) {
                    throw new IOException("Expected a list of IDs for " + field.getKey());
                }
                Object value = JSON.fromJson(field.getValue(), Object.class);
                String draft = field.getValue().isJsonPrimitive() ? field.getValue().getAsString()
                        : ConfigValidator.formatDraft(value);
                Object parsed = ConfigValidator.parse(entry, draft);
                if (parsed == null) {
                    throw new IOException("Invalid global server setting " + field.getKey());
                }
                result.put(entry.index, parsed);
            }
        }
        return Map.copyOf(result);
    }

    static void write(Path file, Map<Integer, Object> values) throws IOException {
        JsonObject config = new JsonObject();
        for (ConfigEntry entry : ConfigApplier.writableServerEntries()) {
            if (values.containsKey(entry.index)) config.add(entry.key, JSON.toJsonTree(values.get(entry.index)));
        }
        Path temp = Files.createTempFile(file.getParent(), "sewv-settings-", ".tmp");
        try {
            Files.writeString(temp, JSON.toJson(config) + System.lineSeparator());
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public static boolean supports(ConfigEntry entry) {
        return entry.scope == ConfigScope.SERVER && (entry.isWritable() || entry.gameruleKey != null);
    }

    static Object defaultValue(ConfigEntry entry) {
        return defaults.get(entry.index);
    }

    static long revision() {
        return revision;
    }

    static void changed() {
        revision++;
    }

    static Map<Integer, Object> globalValues() {
        return global;
    }

    static boolean saveGlobal(Map<Integer, Object> edits, Set<Integer> resets) {
        if (readFailed) return false;
        Map<Integer, Object> next = new HashMap<>(global);
        resets.forEach(next::remove);
        next.putAll(edits);
        try {
            write(FMLPaths.CONFIGDIR.get().resolve(GLOBAL_FILE), next);
            global = Map.copyOf(next);
            return true;
        } catch (IOException e) {
            TaczSewv.LOGGER.error("Could not save global server settings", e);
            return false;
        }
    }

    static boolean publish() {
        if (readFailed) return false;
        Map<Integer, Object> profile = new HashMap<>();
        for (ConfigEntry entry : ConfigApplier.writableServerEntries()) {
            Object value = global.get(entry.index);
            if (value == null) value = defaultValue(entry);
            if (value != null) profile.put(entry.index, value);
        }
        try {
            Path destination = FMLPaths.CONFIGDIR.get().resolve(EXPORT_FILE);
            Files.createDirectories(destination.getParent());
            write(destination, profile);
            return true;
        } catch (IOException e) {
            TaczSewv.LOGGER.error("Could not publish global server settings", e);
            return false;
        }
    }

    static void exportGlobal(Path destination) throws IOException {
        if (readFailed) throw new IOException("Global server settings failed to load");
        write(destination, global);
    }

    public static Object forgeValue(ForgeConfigSpec.ConfigValue<?> value, Object local) {
        if (global.isEmpty() || RAW.get() != null) return local;
        return effective(ConfigRegistry.forForgeValue(value), local);
    }

    public static boolean gameRule(GameRules.Key<?> rule, boolean local) {
        if (global.isEmpty() || RAW.get() != null) return local;
        return (Boolean) effective(ConfigRegistry.forGameRule(rule), local);
    }

    private static Object effective(@Nullable ConfigEntry entry, Object local) {
        if (entry == null) return local;
        Object pack = global.get(entry.index);
        return pack == null ? local : resolve(local, pack, defaultValue(entry), pinned.contains(entry.key));
    }

    static Object resolve(Object local, @Nullable Object pack, Object builtIn, boolean pinned) {
        return pack != null && !overrides(local, builtIn, pinned) ? pack : local;
    }

    private static boolean overrides(Object local, Object builtIn, boolean pinned) {
        return pinned || !Objects.equals(local, builtIn);
    }

    static Object rawValue(MinecraftServer server, ConfigEntry entry) {
        if (entry.gameruleKey != null) return server.getGameRules().getRule(entry.gameruleKey).get();
        RAW.set(true);
        try {
            return entry.read();
        } finally {
            RAW.remove();
        }
    }

    static boolean isPinned(ConfigEntry entry) {
        return pinned.contains(entry.key);
    }

    static boolean isLocal(ConfigEntry entry, Object local) {
        return overrides(local, defaultValue(entry), pinned.contains(entry.key));
    }

    static void resetLocal(MinecraftServer server, ConfigEntry entry) {
        writeLocal(server, entry, defaultValue(entry), false);
    }

    static void writeLocal(MinecraftServer server, ConfigEntry entry, Object value, boolean pin) {
        if (entry.gameruleKey != null) {
            server.getGameRules().getRule(entry.gameruleKey).set((Boolean) value, null);
        } else {
            entry.write(value);
        }
        setPin(server, entry, pin);
    }

    public static void gameRuleChanged(MinecraftServer server, GameRules.Key<GameRules.BooleanValue> rule) {
        ConfigEntry entry = ConfigRegistry.forGameRule(rule);
        if (entry != null && server.overworld() != null) {
            setPin(server, entry, true);
            changed();
        }
    }

    private static void setPin(MinecraftServer server, ConfigEntry entry, boolean pin) {
        Pins data = pins(server);
        if (pin ? data.keys.add(entry.key) : data.keys.remove(entry.key)) {
            data.setDirty();
            pinned = data.snapshot();
        }
    }

    private static Pins pins(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(Pins::load, Pins::new, "tacz_sewv_settings");
    }

    private static final class Pins extends SavedData {
        private final Set<String> keys = new HashSet<>();

        Set<String> snapshot() {
            return Set.copyOf(this.keys);
        }

        static Pins load(CompoundTag tag) {
            Pins pins = new Pins();
            for (Tag entry : tag.getList("keys", Tag.TAG_STRING)) pins.keys.add(entry.getAsString());
            return pins;
        }

        @Override
        public CompoundTag save(CompoundTag tag) {
            ListTag list = new ListTag();
            this.keys.stream().sorted().map(StringTag::valueOf).forEach(list::add);
            tag.put("keys", list);
            return tag;
        }
    }
}
