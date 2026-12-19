package com.neoalive.tacz_sewv.util;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;

import com.neoalive.tacz_sewv.loadout.LoadoutLayer;
import com.neoalive.tacz_sewv.loadout.LoadoutMerge;
import com.neoalive.tacz_sewv.loadout.LoadoutRow;
import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;
import com.neoalive.tacz_sewv.util.WorldVehicleClasses.CueKind;
import com.neoalive.tacz_sewv.util.WorldVehiclePools.Category;

public final class GlobalPoolsSelfCheck {

    private static final TankFaction RU = TankFaction.RU;
    private static final String SHARED = "test:shared";
    private static final String FIRST = "test:first";
    private static final String SECOND = "test:second";

    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("sewv-global-pools-test");
        Path file = dir.resolve("pools.json");
        Path legacy = dir.resolve("pools.nbt");
        try {
            exerciseStorage(file, legacy);
            exerciseMigration(file, legacy);
            exerciseReload(file, legacy);
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(legacy);
            Files.deleteIfExists(dir);
        }
        System.out.println("GlobalPoolsSelfCheck OK");
    }

    private static void exerciseStorage(Path file, Path legacy) throws Exception {
        GlobalPools.Data shared = GlobalPools.open(file, legacy);
        assert Files.isRegularFile(file);
        String folder = LoadoutLayer.folderOf(RU);
        assert shared.vehicles().list(RU, Category.GROUND).equals(WorldVehiclePools.builtInDefaults(RU, Category.GROUND));
        assert shared.misc().listCues(CueKind.IFV).equals(WorldVehicleClasses.builtInCues(CueKind.IFV));
        assert shared.misc().listArmor(RU).equals(WorldVehicleClasses.builtInArmor(RU));
        assert new WorldVehiclePools().list(RU, Category.GROUND).isEmpty();
        assert new WorldVehicleClasses().listCues(CueKind.IFV).isEmpty();
        assert new WorldVehicleClasses().listArmor(RU).isEmpty();
        assert new LoadoutLayer().faction(folder).rows.isEmpty();
        assert !shared.weapons().faction(folder).managed;

        shared.vehicles().set(RU, Category.GROUND, List.of(SHARED));
        shared.misc().setCues(CueKind.IFV, List.of("Shared"));
        shared.misc().setArmor(RU, List.of(SHARED));
        shared.weapons().set(folder, loadouts(row("patrol", SHARED)));
        GlobalPools.write(file, shared);

        GlobalPools.Data reopened = GlobalPools.read(file);
        List<String> globalVehicles = reopened.vehicles().list(RU, Category.GROUND);
        assert globalVehicles.equals(List.of(SHARED));
        assert reopened.vehicles().locksRoles(SHARED);
        assert reopened.misc().listArmor(RU).equals(List.of(SHARED));
        assert PoolEntries.combine(reopened.misc().listCues(CueKind.IFV), List.of("shared", "local"))
                .equals(List.of("Shared", "local"));

        WorldVehiclePools first = WorldVehiclePools.load(new CompoundTag());
        WorldVehiclePools second = WorldVehiclePools.load(new CompoundTag());
        first.set(RU, Category.GROUND, List.of(SHARED, FIRST));
        second.set(RU, Category.GROUND, List.of(SECOND));
        assert PoolEntries.combine(globalVehicles, first.list(RU, Category.GROUND)).equals(List.of(SHARED, FIRST));
        assert PoolEntries.combine(globalVehicles, second.list(RU, Category.GROUND)).equals(List.of(SHARED, SECOND));
        first.set(RU, Category.GROUND, PoolEntries.saveLocal(globalVehicles, first.list(RU, Category.GROUND), List.of()));
        assert first.list(RU, Category.GROUND).equals(List.of(SHARED));
        assert PoolEntries.saveLocal(globalVehicles, second.list(RU, Category.GROUND), List.of(SHARED)).isEmpty();

        LoadoutMerge.Faction local = loadouts(row("patrol", FIRST), row("support", SECOND));
        local.replace = true;
        local.hidden.add(LoadoutMerge.hideKey("test:ru_units/base", "default"));
        LoadoutMerge.Faction effective = LoadoutMerge.combineScopes(reopened.weapons().faction(folder), local);
        assert effective.replace && effective.hidden.equals(local.hidden);
        assert effective.rows.stream().map(row -> row.gunId).toList().equals(List.of(SHARED, SECOND));

        reopened.vehicles().set(RU, Category.GROUND, List.of());
        reopened.misc().setCues(CueKind.IFV, List.of());
        reopened.weapons().clear();
        GlobalPools.write(file, reopened);
        GlobalPools.Data cleared = GlobalPools.read(file);
        assert cleared.vehicles().list(RU, Category.GROUND).isEmpty();
        assert cleared.misc().listCues(CueKind.IFV).isEmpty();
        assert cleared.weapons().faction(folder).rows.isEmpty();
        assert PoolEntries.combine(cleared.vehicles().list(RU, Category.GROUND), first.list(RU, Category.GROUND))
                .equals(List.of(SHARED));
        assert LoadoutMerge.combineScopes(cleared.weapons().faction(folder), local).rows.get(0).gunId.equals(FIRST);
        assert second.list(RU, Category.GROUND).equals(List.of(SECOND));

        cleared.resetToDefaults();
        GlobalPools.write(file, cleared);
        GlobalPools.Data reset = GlobalPools.read(file);
        assert reset.vehicles().list(RU, Category.GROUND).equals(WorldVehiclePools.builtInDefaults(RU, Category.GROUND));
        assert reset.misc().listCues(CueKind.IFV).equals(WorldVehicleClasses.builtInCues(CueKind.IFV));
        assert reset.weapons().faction(folder).rows.isEmpty();
        assert WorldVehiclePools.load(second.save(new CompoundTag())).list(RU, Category.GROUND).equals(List.of(SECOND));
    }

    private static void exerciseMigration(Path file, Path legacy) throws Exception {
        Files.delete(file);
        GlobalPools.Data old = GlobalPools.Data.initialDefaults();
        old.vehicles().set(RU, Category.GROUND, List.of(SHARED));
        old.vehicles().set(RU, Category.ROTOR, List.of());
        old.vehicles().setRoleOverrides(Map.of(SHARED,
                new int[] {VehicleTags.Tag.IFV.bit(), VehicleTags.Tag.CARRIER.bit()}));
        old.misc().setCues(CueKind.IFV, List.of("Shared"));
        String folder = LoadoutLayer.folderOf(RU);
        old.weapons().set(folder, loadouts(row("patrol", FIRST)));

        CompoundTag tag = new CompoundTag();
        tag.put("vehicles", old.vehicles().save(new CompoundTag()));
        tag.put("misc", old.misc().save(new CompoundTag()));
        tag.put("weapons", old.weapons().save(new CompoundTag()));
        NbtIo.writeCompressed(tag, legacy.toFile());

        GlobalPools.open(file, legacy);
        assert Files.isRegularFile(legacy);
        GlobalPools.Data migrated = GlobalPools.read(file);
        assert migrated.vehicles().list(RU, Category.GROUND).equals(List.of(SHARED));
        assert migrated.vehicles().list(RU, Category.ROTOR).isEmpty();
        assert migrated.misc().listCues(CueKind.IFV).equals(List.of("Shared"));
        assert migrated.weapons().faction(folder).rows.get(0).gunId.equals(FIRST);
        assert migrated.vehicles().applyRoleOverride(SHARED, VehicleTags.Tag.CARRIER.bit()) == VehicleTags.Tag.IFV.bit();
        assert Files.readString(file).contains("\"ifv\"");

        Files.writeString(file, """
                {
                  "vehicles": {
                    "ru": {
                      "ground": ["test:second"],
                      "rotor": []
                    }
                  }
                }
                """);
        GlobalPools.Data manual = GlobalPools.open(file, legacy);
        assert manual.vehicles().list(RU, Category.GROUND).equals(List.of(SECOND));
        assert manual.vehicles().list(RU, Category.ROTOR).isEmpty();
        assert manual.vehicles().list(RU, Category.PLANE).equals(WorldVehiclePools.builtInDefaults(RU, Category.PLANE));
        assert manual.misc().listCues(CueKind.IFV).equals(WorldVehicleClasses.builtInCues(CueKind.IFV));
        assert manual.weapons().faction(folder).rows.isEmpty();
    }

    private static void exerciseReload(Path file, Path legacy) throws Exception {
        assert GlobalPools.reload(file, legacy);
        GlobalPools.Data previous = GlobalPools.get();
        Files.writeString(file, "{ invalid");
        assert !GlobalPools.reload(file, legacy);
        assert GlobalPools.get() == previous;
        Files.writeString(file, """
                {"vehicles": {"ru": {"ground": ["test:shared"], "rotor": []}}}
                """);
        assert GlobalPools.reload(file, legacy);
        assert GlobalPools.get().vehicles().list(RU, Category.GROUND).equals(List.of(SHARED));
        assert !GlobalPools.reload(file, legacy);
        Path export = file.resolveSibling("export.json");
        try {
            GlobalPools.exportGlobal(export);
            assert Files.readString(export).contains("\"rotor\": []");
            assert !Files.readString(export).contains("\"plane\"");
            assert GlobalPools.read(export).vehicles().list(RU, Category.ROTOR).isEmpty();
        } finally {
            Files.deleteIfExists(export);
        }
    }

    private static LoadoutMerge.Faction loadouts(LoadoutRow... rows) {
        LoadoutMerge.Faction result = new LoadoutMerge.Faction();
        result.managed = true;
        result.rows.addAll(List.of(rows));
        return result;
    }

    private static LoadoutRow row(String name, String gunId) {
        LoadoutRow row = new LoadoutRow();
        row.name = name;
        row.gunId = gunId;
        return row;
    }
}
