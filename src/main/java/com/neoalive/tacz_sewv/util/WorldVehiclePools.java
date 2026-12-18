package com.neoalive.tacz_sewv.util;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraftforge.fml.loading.FMLPaths;

import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;

/**
 * Per-world vehicle spawn pool additions. New worlds start with an empty Local layer;
 * edited in-game via the pool clipboard / {@code /sewv pool}. COMMON toml is never written.
 */
public class WorldVehiclePools extends SavedData {

    private static final String DATA_NAME = "tacz_sewv_vehicle_pools";
    private static final String LEGACY_COMMON_CONFIG = "tacz_sewv-common.toml";

    private static final List<String> DEFAULT_RU_GROUND = List.of(
            "superbwarfare:t_90a", "superbwarfare:bmp_2");
    private static final List<String> DEFAULT_US_GROUND = List.of(
            "superbwarfare:m_1a_2", "superbwarfare:bradley");
    private static final List<String> DEFAULT_PMC_GROUND = List.of(
            "superbwarfare:t_90a");
    private static final List<String> DEFAULT_RU_ROTOR = List.of("superbwarfare:mi_28");
    private static final List<String> DEFAULT_US_ROTOR = List.of("superbwarfare:ah_6");
    private static final List<String> DEFAULT_PMC_ROTOR = List.of("superbwarfare:ah_6");
    private static final List<String> DEFAULT_SURFACE = List.of("superbwarfare:speedboat");
    private static final List<String> DEFAULT_RU_PLANES = List.of("superbwarfare:kv_16");
    private static final List<String> DEFAULT_US_PLANES = List.of("superbwarfare:a_10a");
    private static final List<String> DEFAULT_PMC_PLANES = List.of("superbwarfare:a_10a");
    /** Fixed AT launchers; kornet/ags resolve only when VVP is loaded. */
    private static final List<String> DEFAULT_TOW = List.of(
            "superbwarfare:tow", "vvp:kornet", "vvp:ags_30");
    /** Indirect-fire emplacements (tube mortar and MLRS). */
    private static final List<String> DEFAULT_MORTAR = List.of(
            "superbwarfare:mortar", "superbwarfare:type_63");
    /** Hand grenades for on-foot AI throws (item ids, not entity types). */
    private static final List<String> DEFAULT_GRENADES = List.of(
            "superbwarfare:hand_grenade",
            "superbwarfare:rgo_grenade",
            "superbwarfare:m18_smoke_grenade");
    /** Mines combat engineers lay (item ids; how each is placed comes from the mine kinds datapack). */
    private static final List<String> DEFAULT_MINES = List.of(
            "superbwarfare:tm_62",
            "superbwarfare:blu_43_mine",
            "superbwarfare:claymore_mine",
            "superbwarfare:edd");

    private static Map<TankFaction, Map<Category, List<String>>> legacyPools;
    private static boolean legacyPoolsLoaded;

    /**
     * Pool classes. GROUND = wheeled/tracked hulls, SURFACE = boats, ROTOR = helicopters, PLANE =
     * fixed wing. A fixed mount still spawns from GROUND, but the editor points it at TOW
     * ({@link VehicleTags}). Any of GROUND / SURFACE / ROTOR may also hold
     * Limitless Vehicles data ids when that mod is loaded — {@code TankSpawner.spawnFromPool} routes
     * them. Order is the wire order of the pool-editor packets: append, never reorder.
     */
    public enum Category {
        GROUND, SURFACE, PLANE, ROTOR, TOW, MORTAR, GRENADE, MINE;

        /** Pools that hold item ids rather than entity types. */
        public boolean isItemPool() {
            return this == GRENADE || this == MINE;
        }

        /** The NBT/lang key this category was saved under before the ship→surface / heli→rotor rename. */
        @javax.annotation.Nullable
        String legacyKey() {
            return switch (this) {
                case SURFACE -> "ship";
                case ROTOR -> "heli";
                default -> null;
            };
        }
    }

    private final Map<TankFaction, Map<Category, List<String>>> pools = new EnumMap<>(TankFaction.class);
    /** Per-world role corrections by id, {add, remove} masks over {@link VehicleTags#roleBits}. */
    private final Map<String, int[]> roleOverrides = new java.util.TreeMap<>();
    private static final String ROLE_OVERRIDES = "role_overrides";

