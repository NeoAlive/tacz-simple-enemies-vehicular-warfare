package com.neoalive.tacz_sewv.client.gui;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.data.vehicle.subdata.EngineType;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraftforge.registries.ForgeRegistries;

import com.neoalive.tacz_sewv.client.editor.GrenadePoolCatalog;
import com.neoalive.tacz_sewv.client.editor.IdSearch;
import com.neoalive.tacz_sewv.client.editor.PoolPresetApply;
import com.neoalive.tacz_sewv.client.editor.PoolPresetApply.Mode;
import com.neoalive.tacz_sewv.client.editor.VehiclePoolCatalog;
import com.neoalive.tacz_sewv.compat.lv.LvCompat;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketUpdateVehiclePools;
import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;
import com.neoalive.tacz_sewv.util.PoolEntries;
import com.neoalive.tacz_sewv.util.VehicleClassify;
import com.neoalive.tacz_sewv.util.VehiclePackIndex;
import com.neoalive.tacz_sewv.util.VehiclePackIndex.Assessment;
import com.neoalive.tacz_sewv.util.VehiclePackIndex.Entry;
import com.neoalive.tacz_sewv.util.VehiclePackPresets;
import com.neoalive.tacz_sewv.util.VehiclePackPresets.Pack;
import com.neoalive.tacz_sewv.util.VehiclePoolCatalogSource;
import com.neoalive.tacz_sewv.util.VehicleTags;
import com.neoalive.tacz_sewv.util.WorldVehiclePools;
import com.neoalive.tacz_sewv.util.WorldVehiclePools.Category;

/**
 * Creative admin UI for world vehicle pools ({@code /sewv pool vehicles}), laid out like the loadout
 * manager: a sheet of entries with a status dot, class check and spawn chance, and an autofill
 * candidate list under the add box. A left rail holds the None/Add/Replace preset mode toggle and
 * one button per present vehicle pack ({@link VehiclePackIndex}). Edits a local snapshot; Save
 * pushes {@link PacketUpdateVehiclePools}. Opened only via server {@code PacketOpenPoolEditor}.
 *
 * <p>What the sheet knows that the old plain list did not, all of it read from the spawner's own
 * rules: an id that is not registered is skipped at spawn ({@code TankSpawner.pickVehicleType}
 * filters to registered types first), the pick among the rest is uniform, and a hull whose class
 * does not fit the pool (a helicopter in Ground, say) is flagged with the pools it does fit. The
 * class comes from the server's {@code VehicleIndex}, sent with the open packet; a flag never
 * refuses an entry.
 */
public class PoolEditorScreen extends Screen {

    private static final int PANEL_W_PREF = 560;
    private static final int RAIL_W = 140;
    private static final int RAIL_GAP = 6;
    private static final int CAND_LINES = 3;
    private static final int CAND_H = 10;
    /** Label + add row, candidates, buttons and padding under the sheet. */
    private static final int BELOW_GRID = 10 + 20 + 4 + CAND_LINES * CAND_H + 4 + 20 + 6;

    private static final String[] COLS = {"n", "id", "name", "class", "def"};

    /**
     * How one id reads in the sheet; resolved once per (category, id) and kept for the screen's life.
     * {@code tags} is the server's {@link VehicleTags} mask, 0 when the id was not indexed.
     */
    private record Info(String name, String engine, int state, @Nullable Component note, int tags) {
        Info(String name, String engine, int state, @Nullable Component note) {
            this(name, engine, state, note, 0);
        }
    }

    private final Map<TankFaction, Map<Category, List<String>>> pools;
    private final boolean global;
    private final long revision;
    private final Map<TankFaction, Map<Category, List<String>>> locked;
    private final Map<String, int[]> lockedRoles;
    private final java.util.Set<String> roleLocks = new java.util.HashSet<>();
    private List<String> visiblePool = List.of();
    private final Map<TankFaction, Map<Category, List<String>>> defaults;
    private final List<String> catalog;
    private final Map<String, Integer> tags;
    /** Role overrides being edited, id to {add, remove}; saved with the pools. */
    private final Map<String, int[]> roleOverrides;

    private TankFaction faction = TankFaction.RU;
    private Category category = Category.GROUND;
    private Mode presetMode = Mode.NONE;

