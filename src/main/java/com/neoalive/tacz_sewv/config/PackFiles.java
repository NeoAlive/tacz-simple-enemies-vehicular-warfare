package com.neoalive.tacz_sewv.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLPaths;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.loadout.LoadoutManager;
import com.neoalive.tacz_sewv.network.PacketMinePool;
import com.neoalive.tacz_sewv.util.GlobalPools;
import com.neoalive.tacz_sewv.util.GlobalTargeting;

public final class PackFiles {

    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    static final String MANIFEST = "pack.json";
    static final List<String> REQUIRED = List.of(ServerSettings.GLOBAL_FILE, GlobalPools.JSON_FILE);
    private static final List<String> FILES = List.of(
            ServerSettings.GLOBAL_FILE, GlobalPools.JSON_FILE, GlobalTargeting.FILE, MANIFEST);
    private static final String JOURNAL = ".sewv-import-transaction";
    private static String identity = "Loose Global files";
    private static String lastCheck = "No pack check run";
    private static String lastLoad = "No pack load recorded";

    private PackFiles() {}

    public static void writeJson(Path path, JsonObject data) throws IOException {
        Files.writeString(path, JSON.toJson(data) + System.lineSeparator());
    }

    static JsonObject readJson(Path path) throws IOException {
        return JsonParser.parseString(Files.readString(path)).getAsJsonObject();
    }

    static String modVersion() {
        return ModList.get().getModContainerById(TaczSewv.MODID).orElseThrow().getModInfo().getVersion().toString();
    }

    public static void refreshIdentity() {
        Path path = FMLPaths.CONFIGDIR.get().resolve(MANIFEST);
        String next = "Loose Global files";
        try {
            if (!Files.notExists(path)) next = identity(readJson(path));
        } catch (IOException | RuntimeException e) {
            next = "Invalid " + MANIFEST;
            TaczSewv.LOGGER.warn("Could not read pack identity from {}", path, e);
        }
        setIdentity(next);
        recordLoad();
    }

    private static void setIdentity(String next) {
        if (!next.equals(identity)) TaczSewv.LOGGER.info("Combined Arms pack: {}", next);
        identity = next;
    }

    public static void stop() {
        identity = "Loose Global files";
        lastCheck = "No pack check run";
        lastLoad = "No pack load recorded";
    }

    private static void recordLoad() {
        List<String> failed = new ArrayList<>();
        if (ServerSettings.loadFailed()) failed.add(ServerSettings.GLOBAL_FILE);
        if (GlobalPools.loadFailed()) failed.add(GlobalPools.JSON_FILE);
        if (GlobalTargeting.loadFailed()) failed.add(GlobalTargeting.FILE);
        lastLoad = failed.isEmpty() ? "Global files loaded" : "Last load kept previous values for " + String.join(", ", failed);
    }

    public static String summary() {
        return identity + "; " + lastLoad + "; " + lastCheck;
    }

    static void checked(int count) {
        lastCheck = "Last pack check: " + count + " finding(s)";
    }

    private static String identity(JsonObject manifest) {
        if (!manifest.has("schemaVersion") || !new com.google.gson.JsonPrimitive(1).equals(manifest.get("schemaVersion"))) {
            throw new IllegalArgumentException("Unsupported pack schema version");
        }
        return requiredString(manifest, "name") + " " + requiredString(manifest, "version")
                + " (Combined Arms " + requiredString(manifest, "combinedArmsVersion") + ")";
    }

    private static String requiredString(JsonObject json, String key) {
        JsonElement element = json.get(key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()
                || element.getAsString().isBlank()) throw new IllegalArgumentException("Missing pack " + key);
        return element.getAsString();
    }