    public static WorldVehiclePools load(CompoundTag nbt) {
        return load(nbt, true);
    }

    static WorldVehiclePools load(CompoundTag nbt, boolean local) {
        WorldVehiclePools data = new WorldVehiclePools();
        for (TankFaction faction : TankFaction.values()) {
            Map<Category, List<String>> byCat = new EnumMap<>(Category.class);
            boolean rotorFromNbt = nbt.contains(key(faction, Category.ROTOR), Tag.TAG_LIST)
                    || nbt.contains(legacyKey(faction, Category.ROTOR), Tag.TAG_LIST);
            for (Category cat : Category.values()) {
                // Worlds saved before the rename hold ru_ship / ru_heli; read them under the new name.
                String key = key(faction, cat);
                if (!nbt.contains(key, Tag.TAG_LIST) && cat.legacyKey() != null) key = legacyKey(faction, cat);
                List<String> list = new ArrayList<>();
                if (nbt.contains(key, Tag.TAG_LIST)) {
                    ListTag tags = nbt.getList(key, Tag.TAG_STRING);
                    for (int i = 0; i < tags.size(); i++) {
                        list.add(tags.getString(i));
                    }
                }
                byCat.put(cat, list);
            }
            if (local && !rotorFromNbt) {
                migrateHelisFromGround(byCat);
            }
            data.pools.put(faction, byCat);
        }
        CompoundTag roles = nbt.getCompound(ROLE_OVERRIDES);
        for (String id : roles.getAllKeys()) {
            int[] o = roles.getIntArray(id);
            if (o.length == 2) data.roleOverrides.put(id, o);
        }
        data.setDirty(); // persist ROTOR / SURFACE keys and migrations even if nothing else changed
        return data;
    }

    /** Move heli-looking ids out of GROUND into ROTOR (once, when no rotor/heli NBT existed). */
    private static void migrateHelisFromGround(Map<Category, List<String>> byCat) {
        List<String> ground = byCat.get(Category.GROUND);
        List<String> heli = byCat.computeIfAbsent(Category.ROTOR, c -> new ArrayList<>());
        if (ground == null) return;
        Iterator<String> it = ground.iterator();
        while (it.hasNext()) {
            String id = it.next();
            if (!looksLikeHeli(id)) continue;
            it.remove();
            if (!heli.contains(id)) heli.add(id);
        }
        if (heli.isEmpty()) {
            // Still empty after strip — keep built-in heli defaults already seeded.
        }
    }

    static boolean looksLikeHeli(String id) {
        String lower = id.toLowerCase(Locale.ROOT);
        return lower.contains("mi_28") || lower.contains("ah_6") || lower.contains("heli")
                || lower.contains("apache") || lower.contains("ka_52") || lower.contains("ka52")
                || lower.contains("mi_24") || lower.contains("mi_8") || lower.contains("uh_")
                || lower.contains("huey") || lower.contains("v-22") || lower.contains("nh_90")
                || lower.contains("littlebird") || lower.contains("ah-64");
    }

    @Override
    public CompoundTag save(CompoundTag nbt) {
        for (TankFaction faction : TankFaction.values()) {
            for (Category cat : Category.values()) {
                ListTag tags = new ListTag();
                for (String id : list(faction, cat)) {
                    tags.add(StringTag.valueOf(id));
                }
                nbt.put(key(faction, cat), tags);
            }
        }
        CompoundTag roles = new CompoundTag();
        this.roleOverrides.forEach((id, o) -> roles.putIntArray(id, o));
        nbt.put(ROLE_OVERRIDES, roles);
        return nbt;
    }

    public static WorldVehiclePools get(Level level) {
        if (level instanceof ServerLevel serverLevel) {
            ServerLevel overworld = serverLevel.getServer().getLevel(Level.OVERWORLD);
            if (overworld != null) {
                return overworld.getDataStorage().computeIfAbsent(
                        WorldVehiclePools::load,
                        WorldVehiclePools::new,
                        DATA_NAME
                );
            }
        }
        // Client / missing overworld: ephemeral defaults, never persisted.
        return new WorldVehiclePools();
    }

    /** Every role override, id to {add, remove}. A copy. */
    public Map<String, int[]> roleOverrides() {
        Map<String, int[]> out = new java.util.TreeMap<>();
        this.roleOverrides.forEach((id, o) -> out.put(id, o.clone()));
        return out;
    }