    private final TabStrip factionStrip;
    private final TabStrip categoryStrip;
    private final SheetTable table;
    private final HoverTips hoverTips = new HoverTips();
    private final Map<String, Info> infos = new HashMap<>();
    private final Map<String, String> names = new HashMap<>();
    private final Map<String, Map<TankFaction, Map<Category, List<String>>>> presets;
    private Button applyDatapackPreset;
    private String selectedPreset;
    private final List<Button> packButtons = new ArrayList<>();

    private PoolVehicleIdEditBox filterBox;
    private Button modeButton;
    private List<String> activeCatalogList = List.of();
    private List<String> candidates = List.of();
    private int catalogRetryTicks;

    private int left;
    private int mainLeft;
    private int panelW;
    private int mainW;
    private int summaryY;
    private int labelY;
    private int candTop;
    private int liveCount;
    private int badCount;
    private int warnCount;

    private final Screen back = PoolMenuScreen.backFrom(net.minecraft.client.Minecraft.getInstance().screen);

    @Override
    public void onClose() {
        this.minecraft.setScreen(this.back);
    }

    public PoolEditorScreen(boolean global, long revision, Map<TankFaction, Map<Category, List<String>>> locked,
                            Map<TankFaction, Map<Category, List<String>>> pools,
                            Map<TankFaction, Map<Category, List<String>>> defaults,
                            List<String> catalog, Map<String, Integer> tags, Map<String, int[]> roles, Map<String, int[]> lockedRoles,
                                  Map<String, Map<TankFaction, Map<Category, List<String>>>> presets) {
        super(PoolMenuScreen.editorTitle("gui.tacz_sewv.pool.title", global));
        this.pools = deepCopy(pools);
        this.presets = presets;
        this.selectedPreset = presets.keySet().stream().findFirst().orElse("");
        this.global = global;
        this.revision = revision;
        this.locked = locked;
        this.lockedRoles = lockedRoles;
        this.roleLocks.addAll(lockedRoles.keySet());
        locked.values().forEach(categories -> categories.forEach((category, ids) -> {
            if (!category.isItemPool()) this.roleLocks.addAll(ids);
        }));
        this.defaults = deepCopy(defaults);
        this.catalog = List.copyOf(catalog);
        this.tags = Map.copyOf(tags);
        this.roleOverrides = new java.util.TreeMap<>(roles);

        this.factionStrip = new TabStrip(50, i -> {
            this.faction = TankFaction.values()[i];
            switched();
        });
        for (TankFaction f : TankFaction.values()) {
            this.factionStrip.add(Component.literal(f.name()), Component.translatable("gui.tacz_sewv.pool.tip.faction"));
        }
        this.categoryStrip = new TabStrip(60, i -> {
            this.category = Category.values()[i];
            switched();
        });
        for (Category c : Category.values()) {
            String key = c.name().toLowerCase(Locale.ROOT);
            this.categoryStrip.add(Component.translatable("gui.tacz_sewv.pool.cat." + key),
                    Component.translatable("gui.tacz_sewv.pool.tip.cat." + key));
        }

        List<SheetTable.Col> cols = new ArrayList<>();
        cols.add(col("n", 24, true));
        cols.add(col("id", -3, false));
        cols.add(col("name", -2, false));
        cols.add(col("class", 46, false));
        cols.add(col("def", 28, false));
        this.table = new SheetTable(cols, new PoolModel(), Component.translatable("gui.tacz_sewv.pool.tip.col.st"));
    }

    private static SheetTable.Col col(String key, int width, boolean numeric) {
        return new SheetTable.Col(key, width, numeric, Component.translatable("gui.tacz_sewv.pool.col." + key),
                Component.translatable("gui.tacz_sewv.pool.tip.col." + key));
    }

    private static Map<TankFaction, Map<Category, List<String>>> deepCopy(
            Map<TankFaction, Map<Category, List<String>>> src) {
        Map<TankFaction, Map<Category, List<String>>> out = new EnumMap<>(TankFaction.class);
        for (TankFaction f : TankFaction.values()) {
            Map<Category, List<String>> byCat = new EnumMap<>(Category.class);
            for (Category c : Category.values()) {
                byCat.put(c, new ArrayList<>(src.get(f).get(c)));
            }
            out.put(f, byCat);
        }
        return out;
    }

    private List<String> ownedPool() {
        return this.pools.get(this.faction).get(this.category);
    }