    public static int importPack(CommandSourceStack source, boolean apply) {
        Path config = FMLPaths.CONFIGDIR.get();
        Path incoming = config.resolve("sewv-import");
        Path candidate = null;
        try {
            candidate = Files.createTempDirectory(config, ".sewv-import-candidate-");
            for (String file : FILES) {
                Path from = incoming.resolve(file);
                if (Files.exists(from)) Files.copy(from, candidate.resolve(file));
            }
            JsonObject manifest = readJson(candidate.resolve(MANIFEST));
            String pack = identity(manifest);
            List<String> components = new ArrayList<>();
            for (JsonElement element : manifest.getAsJsonArray("components")) {
                String name = element.getAsString();
                if (MANIFEST.equals(name) || !FILES.contains(name) || components.contains(name)) {
                    throw new IllegalArgumentException("Invalid pack component: " + name);
                }
                components.add(name);
            }
            if (!components.containsAll(REQUIRED)) throw new IllegalArgumentException("Missing required pack components");
            for (String component : components) readJson(candidate.resolve(component));
            var settings = ServerSettings.read(candidate.resolve(ServerSettings.GLOBAL_FILE));
            JsonObject poolJson = readJson(candidate.resolve(GlobalPools.JSON_FILE));
            var pools = GlobalPools.parse(poolJson);
            JsonObject targetingJson = components.contains(GlobalTargeting.FILE)
                    ? readJson(candidate.resolve(GlobalTargeting.FILE)) : new JsonObject();
            var targeting = GlobalTargeting.parse(targetingJson);
            info(source, pack);
            if (!requiredString(manifest, "combinedArmsVersion").equals(modVersion())) {
                info(source, "Warning: bundle was built for a different Combined Arms version");
            }
            if (manifest.has("requires")) {
                for (JsonElement requirement : manifest.getAsJsonArray("requires")) {
                    if (!requirement.isJsonPrimitive() || !requirement.getAsJsonPrimitive().isString()
                            || requirement.getAsString().isBlank()) {
                        throw new IllegalArgumentException("Invalid mod requirement: " + requirement);
                    }
                    String mod = requirement.getAsString();
                    if (ModList.get().isLoaded(mod)) continue;
                    if (apply) throw new IllegalArgumentException("Required mod is missing: " + mod);
                    info(source, "Error: required mod is missing: " + mod);
                }
            }
            PackDiagnostics.checkPools(pools, incoming.resolve(GlobalPools.JSON_FILE).toString()).forEach(line -> info(source, line));
            PackDiagnostics.unknownSettings(readJson(candidate.resolve(ServerSettings.GLOBAL_FILE))).forEach(line -> info(source, line));
            for (String component : components) {
                Path active = config.resolve(component);
                String change = Files.notExists(active) ? "Add " : Files.mismatch(active, candidate.resolve(component)) < 0
                        ? "Keep " : "Replace ";
                info(source, change + component);
            }
            if (!components.contains(GlobalTargeting.FILE) && Files.exists(config.resolve(GlobalTargeting.FILE))) {
                info(source, "Remove " + GlobalTargeting.FILE);
            }
            PackDiagnostics.shadowed(source.getServer(), settings).forEach(line -> info(source, line));
            if (!apply) return 1;
            activate(config, candidate, components);
            ServerSettings.install(settings);
            GlobalPools.install(pools, poolJson);
            GlobalTargeting.install(targetingJson, targeting);
            setIdentity(pack);
            recordLoad();
            LoadoutManager.reapply(source.getServer());
            source.getServer().getPlayerList().getPlayers().forEach(PacketMinePool::sendTo);
            info(source, "Applied " + pack);
            return 1;
        } catch (IOException | RuntimeException e) {
            TaczSewv.LOGGER.error("Pack import failed", e);
            source.sendFailure(Component.literal("Pack import failed: " + e.getMessage()));
            return 0;
        } finally {
            cleanCandidate(candidate);
        }
    }

    static void activate(Path config, Path candidate, List<String> components) throws IOException {
        Path journal = config.resolve(JOURNAL);
        if (!Files.notExists(journal)) throw new IOException("An interrupted import must be recovered first");
        Path backup = Files.createTempDirectory(config, ".sewv-import-backup-");
        try {
            for (String file : FILES) {
                Path from = config.resolve(file);
                if (Files.exists(from)) Files.copy(from, backup.resolve(file));
            }
            Files.move(backup, journal, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            cleanCandidate(backup);
            throw e;
        }
        try {
            for (String file : FILES) {
                if (components.contains(file) || MANIFEST.equals(file)) {
                    replace(candidate.resolve(file), config.resolve(file));
                } else {
                    Files.deleteIfExists(config.resolve(file));
                }
            }
            String backupName = backup.getFileName().toString().substring(1);
            Files.move(journal, config.resolve(backupName), StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | RuntimeException e) {
            try {
                restore(config);
            } catch (IOException | RuntimeException restoreError) {
                e.addSuppressed(restoreError);
            }
            throw e;
        }
    }

    private static void replace(Path from, Path to) throws IOException {
        Path staged = Files.createTempFile(to.getParent(), ".sewv-import-", ".tmp");
        try {
            Files.copy(from, staged, StandardCopyOption.REPLACE_EXISTING);
            Files.move(staged, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    public static void recoverInterruptedImport() {
        try {
            restore(FMLPaths.CONFIGDIR.get());
        } catch (IOException e) {
            throw new IllegalStateException("Could not recover the interrupted Combined Arms pack import", e);
        }
    }

    static void restore(Path config) throws IOException {
        Path journal = config.resolve(JOURNAL);
        if (Files.notExists(journal)) return;
        for (String file : FILES) {
            Path previous = journal.resolve(file);
            if (Files.exists(previous)) replace(previous, config.resolve(file));
            else Files.deleteIfExists(config.resolve(file));
        }
        Path recovered = Files.createTempDirectory(config, ".sewv-import-recovered-");
        Files.move(journal, recovered.resolve("backup"), StandardCopyOption.ATOMIC_MOVE);
        cleanCandidate(recovered.resolve("backup"));
        try {
            Files.deleteIfExists(recovered);
        } catch (IOException e) {
            TaczSewv.LOGGER.warn("Could not clean recovered pack staging directory {}", recovered, e);
        }
    }

    private static void cleanCandidate(Path candidate) {
        if (candidate == null) return;
        try {
            for (String file : FILES) Files.deleteIfExists(candidate.resolve(file));
            Files.deleteIfExists(candidate);
        } catch (IOException e) {
            TaczSewv.LOGGER.warn("Could not clean pack staging directory {}", candidate, e);
        }
    }

    public static void info(CommandSourceStack source, String line) {
        source.sendSuccess(() -> Component.literal(line), false);
    }
}