    /** Replace the role overrides; entries that change nothing are dropped. */
    public void setRoleOverrides(Map<String, int[]> overrides) {
        this.roleOverrides.clear();
        int roles = VehicleTags.roleBits();
        overrides.forEach((id, o) -> {
            if (o == null || o.length != 2) return;
            int add = o[0] & roles;
            int remove = o[1] & roles & ~add;
            if (add != 0 || remove != 0) this.roleOverrides.put(id, new int[] {add, remove});
        });
        setDirty();
    }

    public boolean locksRoles(String id) {
        if (this.roleOverrides.containsKey(id)) return true;
        for (Map<Category, List<String>> byCategory : this.pools.values()) {
            for (Map.Entry<Category, List<String>> entry : byCategory.entrySet()) {
                if (!entry.getKey().isItemPool() && entry.getValue().contains(id)) return true;
            }
        }
        return false;
    }

    /** {@code mask} with this world's role override for {@code id}, if any. */
    public int applyRoleOverride(String id, int mask) {
        int[] o = this.roleOverrides.get(id);
        return o == null ? mask : VehicleTags.withOverride(mask, o[0], o[1]);
    }

    public List<String> list(TankFaction faction, Category category) {
        return pools.computeIfAbsent(faction, f -> new EnumMap<>(Category.class))
                .computeIfAbsent(category, c -> new ArrayList<>());
    }

    public List<String> effectiveList(TankFaction faction, Category category) {
        return PoolEntries.combine(GlobalPools.get().vehicles().list(faction, category), list(faction, category));
    }

    public void set(TankFaction faction, Category category, List<String> ids) {
        List<String> copy = new ArrayList<>(ids);
        pools.computeIfAbsent(faction, f -> new EnumMap<>(Category.class)).put(category, copy);
        setDirty();
    }

    public boolean add(TankFaction faction, Category category, String id) {
        List<String> list = list(faction, category);
        if (list.contains(id)) return false;
        list.add(id);
        setDirty();
        return true;
    }

    public boolean remove(TankFaction faction, Category category, String id) {
        List<String> list = list(faction, category);
        if (!list.remove(id)) return false;
        setDirty();
        return true;
    }

    void clear() {
        pools.clear();
        roleOverrides.clear();
        setDirty();
    }

    static WorldVehiclePools initialGlobalDefaults() {
        WorldVehiclePools data = new WorldVehiclePools();
        data.seedInitialDefaults();
        return data;
    }

    public void resetToDefaults() {
        seedBuiltInDefaults();
        setDirty();
    }

    public void resetToDefaults(TankFaction faction, Category category) {
        pools.computeIfAbsent(faction, f -> new EnumMap<>(Category.class))
                .put(category, new ArrayList<>(builtInDefaults(faction, category)));
        setDirty();
    }

    private void seedBuiltInDefaults() {
        pools.clear();
        for (TankFaction faction : TankFaction.values()) {
            Map<Category, List<String>> byCat = new EnumMap<>(Category.class);
            for (Category cat : Category.values()) {
                byCat.put(cat, new ArrayList<>(builtInDefaults(faction, cat)));
            }
            pools.put(faction, byCat);
        }
    }

    private void seedInitialDefaults() {
        pools.clear();
        for (TankFaction faction : TankFaction.values()) {
            Map<Category, List<String>> byCat = new EnumMap<>(Category.class);
            for (Category cat : Category.values()) {
                byCat.put(cat, new ArrayList<>(initialDefaults(faction, cat)));
            }
            // Legacy GROUND may still list helis — peel them into ROTOR.
            migrateHelisFromGround(byCat);
            pools.put(faction, byCat);
        }
    }

    private static String key(TankFaction faction, Category category) {
        return faction.name().toLowerCase() + "_" + category.name().toLowerCase();
    }

    private static String legacyKey(TankFaction faction, Category category) {
        return faction.name().toLowerCase() + "_" + category.legacyKey();
    }