    private List<String> currentPool() {
        return this.visiblePool;
    }

    private boolean locked(String id) {
        return this.locked.get(this.faction).get(this.category).contains(id);
    }

    private void updateVisiblePool() {
        this.visiblePool = PoolEntries.combine(this.locked.get(this.faction).get(this.category), ownedPool());
    }

    private void switched() {
        this.table.reset();
        this.filterBox.setValue("");
        reloadCatalog();
        refreshCandidates();
    }

    // ---------------------------------------------------------------- catalog

    /** Client scan merged with the server snapshot from the open packet. */
    private void reloadCatalog() {
        this.activeCatalogList = this.category == Category.GRENADE
                ? GrenadePoolCatalog.ids()
                : this.category == Category.MINE ? GrenadePoolCatalog.mineIds() : VehiclePoolCatalog.mergedWith(this.catalog);
    }

    private String labelOf(String id) {
        return this.names.computeIfAbsent(this.category.name() + "|" + id, k -> info(id).name());
    }

    private Info info(String id) {
        return this.infos.computeIfAbsent(this.category.name() + "|" + id, k -> resolve(id));
    }

    private Info resolve(String id) {
        ResourceLocation rl = ResourceLocation.tryParse(id);
        if (rl == null) {
            return new Info("?", "-", SheetTable.BAD, Component.translatable("gui.tacz_sewv.pool.note.badid"));
        }
        if (this.category.isItemPool()) {
            if (!ForgeRegistries.ITEMS.containsKey(rl)) return unregistered();
            Item item = ForgeRegistries.ITEMS.getValue(rl);
            return new Info(item == null ? "?" : item.getDescription().getString(), "-", SheetTable.LIVE, null);
        }
        // A Limitless Vehicles data id (several of which are no entity type at all): its own name
        // and hull class, checked against this pool the same way.
        String[] lv = LvCompat.describe(id);
        Integer mask = this.tags.get(id);
        if (mask != null) mask = effectiveMask(id, mask);
        if (mask != null) {
            String name;
            String engineLabel;
            if (lv != null) {
                name = lv[0];
                engineLabel = lv[1];
            } else {
                EntityType<?> type = ForgeRegistries.ENTITY_TYPES.getValue(rl);
                name = type == null ? "?" : type.getDescription().getString();
                engineLabel = engineLabel(VehiclePoolCatalogSource.engineOf(rl));
            }
            Component note = advisory(mask);
            return new Info(name, engineLabel, note == null ? SheetTable.LIVE : SheetTable.WARN, note, mask);
        }
        if (lv != null) {
            WorldVehiclePools.Category fits = LvCompat.categoryOf(id);
            Component note = fits == this.category ? null : Component.translatable("gui.tacz_sewv.pool.note.mismatch",
                    lv[1], Component.translatable("gui.tacz_sewv.pool.cat." + this.category.name().toLowerCase(Locale.ROOT)));
            return new Info(lv[0], lv[1], note == null ? SheetTable.LIVE : SheetTable.WARN, note);
        }
        if (!ForgeRegistries.ENTITY_TYPES.containsKey(rl)) return unregistered();
        EntityType<?> type = ForgeRegistries.ENTITY_TYPES.getValue(rl);
        String name = type == null ? "?" : type.getDescription().getString();
        EngineType engine = VehiclePoolCatalogSource.engineOf(rl);
        Component mismatch = mismatch(engine);
        return new Info(name, engineLabel(engine), mismatch == null ? SheetTable.LIVE : SheetTable.WARN, mismatch);
    }

    private static Info unregistered() {
        return new Info("?", "-", SheetTable.BAD, Component.translatable("gui.tacz_sewv.pool.note.unregistered"));
    }

    static String engineLabel(@Nullable EngineType e) {
        if (e == null) return "?";
        return switch (e) {
            case WHEEL -> "Wheel";
            case TRACK -> "Track";
            case HELICOPTER -> "Rotor";
            case SHIP -> "Boat";
            case AIRCRAFT -> "Plane";
            case FIXED -> "Fixed";
            case EMPTY -> "None";
            default -> e.name().charAt(0) + e.name().substring(1).toLowerCase(Locale.ROOT);
        };
    }

