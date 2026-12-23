package com.neoalive.tacz_sewv.mixin.client;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import xaero.map.element.HoveredMapElementHolder;
import xaero.map.gui.GuiMap;
import xaero.map.gui.dropdown.rightclick.GuiRightClickMenu;
import xaero.map.gui.dropdown.rightclick.RightClickOption;

import com.neoalive.tacz_sewv.client.MapMarkers;
import com.neoalive.tacz_sewv.client.NotificationHudOverlay;
import com.neoalive.tacz_sewv.client.QuickCommandKeybind;
import com.neoalive.tacz_sewv.client.map.FlatMapProjection;
import com.neoalive.tacz_sewv.client.map.MapOverlayPainter;
import com.neoalive.tacz_sewv.client.map.MapProjection;
import com.neoalive.tacz_sewv.client.map.SpawnZonePainter;
import com.neoalive.tacz_sewv.client.map.WaypointHandles;
import com.neoalive.tacz_sewv.client.radial.OrderQueueClient;
import com.neoalive.tacz_sewv.client.xaero.CruisePlot;
import com.neoalive.tacz_sewv.client.xaero.GuardPlot;
import com.neoalive.tacz_sewv.client.xaero.MapLegend;
import com.neoalive.tacz_sewv.client.xaero.MapOrderCatalog;
import com.neoalive.tacz_sewv.client.xaero.MapQueuePanel;
import com.neoalive.tacz_sewv.client.xaero.MarkerPick;
import com.neoalive.tacz_sewv.client.xaero.OrderCategoryOption;
import com.neoalive.tacz_sewv.client.xaero.OrderEntryOption;
import com.neoalive.tacz_sewv.client.xaero.OrderFlyout;
import com.neoalive.tacz_sewv.client.xaero.OrderPreview;
import com.neoalive.tacz_sewv.client.xaero.PathwayMapRender;
import com.neoalive.tacz_sewv.client.xaero.PathwayPathMenuOptions;
import com.neoalive.tacz_sewv.client.xaero.PathwayPlot;
import com.neoalive.tacz_sewv.client.xaero.RtsPanel;
import com.neoalive.tacz_sewv.client.xaero.UnitOrderOption;
import com.neoalive.tacz_sewv.client.xaero.UnitRibbon;
import com.neoalive.tacz_sewv.client.xaero.WaypointDrag;
import com.neoalive.tacz_sewv.client.zone.ZoneDrawTool;
import com.neoalive.tacz_sewv.client.zone.ZoneViewClient;
import com.neoalive.tacz_sewv.config.ClientConfig;
import com.neoalive.tacz_sewv.init.ModSounds;
import com.neoalive.tacz_sewv.map.VehicleMarker;

/**
 * The command half of the map integration: left-click a vehicle marker to select it, right-click the
 * map for the order menu, and — while cruise plotting is armed — lay a route out click by click.
 *
 * <p>Both hooks are here because Xaero has no registry for either. Selection rides on
 * {@code mapClicked}, whose left-button branch is empty — the element framework has already resolved
 * whatever the cursor is over into {@code viewed}, so this only has to read it and stop the click.
 * The order entries ride on {@code getRightClickOptions}, which builds a fresh list per click and has
 * the clicked block position sitting in {@code rightClickX/Y/Z}; the entries themselves are
 * {@link UnitOrderOption}, deliberately not anonymous classes in a mixin.
 *
 * <p><b>Cruise plotting takes over the map's clicks entirely while it is armed</b> — left lays a
 * node, right removes one, and neither is allowed through to selection or to the right-click menu,
 * which would otherwise open on top of the plot. Its two buttons are added once in {@code init} and
 * simply hidden when the mode is off: the mode is armed from the right-click menu, long after
 * {@code init} has run, so there is no later moment to add them in. The route is drawn at the TAIL
 * of {@code render}, in plain screen space computed from the shadowed camera — the map's own element
 * pass is for things that persist and want hover, and this is a transient overlay that wants
 * neither.
 *
 * <p>Lives in {@code tacz_sewv.xaero.mixins.json} ({@code required: false} +
 * {@link com.neoalive.tacz_sewv.mixin.XaeroMixinPlugin}): Xaero is optional, and the main config is
 * {@code required: true}, which would turn a missing map mod into a startup crash. The plugin is
 * what stops Mixin's missing-target warning when World Map is absent.
 */
@Mixin(value = GuiMap.class, remap = false)
public abstract class MixinGuiMap extends Screen {

    protected MixinGuiMap(Component title) {
        super(title);
    }

    @Shadow
    private HoveredMapElementHolder<?, ?> viewed;

    @Shadow
    private int rightClickX;

    @Shadow
    private int rightClickY;

    @Shadow
    private int rightClickZ;

    @Shadow
    private ResourceKey<Level> rightClickDim;

    @Shadow
    private int mouseBlockPosX;

    @Shadow
    private int mouseBlockPosY;

    @Shadow
    private int mouseBlockPosZ;

    @Shadow
    private double cameraX;

    @Shadow
    private double cameraZ;

    @Shadow
    private double scale;

    @Shadow
    private double screenScale;

    // Xaero's open right-click menu (null when closed — onRightClickClosed nulls it) and its two
    // toggle-menus. While any of these is up, a click belongs to the menu, not to our drag/box.
    @Shadow
    private GuiRightClickMenu rightClickMenu;

    @Shadow
    public boolean waypointMenu;

    @Shadow
    private int[] cameraDestination;

    @Shadow
    private static boolean attachedCamera;

    /** A press the ribbon or flyout took, so its release must not reach Xaero as a map click. */
    @Unique
    private boolean tacz_sewv$swallowRelease;

    @Shadow
    public boolean playersMenu;

    /** Xaero's "no surface height known here" sentinel — an unexplored tile, or cave mode. */
    @Unique
    private static final int TACZ_SEWV$NO_HEIGHT = 32767;

    /** Screen-pixel radius for picking a plotted node (zoom-independent). */
    @Unique
    private static final double TACZ_SEWV$NODE_PICK_PX = 14.0;

    @Unique
    private Button tacz_sewv$confirmButton;

    @Unique
    private Button tacz_sewv$cancelButton;

    /** Zone brush toolbar: prioritization, no-zone, erase, size. Shown to operators in zone view only. */
    @Unique
    private final List<Button> tacz_sewv$zoneTools = new ArrayList<>();

