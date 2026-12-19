package com.neoalive.tacz_sewv.network;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.client.editor.PoolEditorClient;
import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;
import com.neoalive.tacz_sewv.util.WorldVehiclePools.Category;

/** Server → client: open the pool editor with the current world snapshot + vehicle catalog. */
public class PacketOpenPoolEditor {

    private final boolean global;
    private final long revision;
    private final Map<TankFaction, Map<Category, List<String>>> locked;
    private final Map<TankFaction, Map<Category, List<String>>> pools;
    private final Map<TankFaction, Map<Category, List<String>>> defaults;
    private final List<String> catalog;
    /** Vehicle id to {@code VehicleTags} mask, from the server's index. An id missing here is unindexed. */
    private final Map<String, Integer> tags;
    /** The world's role overrides, id to {add, remove}. */
    private final Map<String, int[]> roles;
    private final Map<String, int[]> lockedRoles;
    private final Map<String, Map<TankFaction, Map<Category, List<String>>>> presets;

    public PacketOpenPoolEditor(boolean global, long revision, Map<TankFaction, Map<Category, List<String>>> locked,
                                Map<TankFaction, Map<Category, List<String>>> pools,
                                Map<TankFaction, Map<Category, List<String>>> defaults,
                                List<String> catalog, Map<String, Integer> tags, Map<String, int[]> roles, Map<String, int[]> lockedRoles,
                                Map<String, Map<TankFaction, Map<Category, List<String>>>> presets) {
        this.global = global;
        this.revision = revision;
        this.locked = locked;
        this.pools = pools;
        this.defaults = defaults;
        this.catalog = catalog;
        this.tags = tags;
        this.roles = roles;
        this.lockedRoles = lockedRoles;
        this.presets = presets;
    }