    /**
     * Null when the indexed hull class belongs in this pool, otherwise what is wrong and where it
     * belongs. Only the hull class decides; role tags are shown in the tooltip and never warn.
     */
    @Nullable
    private Component advisory(int mask) {
        return switch (VehicleTags.verdict(this.category, mask)) {
            case FITS -> null;
            case UNKNOWN -> Component.translatable("gui.tacz_sewv.pool.note.no_data");
            case NO_POOL -> Component.translatable("gui.tacz_sewv.pool.note.no_pool");
            case MISPLACED -> Component.translatable("gui.tacz_sewv.pool.note.misplaced", catName(this.category),
                    joinPools(VehicleTags.homePools(mask)));
        };
    }

    private static Component catName(Category c) {
        return Component.translatable("gui.tacz_sewv.pool.cat." + c.name().toLowerCase(Locale.ROOT));
    }

    /** "Ground", "Ground or Surface", "Ground, Surface or Rotor". */
    private static Component joinPools(Set<Category> pools) {
        List<Category> list = new ArrayList<>(pools);
        if (list.isEmpty()) return Component.literal("-");
        Component out = catName(list.get(list.size() - 1));
        if (list.size() == 1) return out;
        Component head = catName(list.get(0));
        for (int i = 1; i < list.size() - 1; i++) {
            head = Component.translatable("gui.tacz_sewv.pool.join.comma", head, catName(list.get(i)));
        }
        return Component.translatable("gui.tacz_sewv.pool.join.or", head, out);
    }

    /** Role tags of an indexed id, for the tooltip. Null when it has none. */
    @Nullable
    private static Component roleLine(int mask) {
        List<Component> roles = new ArrayList<>();
        for (VehicleTags.Tag t : VehicleTags.Tag.values()) {
            if (t.hullClass() || !VehicleTags.has(mask, t)) continue;
            roles.add(Component.translatable("gui.tacz_sewv.pool.tag." + t.name().toLowerCase(Locale.ROOT)));
        }
        if (roles.isEmpty()) return null;
        net.minecraft.network.chat.MutableComponent joined = Component.empty();
        for (int i = 0; i < roles.size(); i++) {
            if (i > 0) joined.append(", ");
            joined.append(roles.get(i));
        }
        return Component.translatable("gui.tacz_sewv.pool.tip.roles", joined).withStyle(ChatFormatting.GRAY);
    }

    /**
     * Fallback for an id the server did not index. Null when the hull fits this pool. Only the four hull classes are checked: TOW / mortar pools
     * hold emplacements of any engine class, and Ground legitimately takes Fixed mounts.
     */
    @Nullable
    private Component mismatch(@Nullable EngineType e) {
        boolean checked = switch (this.category) {
            case GROUND, SURFACE, PLANE, ROTOR -> true;
            default -> false;
        };
        if (!checked) return null;
        if (e == null || e == EngineType.EMPTY) {
            return Component.translatable("gui.tacz_sewv.pool.note.no_data");
        }
        return VehicleClassify.fits(this.category, e) ? null : Component.translatable("gui.tacz_sewv.pool.note.mismatch", engineLabel(e),
                Component.translatable("gui.tacz_sewv.pool.cat." + this.category.name().toLowerCase(Locale.ROOT)));
    }

    // ---------------------------------------------------------------- layout