    /** Toolbar state last drawn, so labels are rebuilt only when it changes. -1 = never. */
    @Unique
    private int tacz_sewv$zoneToolState = -1;

    /**
     * Live multi-unit line-order drag. All transient client state, and deliberately an <b>instance</b>
     * field: it dies with the screen, so a drag interrupted by closing the map can never leak into the
     * next one. {@code orderDragging} is only ever true between a press we swallowed and its release.
     */
    @Unique
    private boolean tacz_sewv$orderDragging;

    @Unique
    private int tacz_sewv$dragAx;

    @Unique
    private int tacz_sewv$dragAy;

    @Unique
    private int tacz_sewv$dragAz;

    /** The marker under a left-press, so a barely-moved drag toggles it (a drag can start on a marker). */
    @Unique
    private VehicleMarker tacz_sewv$pressMarker;

    /** Below this (blocks²) an order-drag is treated as a click — edit selection — rather than a line. */
    @Unique
    private static final double TACZ_SEWV$MIN_DRAG_SQ = 16.0;

    /**
     * Right-drag box-select was remapped to middle-mouse drag so RMB stays free for Xaero's order
     * menu. {@code boxSelecting} is true only while the middle button is held over the map; like
     * the line drag it is an instance field, so it dies with the screen. Point A is stored in
     * world coordinates so the box stays anchored to the ground.
     */
    @Unique
    private boolean tacz_sewv$boxSelecting;

    @Unique
    private int tacz_sewv$boxAx;

    @Unique
    private int tacz_sewv$boxAz;

    /** Screen-pixel drag below which a middle-drag is a middle-CLICK — no box, no other action.
     *  Kept above Xaero's own 5px click threshold so the two never both fire on one gesture. */
    @Unique
    private static final double TACZ_SEWV$BOX_MIN_PX = 6.0;

    // remap = true on this one and on render: the class is remap = false for Xaero's own members,
    // but init/render are VANILLA methods and are SRG-named in production, so the literal name
    // would simply never be found.
    @Inject(method = "init", at = @At("RETURN"), remap = true)
    private void tacz_sewv$addPlotButtons(CallbackInfo ci) {
        RtsPanel.onOpened();
        int y = this.height - 28;
        this.tacz_sewv$confirmButton = this.addRenderableWidget(Button.builder(
                Component.translatable("gui.tacz_sewv.map.cruise.confirm"),
                b -> {
                    if (RtsPanel.planPainting()) {
                        RtsPanel.confirmPlan();
                    } else if (GuardPlot.armed()) {
                        tacz_sewv$hint("message.tacz_sewv.guard.plotted", GuardPlot.confirm());
                    } else if (PathwayPlot.armed()) {
                        int saved = PathwayPlot.confirm();
                        if (saved >= 2) {
                            tacz_sewv$hint("message.tacz_sewv.pathway.plotted", saved);
                        } else {
                            tacz_sewv$hint("message.tacz_sewv.pathway.need_nodes");
                        }
                    } else {
                        tacz_sewv$hint("message.tacz_sewv.cruise.plotted", CruisePlot.confirm());
                    }
                })
                .bounds(this.width / 2 - 104, y, 100, 20).build());
        this.tacz_sewv$cancelButton = this.addRenderableWidget(Button.builder(
                Component.translatable("gui.tacz_sewv.map.cruise.cancel"),
                b -> {
                    if (RtsPanel.planPainting()) {
                        RtsPanel.cancelTool();
                    } else if (GuardPlot.armed()) {
                        GuardPlot.cancel();
                        tacz_sewv$hint("message.tacz_sewv.guard.cancelled");
                    } else if (PathwayPlot.armed()) {
                        PathwayPlot.cancel();
                        tacz_sewv$hint("message.tacz_sewv.pathway.cancelled");
                    } else {
                        CruisePlot.cancel();
                        tacz_sewv$hint("message.tacz_sewv.cruise.cancelled");
                    }
                })
                .bounds(this.width / 2 + 4, y, 100, 20).build());
        this.tacz_sewv$confirmButton.visible = false;
        this.tacz_sewv$cancelButton.visible = false;
        tacz_sewv$addZoneTools();
    }

    @Unique
    private void tacz_sewv$addZoneTools() {
        this.tacz_sewv$zoneTools.clear();
        this.tacz_sewv$zoneToolState = -1;
        int y = this.height - 52;
        int[] widths = {90, 70, 56, 56};
        int total = widths[0] + widths[1] + widths[2] + widths[3] + 12;
        int x = this.width / 2 - total / 2;
        ZoneDrawTool.Brush[] brushes = {ZoneDrawTool.Brush.PRIORITY, ZoneDrawTool.Brush.NOZONE, ZoneDrawTool.Brush.ERASE};
        for (int i = 0; i < 4; i++) {
            Button.OnPress press = i < 3
                    ? tacz_sewv$selectBrush(brushes[i])
                    : b -> ZoneDrawTool.cycleSize();
            Button b = this.addRenderableWidget(Button.builder(Component.empty(), press)
                    .bounds(x, y, widths[i], 20).build());
            b.visible = false;
            this.tacz_sewv$zoneTools.add(b);
            x += widths[i] + 4;
        }
    }

    @Unique
    private static Button.OnPress tacz_sewv$selectBrush(ZoneDrawTool.Brush brush) {
        return b -> ZoneDrawTool.select(brush);
    }

    /** Labels follow the selection; the toolbar exists only for an operator in zone view. */
    @Unique
    private void tacz_sewv$syncZoneTools() {
        boolean show = ZoneDrawTool.allowed();
        int state = show ? 1 + ZoneDrawTool.brush().ordinal() * 16 + ZoneDrawTool.size() : 0;
        if (state == this.tacz_sewv$zoneToolState) return;
        this.tacz_sewv$zoneToolState = state;
        String[] keys = {"gui.tacz_sewv.zones.draw.priority", "gui.tacz_sewv.zones.draw.nozone",
                "gui.tacz_sewv.zones.draw.erase"};
        ZoneDrawTool.Brush[] brushes = {ZoneDrawTool.Brush.PRIORITY, ZoneDrawTool.Brush.NOZONE, ZoneDrawTool.Brush.ERASE};
        for (int i = 0; i < this.tacz_sewv$zoneTools.size(); i++) {
            Button b = this.tacz_sewv$zoneTools.get(i);
            b.visible = show;
            if (!show) continue;
            if (i < 3) {
                Component label = Component.translatable(keys[i]);
                b.setMessage(ZoneDrawTool.brush() == brushes[i]
                        ? label.copy().withStyle(ChatFormatting.YELLOW, ChatFormatting.UNDERLINE) : label);
            } else {
                b.setMessage(Component.translatable("gui.tacz_sewv.zones.draw.size", ZoneDrawTool.size()));
            }
        }
    }

