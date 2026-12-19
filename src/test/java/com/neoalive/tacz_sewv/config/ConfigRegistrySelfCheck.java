package com.neoalive.tacz_sewv.config;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Headless registry sanity check. Run via {@code ./gradlew selfCheckConfig}.
 */
public final class ConfigRegistrySelfCheck {

  private static final int MIN_ENTRIES = 250;

  public static void main(String[] args) throws Exception {
    ConfigRegistry.bootstrap();
    int count = ConfigRegistry.entryCount();
    assert count >= MIN_ENTRIES : "ConfigRegistry too small: " + count + " < " + MIN_ENTRIES;

    int idx = 0;
    for (ConfigEntry e : ConfigRegistry.entries()) {
      assert e.index == idx : "Index gap at " + e.key + ": expected " + idx + " got " + e.index;
      assert ConfigRegistry.byKey(e.key) == e;
      assert ConfigRegistry.byIndex(e.index) == e;
      if (e.type != ConfigValueType.SHORTCUT && e.type != ConfigValueType.GAMERULE_BOOL) {
        assert e.isWritable() : "Non-writable entry: " + e.key;
      }
      idx++;
    }

    assert !ConfigRegistry.categoriesForScope(ConfigScope.CLIENT).isEmpty();
    assert !ConfigRegistry.categoriesForScope(ConfigScope.SERVER).isEmpty();

    keyMigration();
    settingsProfile();
    packFileTransaction();

    System.out.println("ConfigRegistrySelfCheck OK — " + count + " entries");
  }

  /**
   * ConfigKeyMigration: every rename lands on a key the spec really has (a typo would migrate a
   * value into a key Forge then deletes), the old key does not, and an old value moves while a
   * value already under the new key is never overwritten.
   */
  private static void keyMigration() {
    var spec = SewvConfig.SPEC.getSpec();
    for (var e : ConfigKeyMigration.renames().entrySet()) {
      assert spec.contains(e.getValue()) : "rename target missing from spec: " + e.getValue();
      assert !spec.contains(e.getKey()) : "renamed-away key still in spec: " + e.getKey();
    }
    var cfg = com.electronwill.nightconfig.core.CommentedConfig.inMemory();
    cfg.set("events.tankSpawnChanceRu", 0.5);
    cfg.set("events.tankSpawnChanceUs", 0.25);
    cfg.set("events.groundSpawnChanceUs", 0.75); // already migrated by hand: must win
    int moved = ConfigKeyMigration.apply(cfg);
    assert moved == 1 : "expected one move, got " + moved;
    assert ((Number) cfg.get("events.groundSpawnChanceRu")).doubleValue() == 0.5 : "RU value carried";
    assert ((Number) cfg.get("events.groundSpawnChanceUs")).doubleValue() == 0.75 : "existing new key kept";
    assert !cfg.contains("events.tankSpawnChanceRu") && !cfg.contains("events.tankSpawnChanceUs") : "old keys removed";
  }

  private static void settingsProfile() throws Exception {
    for (ConfigEntry entry : ConfigApplier.writableServerEntries()) {
      assert ConfigRegistry.hasServerBinding(entry) : "Missing runtime binding for " + entry.key;
      assert ConfigValidator.parse(entry, entry.defaultDraftString()) != null : "Invalid default for " + entry.key;
    }
    ConfigEntry spawn = ConfigRegistry.byKey("world_rules.ambient_spawns");
    ConfigEntry chance = ConfigApplier.writableServerEntries().stream()
        .filter(entry -> entry.type == ConfigValueType.DOUBLE).findFirst().orElseThrow();
    ConfigEntry ids = ConfigApplier.writableServerEntries().stream()
        .filter(entry -> entry.type == ConfigValueType.MULTILINE_IDS).findFirst().orElseThrow();
    Object chanceDefault = ConfigValidator.parse(chance, chance.defaultDraftString());
    Map<Integer, Object> defaults = Map.of(spawn.index, false, chance.index, chanceDefault, ids.index, List.of("test:item"));
    Path dir = Files.createTempDirectory("sewv-settings-test");
    Path file = dir.resolve("settings.json");
    try {
      assert ServerSettings.read(file).isEmpty();
      ServerSettings.write(file, defaults);
      assert ServerSettings.read(file).equals(defaults);
      Files.writeString(file, "{\"" + ids.key + "\": []}");
      assert ServerSettings.read(file).equals(Map.of(ids.index, List.of()));
    } finally {
      Files.deleteIfExists(file);
      Files.deleteIfExists(dir);
    }
    assert ServerSettings.resolve(1, 2, 1, false).equals(2);
    assert ServerSettings.resolve(1, 2, 1, true).equals(1);
    assert ServerSettings.resolve(3, 2, 1, false).equals(3);
    assert ServerSettings.resolve(1, null, 1, false).equals(1);
  }

  private static void packFileTransaction() throws Exception {
    Path config = Files.createTempDirectory("sewv-pack-transaction");
    Path candidate = Files.createDirectory(config.resolve("candidate"));
    Path settings = config.resolve(ServerSettings.GLOBAL_FILE);
    Path manifest = config.resolve(PackFiles.MANIFEST);
    try {
      Files.writeString(settings, "old settings");
      Files.writeString(candidate.resolve(ServerSettings.GLOBAL_FILE), "new settings");
      Files.writeString(candidate.resolve(PackFiles.MANIFEST), "new manifest");
      try {
        PackFiles.activate(config, candidate, PackFiles.REQUIRED);
        throw new AssertionError("import with a missing component should fail");
      } catch (java.io.IOException expected) {
        assert Files.readString(settings).equals("old settings");
        assert Files.notExists(manifest);
      }
      Path pools = candidate.resolve(com.neoalive.tacz_sewv.util.GlobalPools.JSON_FILE);
      Files.writeString(pools, "new pools");
      PackFiles.activate(config, candidate, PackFiles.REQUIRED);
      assert Files.readString(settings).equals("new settings");
      assert Files.readString(manifest).equals("new manifest");
      Path journal = Files.createDirectory(config.resolve(".sewv-import-transaction"));
      Files.writeString(journal.resolve(ServerSettings.GLOBAL_FILE), "before interruption");
      PackFiles.restore(config);
      assert Files.readString(settings).equals("before interruption");
      assert Files.notExists(manifest);
      assert Files.notExists(config.resolve(com.neoalive.tacz_sewv.util.GlobalPools.JSON_FILE));
      assert Files.notExists(journal);
    } finally {
      try (var tree = Files.walk(config)) {
        for (Path path : tree.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(path);
      }
    }
  }

  private ConfigRegistrySelfCheck() {}
}