    @Override
    protected void init() {
        VehiclePoolCatalog.ensureLoaded();
        GrenadePoolCatalog.ensureLoaded();
        VehiclePackIndex.rebuild();
        this.hoverTips.clear();
        this.packButtons.clear();
        this.panelW = GuiFit.panelW(PANEL_W_PREF, this.width);
        this.left = (this.width - this.panelW) / 2;
        this.mainLeft = this.left + RAIL_W + RAIL_GAP;
        this.mainW = Math.max(200, this.panelW - RAIL_W - RAIL_GAP);

        layoutPresetRail();

        this.factionStrip.select(this.faction.ordinal());
        this.categoryStrip.select(this.category.ordinal());
        int y = this.factionStrip.layout(this::addRenderableWidget, this.mainLeft, 22, Math.min(176, this.mainW));
        y = this.categoryStrip.layout(this::addRenderableWidget, this.mainLeft, y, this.mainW);

        this.summaryY = y + 2;
        int headY = this.summaryY + 12;
        int rows = SheetTable.rowsFor(this.height, headY + SheetTable.HEAD_H, BELOW_GRID, 4, 14);
        this.table.layout(this.mainLeft, headY, this.mainW, rows);

        this.labelY = this.table.bottom() + 4;
        int addY = this.labelY + 10;
        this.candTop = addY + 24;
        int buttonsY = this.candTop + CAND_LINES * CAND_H + 4;

        String previous = this.filterBox == null ? "" : this.filterBox.getValue();
        this.filterBox = new PoolVehicleIdEditBox(this.font, this.mainLeft, addY, this.mainW - 88, 20,
                Component.translatable("gui.tacz_sewv.pool.filter"));
        this.filterBox.setMaxLength(128);
        this.filterBox.setHint(Component.translatable("gui.tacz_sewv.pool.hint.search"));
        this.filterBox.setResponder(s -> refreshCandidates());
        this.filterBox.setTabCompleter(this::applyTabCompletion);
        addRenderableWidget(this.hoverTips.add(this.filterBox,
                Component.translatable("gui.tacz_sewv.pool.tip.filter")));
        setInitialFocus(this.filterBox);
        this.filterBox.setValue(previous);

        addRenderableWidget(tip(Button.builder(Component.translatable("gui.tacz_sewv.pool.add"), b -> addFromFilter())
                .bounds(this.mainLeft + this.mainW - 84, addY, 84, 20).build(), "add"));

        int bw = (this.mainW - 3 * 4) / 4;
        addRenderableWidget(tip(Button.builder(Component.translatable("gui.tacz_sewv.pool.remove"), b -> removeSelected())
                .bounds(this.mainLeft, buttonsY, bw, 20).build(), "remove"));
        Button roles = tip(Button.builder(Component.translatable("gui.tacz_sewv.pool.roles"), b -> openRoles())
                .bounds(this.mainLeft + bw + 4, buttonsY, bw, 20).build(), "roles_edit");
        addRenderableWidget(roles);
        addRenderableWidget(tip(Button.builder(Component.translatable("gui.tacz_sewv.pool.reset"), b -> resetCurrent())
                .bounds(this.mainLeft + 2 * (bw + 4), buttonsY, bw, 20).build(), "reset"));
        addRenderableWidget(tip(Button.builder(Component.translatable("gui.tacz_sewv.pool.save"), b -> {
            NetworkHandler.CHANNEL.sendToServer(new PacketUpdateVehiclePools(this.global, this.revision, this.pools, this.roleOverrides));
            onClose();
        }).bounds(this.mainLeft + 3 * (bw + 4), buttonsY, this.mainW - 3 * (bw + 4), 20).build(), "save"));

        reloadCatalog();
        refreshCandidates();
    }

    private void layoutPresetRail() {
        this.modeButton = Button.builder(modeLabel(), b -> cycleMode())
                .bounds(this.left, 22, RAIL_W, 20).build();
        this.modeButton.setTooltip(Tooltip.create(Component.translatable(
                "gui.tacz_sewv.pool.tip.preset.mode." + this.presetMode.name().toLowerCase(Locale.ROOT))));
        addRenderableWidget(this.modeButton);

        int y = 46;
        if (!this.presets.isEmpty()) {
            addRenderableWidget(net.minecraft.client.gui.components.CycleButton
                    .builder((String id) -> Component.literal(this.font.plainSubstrByWidth(id, RAIL_W - 12)))
                    .withValues(this.presets.keySet()).withInitialValue(this.selectedPreset).displayOnlyValue()
                    .withTooltip(id -> Tooltip.create(Component.literal(id)))
                    .create(this.left, y, RAIL_W, 20, Component.translatable("gui.tacz_sewv.pack.datapack_preset"),
                            (button, id) -> this.selectedPreset = id));
            this.applyDatapackPreset = addRenderableWidget(Button.builder(
                    Component.translatable("gui.tacz_sewv.pack.apply_preset"), b -> {
                        PoolPresetApply.apply(this.presetMode, this.presets.get(this.selectedPreset), this.pools);
                        this.table.reset();
                        refreshCandidates();
                    }).bounds(this.left, y + 22, RAIL_W, 20).build());
            this.applyDatapackPreset.active = this.presetMode != Mode.NONE;
            y += 44;
        }
        for (Entry entry : VehiclePackIndex.present()) {
            Pack pack = entry.pack();
            if (VehiclePackPresets.allIds(pack).isEmpty()) continue;
            Assessment a = entry.assessment();
            String full = assessmentText(pack, a);
            String shortLabel = this.font.plainSubstrByWidth(full, RAIL_W - 8);
            Button btn = Button.builder(Component.literal(shortLabel), b -> applyPack(pack))
                    .bounds(this.left, y, RAIL_W, 20).build();
            btn.setTooltip(Tooltip.create(Component.translatable("gui.tacz_sewv.pool.tip.preset.pack",
                    Component.translatable(pack.langKey),
                    Component.literal(full),
                    Component.translatable("gui.tacz_sewv.pool.preset.mode."
                            + this.presetMode.name().toLowerCase(Locale.ROOT)))));
            btn.active = this.presetMode != Mode.NONE;
            addRenderableWidget(btn);
            this.packButtons.add(btn);
            y += 22;
        }
    }