    /** Width of Xaero's right-hand button column (lower half), so the ribbon and legend stop short of it. */
    @Unique
    private int tacz_sewv$rightColumnInset() {
        int inset = 0;
        for (var child : this.children()) {
            if (child instanceof AbstractWidget w && w.visible && w.getX() + w.getWidth() >= this.width - 2
                    && w.getX() >= this.width - 40 && w.getY() > this.height / 2) {
                inset = Math.max(inset, this.width - w.getX());
            }
        }
        return inset;
    }

    /** Right edge of Xaero's left-hand button column, so the legend sits clear of it. */
    @Unique
    private int tacz_sewv$leftColumnInset() {
        int inset = 0;
        for (var child : this.children()) {
            if (child instanceof AbstractWidget w && w.visible && w.getX() <= 2) {
                inset = Math.max(inset, w.getX() + w.getWidth());
            }
        }
        return inset;
    }

    @Inject(method = "mapClicked", at = @At("HEAD"), cancellable = true)
    private void tacz_sewv$mapClicked(int button, int x, int y, CallbackInfo ci) {
        // Plot clicks are handled in mouseClicked (screen-space node pick + RMB swallow).
        if (CruisePlot.armed() || PathwayPlot.armed() || GuardPlot.armed() || RtsPanel.toolArmed()
                || MarkerPick.armed() || (button == 0 && ZoneDrawTool.armed())) {
            ci.cancel();
            return;
        }

        if (ZoneViewClient.active()) return;
        if (button != 0 || this.viewed == null) return;
        if (!(this.viewed.getElement() instanceof VehicleMarker marker)) return;
        // OWN orders + HOSTILE designate (Attack this unit). FRIENDLY clicks fall through.
        if (MapMarkers.toggleSelected(marker)) ci.cancel();
    }

