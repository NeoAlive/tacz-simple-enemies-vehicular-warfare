package com.neoalive.tacz_sewv.util;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.Consumer;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.fml.loading.FMLPaths;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.loadout.LoadoutLayer;

/** Installation-wide server pools. A successful file replacement publishes the new snapshot. */
public final class GlobalPools {

    public record Data(WorldVehiclePools vehicles, WorldVehicleClasses misc, LoadoutLayer weapons) {
        static Data initialDefaults() {
            WorldVehicleClasses misc = new WorldVehicleClasses();
            misc.resetToDefaults();
            return new Data(WorldVehiclePools.initialGlobalDefaults(), misc, new LoadoutLayer());
        }

        void resetToDefaults() {
            vehicles.clear();
            vehicles.resetToDefaults();
            misc.resetToDefaults();
            weapons.clear();
        }

        static Data fromLegacyNbt(CompoundTag tag) {
            return new Data(WorldVehiclePools.load(tag.getCompound("vehicles"), false),
                    WorldVehicleClasses.load(tag.getCompound("misc")),
                    LoadoutLayer.load(tag.getCompound("weapons")));
        }
    }

    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final String FILE_NAME = "tacz_sewv-global-pools";
    public static final String JSON_FILE = FILE_NAME + ".json";
    private static volatile Data current;
    private static JsonObject loadedJson;
    private static boolean readFailed;

    public static boolean loadFailed() {
        return readFailed;
    }

    private GlobalPools() {}

    public static Data get() {
        Data data = current;
        return data == null ? load() : data;
    }

    private static Path file() {
        return FMLPaths.CONFIGDIR.get().resolve(JSON_FILE);
    }

    private static synchronized Data load() {
        if (current == null) reload();
        return current;
    }

    /** Rereads the file and keeps the last working configuration if it cannot be parsed. */
    public static boolean reload() {
        Path file = file();
        return reload(file, file.resolveSibling(FILE_NAME + ".nbt"));
    }

    static synchronized boolean reload(Path file, Path legacy) {
        try {
            JsonObject json = openJson(file, legacy);
            Data next = GlobalPoolsJson.decode(json);
            return install(next, json);
        } catch (IOException | RuntimeException e) {
            TaczSewv.LOGGER.error("Could not read global pools from {}", file, e);
            readFailed = true;
            if (current == null) current = Data.initialDefaults();
            return false;
        }
    }

    public static synchronized boolean install(Data next, JsonObject json) {
        boolean changed = current == null || !GlobalPoolsJson.encode(current).equals(GlobalPoolsJson.encode(next));
        current = next;
        loadedJson = json;
        readFailed = false;
        if (changed) PoolEditRevision.globalChanged();
        return changed;
    }

    public static synchronized boolean edit(ServerPlayer player, Consumer<Data> edit) {
        Data previous = get();
        if (!readFailed) {
            Data next = GlobalPoolsJson.decode(GlobalPoolsJson.encode(previous));
            edit.accept(next);
            try {
                JsonObject json = GlobalPoolsJson.encode(next);
                writeJson(file(), json);
                current = next;
                loadedJson = json;
                return true;
            } catch (IOException e) {
                TaczSewv.LOGGER.error("Could not save global pools to {}", file(), e);
            }
        }
        player.displayClientMessage(Component.translatable("message.tacz_sewv.pool.global_save_failed"), true);
        return false;
    }

    static Data open(Path file, Path legacy) throws IOException {
        return GlobalPoolsJson.decode(openJson(file, legacy));
    }

    private static JsonObject openJson(Path file, Path legacy) throws IOException {
        if (!Files.notExists(file)) return readJson(file);
        Data data = Files.notExists(legacy) ? Data.initialDefaults() : Data.fromLegacyNbt(NbtIo.readCompressed(legacy.toFile()));
        JsonObject json = GlobalPoolsJson.encode(data);
        try {
            writeJson(file, json);
        } catch (IOException e) {
            TaczSewv.LOGGER.warn("Could not create global pools file {}", file, e);
        }
        return json;
    }

    public static Data read(Path file) throws IOException {
        return parse(readJson(file));
    }

    public static Data parse(JsonObject root) {
        return GlobalPoolsJson.decode(root);
    }

    private static JsonObject readJson(Path file) throws IOException {
        try (Reader reader = Files.newBufferedReader(file)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }

    public static synchronized void exportGlobal(Path destination) throws IOException {
        get();
        if (readFailed) throw new IOException("Global pools failed to load");
        writeJson(destination, loadedJson);
    }

    static void write(Path file, Data data) throws IOException {
        writeJson(file, GlobalPoolsJson.encode(data));
    }

    private static void writeJson(Path file, JsonObject json) throws IOException {
        Path temp = Files.createTempFile(file.getParent(), "sewv-global-pools-", ".tmp");
        try {
            Files.writeString(temp, JSON.toJson(json) + System.lineSeparator());
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            try {
                Files.deleteIfExists(temp);
            } catch (IOException e) {
                TaczSewv.LOGGER.warn("Could not delete {}", temp, e);
            }
        }
    }
}