    private void cycleMode() {
        this.presetMode = this.presetMode.next();
        this.modeButton.setMessage(modeLabel());
        this.modeButton.setTooltip(Tooltip.create(Component.translatable(
                "gui.tacz_sewv.pool.tip.preset.mode." + this.presetMode.name().toLowerCase(Locale.ROOT))));
        boolean active = this.presetMode != Mode.NONE;
        if (this.applyDatapackPreset != null) this.applyDatapackPreset.active = active;
        for (Button b : this.packButtons) {
            b.active = active;
        }
        // Refresh pack tooltips so they name the current mode.
        layoutPresetRailRefreshTips();
    }

    private void layoutPresetRailRefreshTips() {
        List<Entry> entries = VehiclePackIndex.present();
        for (int i = 0; i < this.packButtons.size() && i < entries.size(); i++) {
            Entry entry = entries.get(i);
            String full = assessmentText(entry.pack(), entry.assessment());
            this.packButtons.get(i).setTooltip(Tooltip.create(Component.translatable(
                    "gui.tacz_sewv.pool.tip.preset.pack",
                    Component.translatable(entry.pack().langKey),
                    Component.literal(full),
                    Component.translatable("gui.tacz_sewv.pool.preset.mode."
                            + this.presetMode.name().toLowerCase(Locale.ROOT)))));
        }
    }

    private Component modeLabel() {
        return Component.translatable("gui.tacz_sewv.pool.preset.mode."
                + this.presetMode.name().toLowerCase(Locale.ROOT));
    }

    private static String assessmentText(Pack pack, Assessment a) {
        String name = Component.translatable(pack.langKey).getString();
        return name + " | RU " + a.ru() + " / US " + a.us() + " / PMC " + a.pmc()
                + " | " + a.live() + " live";
    }

    private void applyPack(Pack pack) {
        if (this.presetMode == Mode.NONE) return;
        PoolPresetApply.apply(this.presetMode, pack, this.pools);
        this.table.reset();
        refreshCandidates();
    }

    private static Button tip(Button b, String key) {
        b.setTooltip(Tooltip.create(Component.translatable("gui.tacz_sewv.pool.tip." + key)));
        return b;
    }

    @Override
    public void tick() {
        super.tick();
        if (this.category.isItemPool() || !this.activeCatalogList.isEmpty()) return;
        if (++this.catalogRetryTicks % 40 != 0) return;
        VehiclePoolCatalog.rebuildIfEmpty();
        reloadCatalog();
        refreshCandidates();
    }

    // ---------------------------------------------------------------- add / edit

    private void refreshCandidates() {
        updateVisiblePool();
        if (this.filterBox == null) return;
        List<String> pool = currentPool();
        List<String> free = new ArrayList<>();
        for (String id : this.activeCatalogList) {
            if (!pool.contains(id)) free.add(id);
        }
        this.candidates = IdSearch.match(this.filterBox.getValue(), free, this::labelOf, CAND_LINES);
    }

    private boolean applyTabCompletion() {
        if (this.candidates.isEmpty()) return false;
        String id = this.candidates.get(0);
        this.filterBox.setValue(id);
        this.filterBox.setCursorPosition(id.length());
        return true;
    }

    private void addFromFilter() {
        String id = resolveAddId(this.filterBox.getValue().trim());
        if (id == null) return;
        if (locked(id)) return;
        List<String> pool = ownedPool();
        if (!pool.contains(id)) pool.add(id);
        updateVisiblePool();
        this.table.select(currentPool().indexOf(id));
        this.filterBox.setValue("");
        refreshCandidates();
    }