    /**
     * Both map drags begin here: a LEFT-drag (with &gt;1 unit selected) lays out a line MOVE order
     * instead of panning, and a MIDDLE-drag boxes in your units. Neither disturbs a plain click — a
     * left-click still selects a marker, a right-click still opens the order menu — because only a real
     * drag, judged on release, acts. A press on any Xaero widget is left alone, and while cruise
     * plotting is armed both stand aside.
     *
     * <p>remap = true: mouseClicked/mouseReleased are vanilla {@code Screen} methods (SRG-named in
     * production), unlike the {@code remap = false} Xaero members this class mostly targets.
     */
    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true, remap = true)
    private void tacz_sewv$onMapPress(double mouseX, double mouseY, int button,
                                      CallbackInfoReturnable<Boolean> cir) {
        if (WaypointDrag.active()) {
            // A second button mid-drag puts the order back; the left release is still ours.
            if (button != 0) WaypointDrag.cancel();
            cir.setReturnValue(true);
            return;
        }
        if (OrderFlyout.mouseClicked(mouseX, mouseY, button)) {
            if (OrderFlyout.consumeFired() && this.rightClickMenu != null) this.rightClickMenu.setClosed(true);
            this.tacz_sewv$swallowRelease = true;
            cir.setReturnValue(true);
            return;
        }
        Minecraft mcRibbon = Minecraft.getInstance();
        if (!tacz_sewv$dropdownOpen() && mcRibbon.player != null && UnitRibbon.mouseClicked(mouseX, mouseY, button,
                Screen.hasShiftDown(), mcRibbon.player.level().dimension())) {
            this.tacz_sewv$swallowRelease = true;
            cir.setReturnValue(true);
            return;
        }
        if (button == 0 && ZoneDrawTool.armed() && !CruisePlot.armed() && !GuardPlot.armed()
                && !PathwayPlot.armed() && !tacz_sewv$dropdownOpen() && this.getChildAt(mouseX, mouseY).isEmpty()) {
            ZoneDrawTool.begin(tacz_sewv$worldX(mouseX), tacz_sewv$worldZ(mouseY));
            cir.setReturnValue(true);
            return;
        }
        // The spawn zone view is an operator tool, not a command map: no orders, panels or selection.
        if (ZoneViewClient.active()) return;
        // RTS panel (only when Xaero + OpenPAC are both present): a press on the panel is the panel's, and an
        // armed Frontline Tool takes the map's clicks: left fires at the chunk under the cursor, right cancels.
        if (RtsPanel.enabled()) {
            tacz_sewv$syncRtsColumn();
            if (RtsPanel.mouseClicked(mouseX, mouseY, button, this.width, this.height)) {
                cir.setReturnValue(true);
                return;
            }
            if (RtsPanel.toolArmed() && !CruisePlot.armed() && !GuardPlot.armed() && !PathwayPlot.armed()
                    && this.getChildAt(mouseX, mouseY).isEmpty()) {
                RtsPanel.toolClick(button, tacz_sewv$worldX(mouseX), tacz_sewv$worldZ(mouseY));
                cir.setReturnValue(true);
                return;
            }
        }
        if (CruisePlot.armed() || GuardPlot.armed() || PathwayPlot.armed()) {
            if (this.getChildAt(mouseX, mouseY).isPresent()) return;
            tacz_sewv$handlePlotClick(button, mouseX, mouseY, cir);
            return;
        }
        if (MarkerPick.armed()) {
            if (this.getChildAt(mouseX, mouseY).isPresent()) return;
            VehicleMarker hovered = this.viewed != null && this.viewed.getElement() instanceof VehicleMarker m ? m : null;
            MarkerPick.click(button, hovered, BlockPos.containing(tacz_sewv$worldX(mouseX), tacz_sewv$nodeY(),
                    tacz_sewv$worldZ(mouseY)));
            cir.setReturnValue(true);
            return;
        }
        if (!ClientConfig.mapMarkersEnabled()) return;
        if (tacz_sewv$dropdownOpen()) return; // the right-click menu (or a toggle-menu) owns this click
        if (this.getChildAt(mouseX, mouseY).isPresent()) return; // a Xaero widget, not the map

        // A press on an order waypoint drags it. Checked before the line drag and Xaero's pan.
        Minecraft mcPress = Minecraft.getInstance();
        if (button == 0 && mcPress.player != null && !RtsPanel.toolArmed()
                && WaypointDrag.begin(mouseX, mouseY, tacz_sewv$projection(), mcPress.player.level().dimension(),
                        Screen.hasShiftDown())) {
            cir.setReturnValue(true);
            return;
        }

        if (button == 2) {
            // Middle-press: begin a box. Swallowed so Xaero does not treat MMB as something else;
            // a barely-moved release simply selects nothing (RMB still owns the order menu).
            this.tacz_sewv$boxSelecting = true;
            this.tacz_sewv$boxAx = this.mouseBlockPosX;
            this.tacz_sewv$boxAz = this.mouseBlockPosZ;
            cir.setReturnValue(true);
            return;
        }
        // With <2 selected, leave the left button to Xaero (pan + normal marker selection). With a
        // group selected we take it over entirely: a drag from ANYWHERE (marker or open map) lays out
        // the line, and a plain click edits the selection — judged on release, so units clustered
        // together no longer block the drag from starting on top of one.
        if (button != 0 || MapMarkers.selected().size() < 2) return;

        this.tacz_sewv$orderDragging = true;
        this.tacz_sewv$dragAx = this.mouseBlockPosX;
        this.tacz_sewv$dragAz = this.mouseBlockPosZ;
        this.tacz_sewv$dragAy = tacz_sewv$nodeY();
        this.tacz_sewv$pressMarker = (this.viewed != null
                && this.viewed.getElement() instanceof VehicleMarker m) ? m : null;
        cir.setReturnValue(true); // swallow: Xaero must not start a camera pan on this press
    }

    /**
     * Confirms whichever drag was running. A LEFT line-order drag dispatches the selection along A→B
     * (a barely-moved one deselects and hands panning back). A MIDDLE box-drag adds every own unit
     * inside the box to the selection; a barely-moved one is a no-op (RMB still opens the order menu).
     */
    @Inject(method = "mouseReleased", at = @At("HEAD"), cancellable = true, remap = true)
    private void tacz_sewv$onMapRelease(double mouseX, double mouseY, int button,
                                        CallbackInfoReturnable<Boolean> cir) {
        if (WaypointDrag.active()) {
            if (button == 0) WaypointDrag.release(mouseX, mouseY, tacz_sewv$cursorBlock());
            cir.setReturnValue(true);
            return;
        }
        if (this.tacz_sewv$swallowRelease) {
            this.tacz_sewv$swallowRelease = false;
            cir.setReturnValue(true);
            return;
        }
        if (button == 0 && ZoneDrawTool.stroking()) {
            ZoneDrawTool.sample(tacz_sewv$worldX(mouseX), tacz_sewv$worldZ(mouseY));
            ZoneDrawTool.commit();
            cir.setReturnValue(true);
            return;
        }
        if (RtsPanel.consumeRelease(button, tacz_sewv$worldX(mouseX), tacz_sewv$worldZ(mouseY))) {
            cir.setReturnValue(true);
            return;
        }
        // A menu opened between our press and this release (e.g. the right-click order menu): the
        // release belongs to it. Drop any half-started gesture without acting on it.
        if (tacz_sewv$dropdownOpen()) {
            this.tacz_sewv$orderDragging = false;
            this.tacz_sewv$boxSelecting = false;
            this.tacz_sewv$pressMarker = null;
            return;
        }
        if (button == 2 && this.tacz_sewv$boxSelecting) {
            this.tacz_sewv$boxSelecting = false;
            tacz_sewv$applyBoxSelection(mouseX, mouseY);
            cir.setReturnValue(true);
            return;
        }
        if (button != 0 || !this.tacz_sewv$orderDragging) return;
        this.tacz_sewv$orderDragging = false;
        VehicleMarker pressed = this.tacz_sewv$pressMarker;
        this.tacz_sewv$pressMarker = null;

        Vec3 a = new Vec3(this.tacz_sewv$dragAx + 0.5, this.tacz_sewv$dragAy, this.tacz_sewv$dragAz + 0.5);
        Vec3 b = new Vec3(this.mouseBlockPosX + 0.5, tacz_sewv$nodeY(), this.mouseBlockPosZ + 0.5);
        double dx = b.x - a.x, dz = b.z - a.z;
        if (dx * dx + dz * dz < TACZ_SEWV$MIN_DRAG_SQ) {
            // A click, not a drag: edit the selection. On a marker toggle it; on open map deselect
            // everything (which drops below the group threshold and hands panning back).
            if (pressed != null) {
                MapMarkers.toggleSelected(pressed);
            } else {
                MapMarkers.clearSelection();
            }
        } else if (MapMarkers.selected().size() >= 2) {
            OrderPreview.dispatchMoveLine(a, b);
        }
        cir.setReturnValue(true); // swallow: this left press/release pair was ours end to end
    }

    /** The wheel over the RTS panel scrolls its roster instead of zooming the map beneath it. */
    @Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true, remap = true)
    private void tacz_sewv$rtsScroll(double mouseX, double mouseY, double delta, CallbackInfoReturnable<Boolean> cir) {
        if (ZoneViewClient.active()) return;
        if (OrderFlyout.mouseScrolled(mouseX, mouseY, delta) || UnitRibbon.mouseScrolled(mouseX, mouseY, delta)) {
            cir.setReturnValue(true);
            return;
        }
        if (!RtsPanel.enabled()) return;
        tacz_sewv$syncRtsColumn();
        if (RtsPanel.mouseScrolled(mouseX, mouseY, delta, this.width, this.height)) cir.setReturnValue(true);
    }

    /** Screen pixel to world X / Z: the exact inverse of {@link #tacz_sewv$toScreenXZ}, so a drag follows what is drawn. */
    @Unique
    private double tacz_sewv$worldX(double screenX) {
        return this.cameraX + (screenX - this.width / 2.0) * this.screenScale / this.scale;
    }

    @Unique
    private double tacz_sewv$worldZ(double screenY) {
        return this.cameraZ + (screenY - this.height / 2.0) * this.screenScale / this.scale;
    }

    /**
     * Measures Xaero's right-edge button column (visible widgets flush with the right edge) so the panel can sit
     * flush with the screen and step in only where it would actually overlap them.
     */
    @Unique
    private void tacz_sewv$syncRtsColumn() {
        int top = Integer.MAX_VALUE;
        int width = 0;
        for (var child : this.children()) {
            if (child instanceof AbstractWidget widget && widget.visible
                    && widget.getX() + widget.getWidth() >= this.width - 1
                    && widget.getX() >= this.width - 60) {
                top = Math.min(top, widget.getY());
                width = Math.max(width, this.width - widget.getX());
            }
        }
        RtsPanel.setRightColumn(top, width);
    }

    /** Panel toggle / Frontline keys. Never while a text box (Xaero's hop field) has focus. */
    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true, remap = true)
    private void tacz_sewv$rtsKey(int keyCode, int scanCode, int modifiers, CallbackInfoReturnable<Boolean> cir) {
        if (ZoneViewClient.active()) return;
        if (WaypointDrag.active() && keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
            WaypointDrag.cancel();
            cir.setReturnValue(true);
            return;
        }
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE && MarkerPick.armed()) {
            MarkerPick.cancel();
            tacz_sewv$hint("message.tacz_sewv.map.pick.cancelled");
            cir.setReturnValue(true);
            return;
        }
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE && OrderFlyout.escape()) {
            cir.setReturnValue(true);
            return;
        }
        if (this.getFocused() instanceof EditBox) return;
        if (QuickCommandKeybind.MAP_ORDER_QUEUE.matches(keyCode, scanCode)) {
            if (Screen.hasShiftDown() && OrderQueueClient.isOn() && !OrderQueueClient.labels().isEmpty()) {
                OrderQueueClient.skip();
            } else {
                OrderQueueClient.toggle();
            }
            Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(
                    OrderQueueClient.isOn() ? ModSounds.INTERACT_BEEP.get() : ModSounds.INTERACT_BEEP_BACK.get(), 1.0F));
            cir.setReturnValue(true);
            return;
        }
        net.minecraft.client.player.LocalPlayer player = Minecraft.getInstance().player;
        if (player != null && !tacz_sewv$dropdownOpen() && UnitRibbon.keyPressed(keyCode, scanCode,
                Screen.hasShiftDown(), player.level().dimension())) {
            cir.setReturnValue(true);
            return;
        }
        if (!RtsPanel.enabled()) return;
        if (RtsPanel.keyPressed(keyCode, scanCode)) cir.setReturnValue(true);
    }

    /** Map closed: let the server stop pushing Territory state. */
    @Inject(method = "removed", at = @At("HEAD"), remap = true)
    private void tacz_sewv$rtsClosed(CallbackInfo ci) {
        WaypointDrag.cancel();
        MarkerPick.cancel();
        OrderFlyout.close();
        UnitRibbon.hide();
        RtsPanel.onClosed();
        ZoneViewClient.closeView();
    }

    @Inject(method = "render", at = @At("TAIL"), remap = true)
    private void tacz_sewv$drawSpawnZones(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTicks,
                                          CallbackInfo ci) {
        tacz_sewv$syncZoneTools();
        if (!ZoneViewClient.active()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        String dim = mc.level.dimension().location().toString();
        MapProjection project = tacz_sewv$projection();
        int minCx = (int) Math.floor(tacz_sewv$worldX(0)) >> 4;
        int maxCx = (int) Math.floor(tacz_sewv$worldX(this.width)) >> 4;
        int minCz = (int) Math.floor(tacz_sewv$worldZ(0)) >> 4;
        int maxCz = (int) Math.floor(tacz_sewv$worldZ(this.height)) >> 4;
        SpawnZonePainter.drawZones(guiGraphics, project, dim, minCx, maxCx, minCz, maxCz);
        if (ZoneDrawTool.stroking()) {
            ZoneDrawTool.sample(tacz_sewv$worldX(mouseX), tacz_sewv$worldZ(mouseY));
            ZoneDrawTool.Brush brush = ZoneDrawTool.brush();
            SpawnZonePainter.drawStroke(guiGraphics, project, ZoneDrawTool.stroke(),
                    brush.previewKind, brush == ZoneDrawTool.Brush.ERASE);
        }
        SpawnZonePainter.drawLegend(guiGraphics, mc.font, tacz_sewv$leftColumnInset() + 6, this.height,
                this.mouseBlockPosX, this.mouseBlockPosZ, dim);
    }

    @Inject(method = "render", at = @At("TAIL"), remap = true)
    private void tacz_sewv$drawRts(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTicks, CallbackInfo ci) {
        if (!RtsPanel.enabled() || ZoneViewClient.active()) return;
        if (CruisePlot.armed() || GuardPlot.armed() || PathwayPlot.armed()) RtsPanel.cancelTool();
        tacz_sewv$syncRtsColumn();
        RtsPanel.sampleDrag(tacz_sewv$worldX(mouseX), tacz_sewv$worldZ(mouseY));
        RtsPanel.drawOverlay(guiGraphics, this::tacz_sewv$toScreenXZ, this.width, this.height,
                this.mouseBlockPosX, this.mouseBlockPosZ);
        RtsPanel.render(guiGraphics, this.font, this.width, this.height, mouseX, mouseY);
        // The HUD banner is drawn beneath a fullscreen screen; repeat it here so Territory toasts are visible.
        NotificationHudOverlay.drawOver(guiGraphics);
    }

    @Inject(method = "getRightClickOptions", at = @At("RETURN"))
    private void tacz_sewv$orderOptions(CallbackInfoReturnable<ArrayList<RightClickOption>> cir) {
        if (!ClientConfig.mapMarkersEnabled() || ZoneViewClient.active()) return;
        ArrayList<RightClickOption> options = cir.getReturnValue();
        if (options == null) return;

        int selectedCount = MapMarkers.selected().size();
        // Attack-this-unit: only when OWN crews are selected AND exactly one HOSTILE is designated.
        int attackTargetId = selectedCount > 0 ? MapMarkers.selectedHostileTargetId() : -1;

        // Wheel-sorted categories; each opens the flyout. Cancel stays a plain row, as on the wheel.
        UnitOrderOption.MapClick click = new UnitOrderOption.MapClick(this.rightClickX, this.rightClickY,
                this.rightClickZ, this.rightClickDim, attackTargetId);
        List<MapOrderCatalog.Category> cats = MapOrderCatalog.categories(selectedCount, attackTargetId);
        OrderFlyout.prepare(cats, options.size(), click);
        for (MapOrderCatalog.Category cat : cats) {
            options.add(new OrderCategoryOption(options.size(), (GuiMap) (Object) this, cat));
        }
        options.add(new OrderEntryOption(options.size(), (GuiMap) (Object) this,
                MapOrderCatalog.cancel(selectedCount), click));
        ResourceKey<Level> dim = this.rightClickDim;
        if (dim == null && Minecraft.getInstance().player != null) {
            dim = Minecraft.getInstance().player.level().dimension();
        }
        if (dim != null) {
            options.addAll(PathwayPathMenuOptions.all(options.size(), (GuiMap) (Object) this, dim));
        }
    }

    @Inject(method = "render", at = @At("TAIL"), remap = true)
    private void tacz_sewv$drawPlot(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTicks, CallbackInfo ci) {
        if (ZoneViewClient.active()) {
            UnitRibbon.hide();
            OrderFlyout.close();
            if (this.tacz_sewv$confirmButton != null) this.tacz_sewv$confirmButton.visible = false;
            if (this.tacz_sewv$cancelButton != null) this.tacz_sewv$cancelButton.visible = false;
            return;
        }
        // The order-preview overlay draws independently of cruise plotting. Standing orders come
        // straight from the synced markers (so they clear themselves when an order is dismissed or
        // overridden); the live drag is the transient line being laid down right now.
        Minecraft mcPlot = Minecraft.getInstance();
        if (ClientConfig.mapMarkersEnabled() && mcPlot.player != null) {
            ResourceKey<Level> dim = mcPlot.player.level().dimension();
            MapProjection project = tacz_sewv$projection();
            MapOverlayPainter.drawAirportOverlay(guiGraphics, project, dim);
            if (WaypointDrag.active()) WaypointDrag.sample(mouseX, mouseY, tacz_sewv$cursorBlock());
            MapOverlayPainter.drawStandingPreviews(guiGraphics, project, dim);
            if (!CruisePlot.armed() && !GuardPlot.armed() && !PathwayPlot.armed() && !RtsPanel.toolArmed()) {
                List<WaypointHandles.Handle> handles = WaypointDrag.handles(dim);
                MapOverlayPainter.drawWaypointHandles(guiGraphics, project, handles,
                        WaypointDrag.hovered(handles, mouseX, mouseY, project));
            }
            tacz_sewv$drawRibbonAndLegend(guiGraphics, mouseX, mouseY, dim, project);
            if (ClientConfig.MAP_SHOW_COMMAND_DEBUG.get()) {
                MapOverlayPainter.drawBattleFieldOverlay(guiGraphics, project, dim);
            }
            if (this.tacz_sewv$orderDragging && !CruisePlot.armed() && !GuardPlot.armed()
                    && !PathwayPlot.armed() && MapMarkers.selected().size() >= 2) {
                tacz_sewv$drawDragPreview(guiGraphics);
            }
            if (this.tacz_sewv$boxSelecting && !CruisePlot.armed() && !GuardPlot.armed()
                    && !PathwayPlot.armed()) {
                tacz_sewv$drawSelectionBox(guiGraphics, mouseX, mouseY);
            }
            if (!PathwayPlot.armed()) {
                MapOverlayPainter.drawSavedPathways(guiGraphics, project, dim);
            }
        }

        boolean cruiseArmed = CruisePlot.armed();
        boolean guardArmed = GuardPlot.armed();
        boolean pathwayArmed = PathwayPlot.armed();
        boolean armed = cruiseArmed || guardArmed || pathwayArmed;
        boolean buttons = armed || RtsPanel.planPainting(); // Advance Plan painting borrows Confirm / Cancel
        if (this.tacz_sewv$confirmButton != null) this.tacz_sewv$confirmButton.visible = buttons;
        if (this.tacz_sewv$cancelButton != null) this.tacz_sewv$cancelButton.visible = buttons;
        if (!armed) return;

        int color = ClientConfig.parseColor(ClientConfig.COLOR_PMC.get(), 0xFF55FF55);

        if (guardArmed) {
            BlockPos point = GuardPlot.point();
            if (point != null) {
                int[] at = tacz_sewv$toScreen(point);
                guiGraphics.fill(at[0] - 5, at[1] - 5, at[0] + 5, at[1] + 5, 0xFF000000);
                guiGraphics.fill(at[0] - 4, at[1] - 4, at[0] + 4, at[1] + 4, color);
            }
            guiGraphics.drawCenteredString(this.font,
                    Component.translatable("message.tacz_sewv.guard.plotting"),
                    this.width / 2, this.height - 42, 0xFFFFFFFF);
            return;
        }

        if (pathwayArmed) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null && PathwayPlot.dimension() != null
                    && !PathwayPlot.dimension().equals(mc.player.level().dimension())) {
                PathwayPlot.cancel();
                return;
            }
            PathwayPlot.updateHover(mouseX, mouseY, this::tacz_sewv$toScreen, TACZ_SEWV$NODE_PICK_PX);
            PathwayMapRender.Cursor cursor = new PathwayMapRender.Cursor(
                    mouseX, mouseY, this.mouseBlockPosY != TACZ_SEWV$NO_HEIGHT);
            PathwayMapRender.drawPlot(guiGraphics, this.font, this::tacz_sewv$toScreen,
                    PathwayPlot.nodes(), PathwayPlot.selectedIndex(), PathwayPlot.hoverIndex(),
                    color, cursor);
            if (PathwayPlot.editing()) {
                String title = PathwayPlot.pathId();
                int tw = this.font.width(title);
                int tx = this.width / 2;
                int ty = 10;
                guiGraphics.fill(tx - tw / 2 - 6, ty - 2, tx + tw / 2 + 6,
                        ty + this.font.lineHeight + 2, 0xC0000000);
                guiGraphics.drawCenteredString(this.font, title, tx, ty, 0xFFFFFFFF);
            }
            String statusKey = PathwayPlot.editing()
                    ? "message.tacz_sewv.pathway.editing_status"
                    : "message.tacz_sewv.pathway.plotting";
            guiGraphics.drawCenteredString(this.font,
                    Component.translatable(statusKey, PathwayPlot.pathId(), PathwayPlot.nodes().size()),
                    this.width / 2, this.height - 42, 0xFFFFFFFF);
            if (!PathwayPlot.canConfirm()) {
                guiGraphics.drawCenteredString(this.font,
                        Component.translatable("message.tacz_sewv.pathway.need_nodes"),
                        this.width / 2, this.height - 54, 0xFFAAAAAA);
            }
            return;
        }

        List<BlockPos> nodes = CruisePlot.nodes();
        for (int i = 0; i < nodes.size(); i++) {
            int[] from = tacz_sewv$toScreen(nodes.get(i));
            int[] to = tacz_sewv$toScreen(nodes.get((i + 1) % nodes.size()));
            if (nodes.size() > 1) MapOverlayPainter.leg(guiGraphics, from, to, color);
        }
        for (int i = 0; i < nodes.size(); i++) {
            int[] at = tacz_sewv$toScreen(nodes.get(i));
            guiGraphics.fill(at[0] - 4, at[1] - 4, at[0] + 4, at[1] + 4, 0xFF000000);
            guiGraphics.fill(at[0] - 3, at[1] - 3, at[0] + 3, at[1] + 3, color);
            guiGraphics.drawString(this.font, String.valueOf(i + 1), at[0] + 5, at[1] - 4, color);
        }

        guiGraphics.drawCenteredString(this.font,
                Component.translatable("message.tacz_sewv.cruise.plotting", nodes.size()),
                this.width / 2, this.height - 42, 0xFFFFFFFF);
    }

    /**
     * Height for a plotted node: the map's surface guess, or the player's own Y where the map has
     * none. Never the 32767 sentinel — the drive goal paths TO this position, and a node at y=0
     * would aim the route through bedrock.
     */
    @Unique
    private void tacz_sewv$handlePlotClick(int button, double mouseX, double mouseY,
                                           CallbackInfoReturnable<Boolean> cir) {
        int sx = (int) Math.round(mouseX);
        int sy = (int) Math.round(mouseY);
        PathwayPlot.ScreenProject project = this::tacz_sewv$toScreen;

        if (GuardPlot.armed()) {
            if (button == 0) {
                GuardPlot.set(new BlockPos(this.mouseBlockPosX, tacz_sewv$nodeY(), this.mouseBlockPosZ));
            } else if (button == 1) {
                GuardPlot.clearPoint();
            }
            cir.setReturnValue(true);
            return;
        }

        if (PathwayPlot.armed()) {
            if (button == 0) {
                PathwayPlot.pickOrAddScreen(
                        new BlockPos(this.mouseBlockPosX, tacz_sewv$nodeY(), this.mouseBlockPosZ),
                        sx, sy, project, TACZ_SEWV$NODE_PICK_PX);
            } else if (button == 1) {
                PathwayPlot.removeAtScreen(sx, sy, project, TACZ_SEWV$NODE_PICK_PX);
            }
            cir.setReturnValue(true);
            return;
        }

        if (CruisePlot.armed()) {
            if (button == 0) {
                CruisePlot.add(new BlockPos(this.mouseBlockPosX, tacz_sewv$nodeY(), this.mouseBlockPosZ));
            } else if (button == 1) {
                CruisePlot.removeAtScreen(sx, sy, project, TACZ_SEWV$NODE_PICK_PX);
            }
            cir.setReturnValue(true);
        }
    }

    /** True while any Xaero menu is up — the right-click order menu, or the waypoint/player toggles. */
    @Unique
    private boolean tacz_sewv$dropdownOpen() {
        return this.rightClickMenu != null || this.waypointMenu || this.playersMenu;
    }

    /** Unit ribbon, legend and order flyout, in that order so the flyout sits on top. */
    @Unique
    private void tacz_sewv$drawRibbonAndLegend(GuiGraphics g, int mouseX, int mouseY, ResourceKey<Level> dim,
                                               MapProjection project) {
        boolean plotting = CruisePlot.armed() || GuardPlot.armed() || PathwayPlot.armed();
        boolean tool = RtsPanel.toolArmed() || ZoneDrawTool.armed();
        boolean rtsOpen = RtsPanel.expanded();
        int right = Math.max(tacz_sewv$rightColumnInset(), rtsOpen ? RtsPanel.reservedRight(this.width, this.height) : 0) + 4;
        if (rtsOpen || plotting || tool || tacz_sewv$dropdownOpen()) {
            UnitRibbon.hide();
        } else {
            UnitRibbon.View view = new UnitRibbon.View(tacz_sewv$worldX(0), tacz_sewv$worldX(this.width),
                    tacz_sewv$worldZ(0), tacz_sewv$worldZ(this.height), this.cameraX, this.cameraZ, this.scale, dim);
            UnitRibbon.render(g, this.font, mouseX, mouseY, this.width, this.height,
                    tacz_sewv$leftColumnInset() + 8, right + 4, view);
            VehicleMarker jump = UnitRibbon.takeJump();
            if (jump != null) {
                this.cameraDestination = new int[]{(int) Math.floor(jump.x()), (int) Math.floor(jump.z())};
                attachedCamera = false;
            }
        }
        boolean overHandle = !WaypointDrag.active()
                && WaypointDrag.hovered(WaypointDrag.handles(dim), mouseX, mouseY, project) != null;
        MapLegend.State state = new MapLegend.State(WaypointDrag.active(), overHandle, OrderFlyout.active(),
                OrderFlyout.hoveringValue(mouseX, mouseY), plotting, CruisePlot.armed(),
                UnitRibbon.hoveringUnit(mouseX, mouseY), MapMarkers.selected().size(),
                OrderQueueClient.isOn(), !OrderQueueClient.labels().isEmpty(), UnitRibbon.shown());
        int legendBottom = this.height - UnitRibbon.reserved() - (plotting ? 56 : 0);
        int legendTop = MapLegend.render(g, this.font, this.width - right, legendBottom, state);
        if (!rtsOpen) MapQueuePanel.render(g, this.font, this.width - right, legendTop);

        OrderFlyout.Menu menu = null;
        if (this.rightClickMenu != null && !this.rightClickMenu.isClosed()) {
            menu = new OrderFlyout.Menu(this.rightClickMenu.getXWithOffset(), this.rightClickMenu.getRenderYWithOffset(),
                    this.rightClickMenu.getWidth(), ((AccessorDropDownWidget) this.rightClickMenu).tacz_sewv$scroll());
        }
        OrderFlyout.render(g, this.font, mouseX, mouseY, this.width, this.height, menu);
    }

    @Unique
    private BlockPos tacz_sewv$cursorBlock() {
        return new BlockPos(this.mouseBlockPosX, tacz_sewv$nodeY(), this.mouseBlockPosZ);
    }

    @Unique
    private int tacz_sewv$nodeY() {
        if (this.mouseBlockPosY != TACZ_SEWV$NO_HEIGHT) return this.mouseBlockPosY;
        Minecraft mc = Minecraft.getInstance();
        return mc.player == null ? 64 : mc.player.getBlockY();
    }

    /**
     * World XZ to screen pixels. The map's own maths is in window pixels ({@code scale} is a
     * window-pixel zoom), so the GUI-space answer divides by the GUI scale factor — the same
     * {@code screenScale} the map divides by when it sets up its own transform.
     */
    @Unique
    private int[] tacz_sewv$toScreen(BlockPos pos) {
        return tacz_sewv$toScreenXZ(pos.getX() + 0.5, pos.getZ() + 0.5);
    }

    /** World XZ (continuous, e.g. an entity position) to screen pixels — the same maths as toScreen. */
    @Unique
    private int[] tacz_sewv$toScreenXZ(double wx, double wz) {
        double px = (wx - this.cameraX) * this.scale / this.screenScale;
        double pz = (wz - this.cameraZ) * this.scale / this.screenScale;
        return new int[]{(int) Math.round(this.width / 2.0 + px), (int) Math.round(this.height / 2.0 + pz)};
    }

    /** The map's camera for the shared overlay painters — the same maths as {@link #tacz_sewv$toScreenXZ}. */
    @Unique
    private MapProjection tacz_sewv$projection() {
        return new FlatMapProjection(this.cameraX, this.cameraZ, this.scale / this.screenScale,
                this.width, this.height);
    }

    /** The line being laid down right now: A→B with a pip at each unit's arc-length destination. */
    @Unique
    private void tacz_sewv$drawDragPreview(GuiGraphics guiGraphics) {
        int n = MapMarkers.selected().size();
        Vec3 a = new Vec3(this.tacz_sewv$dragAx + 0.5, this.tacz_sewv$dragAy, this.tacz_sewv$dragAz + 0.5);
        Vec3 b = new Vec3(this.mouseBlockPosX + 0.5, tacz_sewv$nodeY(), this.mouseBlockPosZ + 0.5);
        int color = OrderPreview.lowAlpha(ClientConfig.parseColor(ClientConfig.COLOR_PMC.get(), 0xFF55FF55));

        int[] sa = tacz_sewv$toScreenXZ(a.x, a.z);
        int[] sb = tacz_sewv$toScreenXZ(b.x, b.z);
        OrderPreview.dashedLine(guiGraphics, sa[0], sa[1], sb[0], sb[1], color);
        for (Vec3 p : OrderPreview.arcLengthPoints(a, b, n)) {
            int[] sp = tacz_sewv$toScreenXZ(p.x, p.z);
            OrderPreview.node(guiGraphics, sp[0], sp[1], color);
        }
        guiGraphics.drawString(this.font, String.valueOf(n), sb[0] + 6, sb[1] - 4, color);
    }

    /**
     * Adds every OWN unit inside the drawn box to the selection. World bounds run from point A to the
     * cursor's block; the pixel check against the release cursor is what tells a real box from a mere
     * middle-click (below it this no-ops). Only the map's own
     * dimension counts, and {@link MapMarkers#addSelected} silently ignores anything not yours.
     */
    @Unique
    private void tacz_sewv$applyBoxSelection(double mouseX, double mouseY) {
        int[] a = tacz_sewv$toScreenXZ(this.tacz_sewv$boxAx + 0.5, this.tacz_sewv$boxAz + 0.5);
        if (Math.hypot(mouseX - a[0], mouseY - a[1]) < TACZ_SEWV$BOX_MIN_PX) return; // a click, not a box

        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        ResourceKey<Level> dim = mc.player.level().dimension();

        double minX = Math.min(this.tacz_sewv$boxAx, this.mouseBlockPosX);
        double maxX = Math.max(this.tacz_sewv$boxAx, this.mouseBlockPosX);
        double minZ = Math.min(this.tacz_sewv$boxAz, this.mouseBlockPosZ);
        double maxZ = Math.max(this.tacz_sewv$boxAz, this.mouseBlockPosZ);
        int caught = 0;
        for (VehicleMarker marker : MapMarkers.markers()) {
            if (!dim.equals(marker.dimension())) continue;
            if (marker.x() >= minX && marker.x() <= maxX && marker.z() >= minZ && marker.z() <= maxZ
                    && MapMarkers.addSelected(marker)) {
                caught++;
            }
        }
        if (caught > 0) tacz_sewv$hint("message.tacz_sewv.map.boxed", MapMarkers.selected().size());
    }

    /** The live rectangle while middle-dragging: point A anchored to the world, the far corner at the cursor. */
    @Unique
    private void tacz_sewv$drawSelectionBox(GuiGraphics guiGraphics, int mouseX, int mouseY) {
        int[] a = tacz_sewv$toScreenXZ(this.tacz_sewv$boxAx + 0.5, this.tacz_sewv$boxAz + 0.5);
        int x1 = Math.min(a[0], mouseX), x2 = Math.max(a[0], mouseX);
        int y1 = Math.min(a[1], mouseY), y2 = Math.max(a[1], mouseY);
        int color = OrderPreview.lowAlpha(ClientConfig.parseColor(ClientConfig.COLOR_PMC.get(), 0xFF55FF55));
        guiGraphics.fill(x1, y1, x2, y2, (color & 0x00FFFFFF) | 0x22000000); // faint interior tint
        guiGraphics.fill(x1, y1, x2, y1 + 1, color);                          // top
        guiGraphics.fill(x1, y2 - 1, x2, y2, color);                          // bottom
        guiGraphics.fill(x1, y1, x1 + 1, y2, color);                          // left
        guiGraphics.fill(x2 - 1, y1, x2, y2, color);                          // right
    }

    @Unique
    private static void tacz_sewv$hint(String key, Object... args) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.displayClientMessage(Component.translatable(key, args).withStyle(ChatFormatting.GREEN), true);
        }
    }
}