    public static List<String> builtInDefaults(TankFaction faction, Category category) {
        return switch (category) {
            case GROUND -> switch (faction) {
                case RU -> DEFAULT_RU_GROUND;
                case US -> DEFAULT_US_GROUND;
                case PMC -> DEFAULT_PMC_GROUND;
            };
            case ROTOR -> switch (faction) {
                case RU -> DEFAULT_RU_ROTOR;
                case US -> DEFAULT_US_ROTOR;
                case PMC -> DEFAULT_PMC_ROTOR;
            };
            case SURFACE -> switch (faction) {
                case RU, US, PMC -> DEFAULT_SURFACE;
            };
            case PLANE -> switch (faction) {
                case RU -> DEFAULT_RU_PLANES;
                case US -> DEFAULT_US_PLANES;
                case PMC -> DEFAULT_PMC_PLANES;
            };
            case TOW -> DEFAULT_TOW;
            case MORTAR -> DEFAULT_MORTAR;
            case GRENADE -> DEFAULT_GRENADES;
            case MINE -> DEFAULT_MINES;
        };
    }

    private static List<String> initialDefaults(TankFaction faction, Category category) {
        List<String> legacy = legacyDefaults(faction, category);
        return legacy != null ? legacy : builtInDefaults(faction, category);
    }

    private static List<String> legacyDefaults(TankFaction faction, Category category) {
        loadLegacyPoolsOnce();
        if (legacyPools == null) return null;
        Map<Category, List<String>> byCategory = legacyPools.get(faction);
        if (byCategory == null) return null;
        List<String> ids = byCategory.get(category);
        return ids == null || ids.isEmpty() ? null : ids;
    }

    private static void loadLegacyPoolsOnce() {
        if (legacyPoolsLoaded) return;
        legacyPoolsLoaded = true;
        java.nio.file.Path path;
        try {
            path = FMLPaths.CONFIGDIR.get().resolve(LEGACY_COMMON_CONFIG);
        } catch (Throwable notUnderFml) {
            return; // headless (self-checks): there is no config dir to seed from
        }
        if (!java.nio.file.Files.isRegularFile(path)) return;

        try (CommentedFileConfig config = CommentedFileConfig.builder(path).sync().build()) {
            config.load();
            Map<TankFaction, Map<Category, List<String>>> loaded = new EnumMap<>(TankFaction.class);
            loadLegacy(loaded, TankFaction.RU, Category.GROUND, config, "vehicle_pools.ruVehiclePool");
            loadLegacy(loaded, TankFaction.US, Category.GROUND, config, "vehicle_pools.usVehiclePool");
            loadLegacy(loaded, TankFaction.PMC, Category.GROUND, config, "vehicle_pools.pmcVehiclePool");
            loadLegacy(loaded, TankFaction.RU, Category.SURFACE, config, "vehicle_pools.ruShipPool");
            loadLegacy(loaded, TankFaction.US, Category.SURFACE, config, "vehicle_pools.usShipPool");
            loadLegacy(loaded, TankFaction.PMC, Category.SURFACE, config, "vehicle_pools.pmcShipPool");
            loadLegacy(loaded, TankFaction.RU, Category.PLANE, config, "vehicle_pools.ruPlanePool");
            loadLegacy(loaded, TankFaction.US, Category.PLANE, config, "vehicle_pools.usPlanePool");
            loadLegacy(loaded, TankFaction.PMC, Category.PLANE, config, "vehicle_pools.pmcPlanePool");
            loadLegacy(loaded, TankFaction.RU, Category.ROTOR, config, "vehicle_pools.ruHeliPool");
            loadLegacy(loaded, TankFaction.US, Category.ROTOR, config, "vehicle_pools.usHeliPool");
            loadLegacy(loaded, TankFaction.PMC, Category.ROTOR, config, "vehicle_pools.pmcHeliPool");
            legacyPools = loaded.isEmpty() ? null : loaded;
        } catch (RuntimeException ignored) {
            legacyPools = null;
        }
    }

    @SuppressWarnings("unchecked")
    private static void loadLegacy(Map<TankFaction, Map<Category, List<String>>> loaded, TankFaction faction,
                                   Category category, CommentedFileConfig config, String key) {
        Object raw = config.get(key);
        if (!(raw instanceof List<?> list)) return;
        List<String> ids = new ArrayList<>();
        for (Object entry : list) {
            if (entry instanceof String id && !id.isBlank()) {
                ids.add(id);
            }
        }
        if (ids.isEmpty()) return;
        loaded.computeIfAbsent(faction, f -> new EnumMap<>(Category.class)).put(category, ids);
    }
}