    /** Exact typed id, else the top candidate; a well-formed pasted id is accepted even if the scan missed it. */
    @Nullable
    private String resolveAddId(String typed) {
        if (!typed.isEmpty()) {
            for (String id : this.activeCatalogList) {
                if (id.equalsIgnoreCase(typed) || id.toLowerCase(Locale.ROOT).endsWith(":" + typed.toLowerCase(Locale.ROOT))) {
                    return id;
                }
            }
            if (ResourceLocation.tryParse(typed) != null && typed.contains(":")) return typed;
        }
        return this.candidates.isEmpty() ? null : this.candidates.get(0);
    }

    /** The indexed mask with the role override being edited applied. */
    private int effectiveMask(String id, int mask) {
        int[] o = this.roleLocks.contains(id) ? this.lockedRoles.get(id) : this.roleOverrides.get(id);
        return o == null ? mask : VehicleTags.withOverride(mask, o[0], o[1]);
    }

    /** Role overrides for the selected row, on a small screen of its own; back here on Done. */
    private void openRoles() {
        List<String> pool = currentPool();
        int sel = this.table.selected();
        if (this.category.isItemPool() || sel < 0 || sel >= pool.size() || this.minecraft == null) return;
        String id = pool.get(sel);
        if (this.roleLocks.contains(id)) return;
        int[] o = this.roleOverrides.getOrDefault(id, new int[2]);
        this.minecraft.setScreen(new PoolRoleScreen(this, id, this.tags.getOrDefault(id, 0), o, edited -> {
            if (edited[0] == 0 && edited[1] == 0) {
                this.roleOverrides.remove(id);
            } else {
                this.roleOverrides.put(id, edited);
            }
            this.infos.remove(id);
        }));
    }

    private void removeSelected() {
        List<String> pool = currentPool();
        int sel = this.table.selected();
        if (sel < 0 || sel >= pool.size()) return;
        String id = pool.get(sel);
        if (locked(id)) return;
        ownedPool().remove(id);
        updateVisiblePool();
        this.table.clampScroll();
        refreshCandidates();
    }

    private void resetCurrent() {
        List<String> pool = ownedPool();
        pool.clear();
        pool.addAll(this.defaults.get(this.faction).get(this.category));
        this.table.reset();
        refreshCandidates();
    }

    // ---------------------------------------------------------------- sheet model

    private void refreshStats() {
        this.liveCount = 0;
        this.badCount = 0;
        this.warnCount = 0;
        for (String id : currentPool()) {
            switch (info(id).state()) {
                case SheetTable.BAD -> this.badCount++;
                case SheetTable.WARN -> {
                    this.warnCount++;
                    this.liveCount++;
                }
                default -> this.liveCount++;
            }
        }
    }

    private final class PoolModel implements SheetTable.Model {

        @Override
        public int size() {
            return currentPool().size();
        }

        @Override
        public String text(int row, int col) {
            String id = currentPool().get(row);
            Info i = info(id);
            return switch (COLS[col]) {
                case "n" -> Integer.toString(row + 1);
                case "id" -> locked(id) ? "\uD83D\uDD12 " + id : id;
                case "name" -> i.name();
                case "class" -> i.engine();
                case "def" -> isDefault(id) ? "*" : "";
                default -> "";
            };
        }

        @Override
        public int state(int row) {
            return info(currentPool().get(row)).state();
        }

        @Override
        public int color(int row, int col) {
            return COLS[col].equals("def") ? 0xFF7FD67F : 0;
        }

        @Override
        public List<Component> tip(int row) {
            String id = currentPool().get(row);
            Info i = info(id);
            List<Component> out = new ArrayList<>();
            out.add(Component.literal(i.name()).withStyle(ChatFormatting.YELLOW));
            out.add(Component.literal(id).withStyle(ChatFormatting.GRAY));
            if (locked(id)) out.add(Component.translatable("gui.tacz_sewv.pool_menu.locked"));
            if (i.note() != null) out.add(i.note());
            Component roles = roleLine(i.tags());
            if (roles != null) out.add(roles);
            out.add(Component.translatable(isDefault(id)
                    ? "gui.tacz_sewv.pool.tip.row.default" : "gui.tacz_sewv.pool.tip.row.custom"));
            return out;
        }
    }