    public PacketOpenPoolEditor(FriendlyByteBuf buf) {
        this.global = buf.readBoolean();
        this.revision = buf.readVarLong();
        this.locked = readPools(buf);
        this.pools = readPools(buf);
        this.defaults = readPools(buf);
        this.catalog = readCatalogList(buf);
        this.tags = readTags(buf);
        this.roles = readRoles(buf);
        this.lockedRoles = readRoles(buf);
        int count = buf.readVarInt();
        if (count < 0 || count > 32) throw new IllegalArgumentException("Invalid preset count");
        this.presets = new java.util.TreeMap<>();
        for (int i = 0; i < count; i++) this.presets.put(buf.readUtf(MAX_STRING_LEN), readPools(buf));
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeBoolean(this.global);
        buf.writeVarLong(this.revision);
        writePools(buf, this.locked);
        writePools(buf, this.pools);
        writePools(buf, this.defaults);
        writeCatalogList(buf, this.catalog);
        writeTags(buf, this.tags);
        writeRoles(buf, this.roles);
        writeRoles(buf, this.lockedRoles);
        buf.writeVarInt(this.presets.size());
        this.presets.forEach((key, preset) -> {
            buf.writeUtf(key, MAX_STRING_LEN);
            writePools(buf, preset);
        });
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> PoolEditorClient.openScreen(this.global, this.revision, this.locked, this.pools, this.defaults, this.catalog, this.tags, this.roles, this.lockedRoles, this.presets)));
        ctx.get().setPacketHandled(true);
    }

    static void writeRoles(FriendlyByteBuf buf, Map<String, int[]> roles) {
        int n = Math.min(roles.size(), MAX_STRING_LIST);
        buf.writeVarInt(n);
        int written = 0;
        for (Map.Entry<String, int[]> e : roles.entrySet()) {
            if (written++ >= n) break;
            buf.writeUtf(e.getKey(), MAX_STRING_LEN);
            buf.writeVarInt(e.getValue()[0]);
            buf.writeVarInt(e.getValue()[1]);
        }
    }

    static Map<String, int[]> readRoles(FriendlyByteBuf buf) {
        int n = buf.readVarInt();
        if (n < 0 || n > MAX_STRING_LIST) throw new IllegalArgumentException("role map size out of range: " + n);
        Map<String, int[]> out = new java.util.TreeMap<>();
        for (int i = 0; i < n; i++) out.put(buf.readUtf(MAX_STRING_LEN), new int[] {buf.readVarInt(), buf.readVarInt()});
        return out;
    }

    private static void writeTags(FriendlyByteBuf buf, Map<String, Integer> tags) {
        int n = Math.min(tags.size(), MAX_CATALOG_HARD);
        buf.writeVarInt(n);
        int written = 0;
        for (Map.Entry<String, Integer> e : tags.entrySet()) {
            if (written++ >= n) break;
            buf.writeUtf(e.getKey(), MAX_STRING_LEN);
            buf.writeVarInt(e.getValue());
        }
    }

    private static Map<String, Integer> readTags(FriendlyByteBuf buf) {
        int n = buf.readVarInt();
        if (n < 0 || n > MAX_CATALOG_HARD) {
            throw new IllegalArgumentException("tag map size out of range: " + n);
        }
        Map<String, Integer> out = new HashMap<>(n * 2);
        for (int i = 0; i < n; i++) out.put(buf.readUtf(MAX_STRING_LEN), buf.readVarInt());
        return out;
    }

    private static Map<TankFaction, Map<Category, List<String>>> readPools(FriendlyByteBuf buf) {
        Map<TankFaction, Map<Category, List<String>>> map = new EnumMap<>(TankFaction.class);
        for (TankFaction faction : TankFaction.values()) {
            Map<Category, List<String>> byCat = new EnumMap<>(Category.class);
            for (Category cat : Category.values()) {
                byCat.put(cat, readStringList(buf));
            }
            map.put(faction, byCat);
        }
        return map;
    }

    private static void writePools(FriendlyByteBuf buf, Map<TankFaction, Map<Category, List<String>>> map) {
        for (TankFaction faction : TankFaction.values()) {
            for (Category cat : Category.values()) {
                writeStringList(buf, map.getOrDefault(faction, Map.of()).get(cat));
            }
        }
    }

    /**
     * Cap for pool/cue/armor-<em>selection</em> string lists (authoritative edits).
     * Add-catalogs use {@link #writeCatalogList}/{@link #readCatalogList} instead.
     */
    static final int MAX_STRING_LIST = 512;
    static final int MAX_STRING_LEN = 256;
    /** Absolute read ceiling for add-catalogs (DoS guard). Write uses {@link SewvConfig#EDITOR_CATALOG_MAX}. */
    static final int MAX_CATALOG_HARD = 32768;

    static List<String> readStringList(FriendlyByteBuf buf) {
        int n = buf.readVarInt();
        if (n < 0 || n > MAX_STRING_LIST) {
            throw new IllegalArgumentException("string list size out of range: " + n);
        }
        List<String> list = new ArrayList<>(n);
        for (int i = 0; i < n; i++) list.add(buf.readUtf(MAX_STRING_LEN));
        return list;
    }

    static void writeStringList(FriendlyByteBuf buf, List<String> list) {
        if (list == null) list = List.of();
        buf.writeVarInt(list.size());
        for (String s : list) buf.writeUtf(s, MAX_STRING_LEN);
    }

    /** How many catalog ids the server will send this open (config, clamped to the hard read max). */
    static int catalogCap() {
        try {
            int configured = SewvConfig.EDITOR_CATALOG_MAX.get();
            if (configured < 64) return 64;
            return Math.min(configured, MAX_CATALOG_HARD);
        } catch (Throwable t) {
            // Config not baked yet (shouldn't happen on a live open) — safe default.
            return 16384;
        }
    }

    /**
     * Add-catalog write: keep the first {@link #catalogCap()} entries, drop the rest.
     * Never throws for size — a huge pack must still open the editor.
     */
    static void writeCatalogList(FriendlyByteBuf buf, List<String> list) {
        if (list == null) list = List.of();
        int cap = catalogCap();
        int n = Math.min(list.size(), cap);
        if (list.size() > n) {
            TaczSewv.LOGGER.warn(
                    "[sewv] Truncating editor catalog from {} to {} ids (editorCatalogMax); raise the config if autofill is missing entries",
                    list.size(), n);
        }
        buf.writeVarInt(n);
        for (int i = 0; i < n; i++) buf.writeUtf(list.get(i), MAX_STRING_LEN);
    }

    static List<String> readCatalogList(FriendlyByteBuf buf) {
        int n = buf.readVarInt();
        if (n < 0 || n > MAX_CATALOG_HARD) {
            throw new IllegalArgumentException("catalog list size out of range: " + n);
        }
        List<String> list = new ArrayList<>(n);
        for (int i = 0; i < n; i++) list.add(buf.readUtf(MAX_STRING_LEN));
        return list;
    }
}