    private boolean isDefault(String id) {
        return this.defaults.get(this.faction).get(this.category).contains(id);
    }

    // ---------------------------------------------------------------- input

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (this.filterBox != null && this.filterBox.isFocused()
                && (keyCode == InputConstants.KEY_RETURN || keyCode == InputConstants.KEY_NUMPADENTER)) {
            addFromFilter();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (this.table.mouseClicked(mouseX, mouseY)) return true;
        if (mouseX >= this.mainLeft && mouseX < this.mainLeft + this.mainW
                && mouseY >= this.candTop && mouseY < this.candTop + CAND_LINES * CAND_H) {
            int i = (int) ((mouseY - this.candTop) / CAND_H);
            if (i >= 0 && i < this.candidates.size()) {
                this.filterBox.setValue(this.candidates.get(i));
                this.filterBox.setCursorPosition(this.filterBox.getValue().length());
                setFocused(this.filterBox);
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dx, double dy) {
        return this.table.mouseDragged(mouseY) || super.mouseDragged(mouseX, mouseY, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        this.table.mouseReleased();
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        this.table.mouseScrolled(delta);
        return true;
    }

    // ---------------------------------------------------------------- render

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(this.font, this.title, this.width / 2, 8, 0xFFFFFF);

        refreshStats();
        renderSummary(g);
        this.table.render(g, this.font, mouseX, mouseY);

        g.drawString(this.font, Component.translatable("gui.tacz_sewv.pool.lbl.add"), this.mainLeft, this.labelY, 0xFF909090, false);
        if (!this.candidates.isEmpty()) {
            Component hint = Component.translatable("gui.tacz_sewv.pool.lbl.complete");
            g.drawString(this.font, hint, this.mainLeft + this.mainW - this.font.width(hint), this.labelY, 0xFF909090, false);
        }
        renderCandidates(g);

        List<Component> tip = this.table.hoverTip(mouseX, mouseY);
        if (tip != null) SheetTable.drawTip(g, this.font, tip, mouseX, mouseY);
        else this.hoverTips.render(g, this.font, mouseX, mouseY);
    }

    private void renderSummary(GuiGraphics g) {
        Component cat = Component.translatable("gui.tacz_sewv.pool.cat." + this.category.name().toLowerCase(Locale.ROOT));
        g.drawString(this.font, Component.translatable("gui.tacz_sewv.pool.summary", this.faction.name(), cat,
                currentPool().size(), this.liveCount), this.mainLeft, this.summaryY, 0xFFA0A0A0, false);
        List<Component> flags = new ArrayList<>();
        if (this.badCount > 0) flags.add(Component.translatable("gui.tacz_sewv.pool.flag.unknown", this.badCount));
        if (this.warnCount > 0) flags.add(Component.translatable("gui.tacz_sewv.pool.flag.class", this.warnCount));
        int x = this.mainLeft + this.mainW;
        for (Component f : flags) {
            x -= this.font.width(f) + 8;
            g.drawString(this.font, f, x, this.summaryY, this.badCount > 0 && f == flags.get(0) ? 0xFFFF6666 : 0xFFFFC04D, false);
        }
    }

    private void renderCandidates(GuiGraphics g) {
        boolean pending = !this.category.isItemPool() && this.activeCatalogList.isEmpty();
        if (pending) {
            g.drawString(this.font, Component.translatable(this.catalog.isEmpty()
                    ? "gui.tacz_sewv.pool.catalog_empty" : "gui.tacz_sewv.pool.catalog_loading"),
                    this.mainLeft + 2, this.candTop, 0xFFFFAA55, false);
            return;
        }
        for (int i = 0; i < this.candidates.size(); i++) {
            String id = this.candidates.get(i);
            String label = labelOf(id);
            String line = label.equals("?") ? id : id + "  -  " + label;
            g.drawString(this.font, this.font.plainSubstrByWidth(line, this.mainW), this.mainLeft + 2,
                    this.candTop + i * CAND_H, i == 0 ? 0xFFFFFF55 : 0xFFB0B0B0, false);
        }
        if (this.candidates.isEmpty() && !this.filterBox.getValue().isEmpty()) {
            g.drawString(this.font, Component.translatable("gui.tacz_sewv.pool.no_match"),
                    this.mainLeft + 2, this.candTop, 0xFFFF6666, false);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
