package com.neoalive.tacz_sewv.client.gui;

import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

import javax.annotation.Nullable;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.phys.AABB;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.airport.AirportClearance;
import com.neoalive.tacz_sewv.airport.RunwaySlots;
import com.neoalive.tacz_sewv.client.AirportPreview;
import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketAirportAction;

/**
 * PMC runway editor in the vanilla container style.
 *
 * <p>The diagram is a preview of one thing: {@link AirportClearance#evaluate} is pure geometry with no
 * world reads, so the client runs the very check the server will run and draws the resulting
 * segmentation live while a slider moves. Only the world scans (obstructions, the approach) need the
 * round trip, which is what Check Clearance is for.
 */
public class AirportScreen extends Screen {

    private static final ResourceLocation TEXTURE = new ResourceLocation(TaczSewv.MODID, "textures/gui/runway.png");
    private static final int PANEL_W = 248;
    private static final int PANEL_H = 230;

    // Diagram well inner area, and the strip lanes inside it.
    private static final int DIAG_X = 8;
    private static final int DIAG_Y = 125;
    private static final int DIAG_W = 208;
    private static final int DIAG_H = 40;
    private static final int LANE_Y = 130;
    private static final int LANE_H = 30;

    private final BlockPos pos;
    private int x1;
    private int z1;
    private int x2;
    private int z2;
    private boolean cleared;
    private AirportClearance.Status status;
    @Nullable private BlockPos blocker;
    /** Cleared footprint size for the status line; not {@code width}/{@code height}, which are Screen's. */
    private int stripLength;
    private int stripWidth;
    /** How many aircraft the strip can park. Derived from its size; never configured. */
    private int capacity;
    /** Segmentation, per runway. Percent of the strip's length; see {@link RunwaySlots}. */
    private int slotPercent;
    private int bufferPercent;
    private int extraPercent;
    /** Which end of the strip parking starts from, mirrored to/from the runway block entity. */
    private boolean fromHighEnd;

    /**
     * Static and not cleared on close: the preview is a survey aid, used by walking the strip with the
     * box drawn while the GUI is shut. Toggling the button again turns it off (see {@link AirportPreview}).
     */
    private static boolean preview;

    /** X1, Z1, X2, Z2 in that order. */
    private EditBox[] boxes = new EditBox[0];

    /** The local answer, recomputed whenever an input changes rather than every frame. */
    @Nullable private AirportClearance.Result plan;

    private int left;
    private int top;
    private Button deployButton;
    private String[] trafficDraft;

    public AirportScreen(BlockPos pos, int x1, int z1, int x2, int z2, boolean cleared,
                         AirportClearance.Status status, @Nullable BlockPos blocker,
                         int stripLength, int stripWidth, int capacity,
                         float slotFactor, float bufferFactor, float extraFactor,
                         boolean fromHighEnd) {
        super(Component.translatable("gui.tacz_sewv.airport.title"));
        this.pos = pos;
        this.x1 = x1;
        this.z1 = z1;
        this.x2 = x2;
        this.z2 = z2;
        this.cleared = cleared;
        this.status = status == null ? AirportClearance.Status.NONE : status;
        this.blocker = blocker;
        this.stripLength = stripLength;
        this.stripWidth = stripWidth;
        this.capacity = capacity;
        this.slotPercent = Math.round(slotFactor * 100.0F);
        this.bufferPercent = Math.round(bufferFactor * 100.0F);
        this.extraPercent = Math.round(extraFactor * 100.0F);
        this.fromHighEnd = fromHighEnd;
    }

    // --- Layout -------------------------------------------------------------

    @Override
    protected void init() {
        this.left = (this.width - PANEL_W) / 2;
        this.top = (this.height - PANEL_H) / 2;
        int x0 = this.left;
        int y0 = this.top;

        this.boxes = new EditBox[]{
                field(x0 + 23, y0 + 19, this.x1),
                field(x0 + 142, y0 + 19, this.z1),
                field(x0 + 23, y0 + 37, this.x2),
                field(x0 + 142, y0 + 37, this.z2)};

        addRenderableWidget(new PercentSlider(x0 + 7, y0 + 56, "gui.tacz_sewv.airport.slot_size",
                () -> this.slotPercent, v -> this.slotPercent = v, 2, 50));
        addRenderableWidget(new PercentSlider(x0 + 7, y0 + 78, "gui.tacz_sewv.airport.slot_buffer",
                () -> this.bufferPercent, v -> this.bufferPercent = v, 0, 20));
        addRenderableWidget(new PercentSlider(x0 + 7, y0 + 100, "gui.tacz_sewv.airport.extra_takeoff",
                () -> this.extraPercent, v -> this.extraPercent = v, 0, 50));

        addRenderableWidget(Button.builder(Component.empty(), b -> {
                    preview = !preview;
                    b.setTooltip(previewTooltip());
                    syncPreview();
                })
                .bounds(x0 + 221, y0 + 124, 20, 20)
                .tooltip(previewTooltip())
                .build());
        addRenderableWidget(Button.builder(Component.empty(), b -> {
                    this.fromHighEnd = !this.fromHighEnd;
                    invalidate();
                    refreshPlan();
                    syncPreview();
                })
                .bounds(x0 + 221, y0 + 146, 20, 20)
                .tooltip(Tooltip.create(Component.translatable("gui.tacz_sewv.airport.flip_start")))
                .build());

        addRenderableWidget(Button.builder(Component.translatable("gui.tacz_sewv.airport.check"),
                        b -> send(PacketAirportAction.ACTION_CHECK))
                .bounds(x0 + 7, y0 + 180, 115, 20).build());
        this.deployButton = addRenderableWidget(Button.builder(Component.translatable("gui.tacz_sewv.airport.deploy"),
                        b -> send(PacketAirportAction.ACTION_DEPLOY))
                .bounds(x0 + 126, y0 + 180, 115, 20).build());
        this.deployButton.active = this.cleared;
        addRenderableWidget(Button.builder(Component.translatable("gui.tacz_sewv.runway.traffic"), b -> {
            trafficDraft = java.util.Arrays.stream(this.boxes).map(EditBox::getValue).toArray(String[]::new);
            this.minecraft.setScreen(new AirportTrafficScreen(this, this.pos));
        }).bounds(x0 + 167, y0 + 3, 74, 15).build());
        if (trafficDraft != null) {
            boolean wasCleared = this.cleared;
            var oldStatus = this.status;
            var oldBlocker = this.blocker;
            for (int i = 0; i < this.boxes.length; i++) this.boxes[i].setValue(trafficDraft[i]);
            trafficDraft = null;
            this.cleared = wasCleared;
            this.status = oldStatus;
            this.blocker = oldBlocker;
        }

        refreshPlan();
        syncPreview();
    }

    private static Tooltip previewTooltip() {
        return Tooltip.create(Component.translatable(
                        preview ? "gui.tacz_sewv.airport.preview.on" : "gui.tacz_sewv.airport.preview.off")
                .append("\n").append(Component.translatable("gui.tacz_sewv.airport.preview.note")));
    }

    private EditBox field(int x, int y, int value) {
        EditBox box = new EditBox(this.font, x, y, 98, 14, Component.empty());
        box.setMaxLength(12);
        box.setValue(Integer.toString(value));
        // Responder last: setValue fires it, and a screen that un-cleared its own runway while filling
        // in the numbers the server just sent would open showing Deploy greyed out.
        box.setResponder(s -> {
            invalidate();
            refreshPlan();
            syncPreview();
        });
        addRenderableWidget(box);
        return box;
    }

    /** Vanilla slider over an integer percent range. */
    private final class PercentSlider extends AbstractSliderButton {
        private final String key;
        private final IntSupplier get;
        private final IntConsumer set;
        private final int min;
        private final int max;

        PercentSlider(int x, int y, String key, IntSupplier get, IntConsumer set, int min, int max) {
            super(x, y, 234, 20, Component.empty(), (get.getAsInt() - min) / (double) (max - min));
            this.key = key;
            this.get = get;
            this.set = set;
            this.min = min;
            this.max = max;
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            setMessage(Component.translatable(this.key).append(": " + this.get.getAsInt() + "%"));
        }

        @Override
        protected void applyValue() {
            int v = this.min + (int) Math.round(this.value * (this.max - this.min));
            if (v == this.get.getAsInt()) return;
            this.set.accept(v);
            invalidate();
            refreshPlan();
            syncPreview();
        }
    }

    @Override
    public void tick() {
        for (EditBox box : this.boxes) box.tick();
        if (this.deployButton != null) this.deployButton.active = this.cleared;
    }

    // --- State --------------------------------------------------------------

    /** Any edit un-clears the strip: the cached clearance describes the previous definition. */
    private void invalidate() {
        this.cleared = false;
        this.status = AirportClearance.Status.NONE;
        this.blocker = null;
    }

    /** Re-run the geometry half of the check locally. No world reads, so this is free. */
    private void refreshPlan() {
        if (!readBoxes()) {
            this.plan = null;
            return;
        }
        this.plan = AirportClearance.evaluate(
                new BlockPos(this.x1, this.pos.getY(), this.z1),
                new BlockPos(this.x2, this.pos.getY(), this.z2),
                this.pos.getY(),
                AirportClearance.Rules.forRunway(this.slotPercent / 100.0,
                        this.bufferPercent / 100.0, this.extraPercent / 100.0),
                this.fromHighEnd);
    }

    private boolean readBoxes() {
        if (this.boxes.length < 4) return false;
        try {
            this.x1 = Integer.parseInt(this.boxes[0].getValue().trim());
            this.z1 = Integer.parseInt(this.boxes[1].getValue().trim());
            this.x2 = Integer.parseInt(this.boxes[2].getValue().trim());
            this.z2 = Integer.parseInt(this.boxes[3].getValue().trim());
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** Corners and segmentation travel together: a check is of one whole runway definition. */
    private void send(int action) {
        if (!readBoxes()) return;
        NetworkHandler.CHANNEL.sendToServer(new PacketAirportAction(
                this.pos, this.x1, this.z1, this.x2, this.z2, action,
                this.slotPercent / 100.0F, this.bufferPercent / 100.0F, this.extraPercent / 100.0F,
                this.fromHighEnd));
    }

    private void syncPreview() {
        if (!preview || !readBoxes()) {
            AirportPreview.clear();
            return;
        }
        int minX = Math.min(this.x1, this.x2);
        int maxX = Math.max(this.x1, this.x2);
        int minZ = Math.min(this.z1, this.z2);
        int maxZ = Math.max(this.z1, this.z2);
        long area = (long) (maxX - minX + 1) * (long) (maxZ - minZ + 1);
        int maxArea = SewvConfig.AIRPORT_MAX_AREA_BLOCKS.get();
        float r;
        float g;
        float b;
        if (area > maxArea) {
            r = 1.0f; g = 0.2f; b = 0.2f;
        } else if (area > maxArea / 8L) {
            r = 1.0f; g = 0.75f; b = 0.15f;
        } else {
            r = 0.2f; g = 0.9f; b = 0.3f;
        }
        int airY = this.pos.getY() + 1;
        AirportPreview.set(this.pos,
                new AABB(minX, airY, minZ, maxX + 1, airY + 1, maxZ + 1),
                this.blocker,
                r, g, b);
        AirportPreview.setSlotStart(slotStartBox(minX, maxX, minZ, maxZ, airY));
    }

    /**
     * The parking-slot region of the strip, trimmed off the takeoff/landing run at the far end —
     * same box the diagram already draws flat, in the world. Only meaningful once the local plan
     * has real slots to measure; before that (or once the shape is invalid) there is nothing to show.
     */
    @Nullable
    private AABB slotStartBox(int minX, int maxX, int minZ, int maxZ, int airY) {
        AirportClearance.Result p = this.plan;
        if (p == null || p.status() != AirportClearance.Status.OK || p.slots() == null) return null;
        double takeoff = p.slots().takeoffBuffer();
        boolean longIsX = (maxX - minX) >= (maxZ - minZ);
        if (longIsX) {
            return this.fromHighEnd
                    ? new AABB(minX + takeoff, airY, minZ, maxX + 1, airY + 1, maxZ + 1)
                    : new AABB(minX, airY, minZ, maxX + 1 - takeoff, airY + 1, maxZ + 1);
        }
        return this.fromHighEnd
                ? new AABB(minX, airY, minZ + takeoff, maxX + 1, airY + 1, maxZ + 1)
                : new AABB(minX, airY, minZ, maxX + 1, airY + 1, maxZ + 1 - takeoff);
    }

    @Override
    public void onClose() {
        syncPreview(); // keep whatever the toggle says; closing is not turning it off
        super.onClose();
    }

    // --- Render -------------------------------------------------------------

    /** No world dim: the strip being surveyed stays visible behind the panel. */
    @Override
    public void renderBackground(GuiGraphics g) {
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int x0 = this.left;
        int y0 = this.top;
        VanillaGui.panel(g, TEXTURE, x0, y0, PANEL_W, PANEL_H);

        g.drawString(this.font, this.title, x0 + 8, y0 + 6, VanillaGui.LABEL, false);

        String[] labels = {"X1", "Z1", "X2", "Z2"};
        for (int i = 0; i < 4; i++) {
            g.drawString(this.font, labels[i], x0 + (i % 2 == 0 ? 8 : 127), y0 + 22 + (i / 2) * 18,
                    VanillaGui.LABEL, false);
        }

        renderDiagram(g);
        renderLegend(g);
        renderStatus(g);

        super.render(g, mouseX, mouseY, partialTick);

        int eyeU = preview ? VanillaGui.ICON_EYE_OPEN_U : VanillaGui.ICON_EYE_SHUT_U;
        VanillaGui.icon(g, eyeU, VanillaGui.ICON_GLYPH_V, x0 + 223, y0 + 126);
        VanillaGui.icon(g, VanillaGui.ICON_FLIP_U, VanillaGui.ICON_GLYPH_V, x0 + 223, y0 + 148);

        if (VanillaGui.inside(mouseX, mouseY, x0 + 7, y0 + 124, 210, 42)) {
            AirportClearance.Result p = this.plan;
            if (p != null && p.slots() != null) {
                RunwaySlots s = p.slots();
                g.renderTooltip(this.font, Component.translatable("gui.tacz_sewv.airport.diagram.legend",
                        s.capacity(), s.slotLength(), s.bufferLength(),
                        (int) Math.round(s.takeoffBuffer()), s.length(), s.width()), mouseX, mouseY);
            }
        }
    }

    /**
     * The strip from above, to scale along its length: parking slots, the gaps between them and the
     * reserved run at the far end that every landing touches down into and every departure
     * accelerates down. Drawn from the same {@link RunwaySlots} the server will cut.
     */
    private void renderDiagram(GuiGraphics g) {
        int dx = this.left + DIAG_X;
        int dy = this.top + DIAG_Y;
        int laneY = this.top + LANE_Y;
        VanillaGui.tile(g, VanillaGui.PAVEMENT_U, VanillaGui.TILE_V, dx, dy, DIAG_W, DIAG_H);

        AirportClearance.Result p = this.plan;
        if (p == null || p.slots() == null) {
            // Say why here rather than only after a Check: the shape gates need no world reads.
            Component why = p == null
                    ? Component.translatable("gui.tacz_sewv.airport.diagram.no_shape")
                    : describe(p.status(), p.length(), p.width(), 0, null);
            if (why != null) {
                List<FormattedCharSequence> lines = this.font.split(why, DIAG_W - 8);
                int ty = dy + DIAG_H / 2 - lines.size() * 9 / 2;
                for (FormattedCharSequence line : lines.subList(0, Math.min(3, lines.size()))) {
                    g.drawString(this.font, line, dx + (DIAG_W - this.font.width(line)) / 2, ty, VanillaGui.BAD, true);
                    ty += 9;
                }
            }
            return;
        }

        RunwaySlots slots = p.slots();
        double scale = DIAG_W / (double) Math.max(1, slots.length());
        int right = dx + DIAG_W;

        int runStart = dx + (int) Math.round(slots.usableLength() * scale);
        if (right > runStart) {
            VanillaGui.tile(g, VanillaGui.RUN_U, VanillaGui.TILE_V, runStart, laneY, right - runStart, LANE_H);
        }

        int midY = laneY + LANE_H / 2;
        for (int x = dx + VanillaGui.THRESHOLD_W + 2; x < runStart; x += VanillaGui.DASH_W) {
            VanillaGui.sprite(g, VanillaGui.DASH_U, VanillaGui.TILE_V, Math.min(VanillaGui.DASH_W, runStart - x), 1, x, midY);
        }

        for (RunwaySlots.Slot slot : slots.slots()) {
            double start = slot.index() * (double) (slots.slotLength() + slots.bufferLength());
            int sx = dx + (int) Math.round(start * scale);
            int ex = dx + (int) Math.round((start + slots.slotLength()) * scale);
            if (ex <= sx + 1) ex = sx + 2;
            VanillaGui.nineSlice(g, VanillaGui.SLOT_U, VanillaGui.TILE_V, sx, laneY, ex - sx, LANE_H);
            String tag = Integer.toString(slot.index() + 1);
            if (ex - sx >= this.font.width(tag) + 6) {
                g.drawString(this.font, tag, (sx + ex - this.font.width(tag)) / 2 + 1, midY - 4, VanillaGui.NEUTRAL, true);
            }
        }

        VanillaGui.sprite(g, VanillaGui.THRESHOLD_U, VanillaGui.TILE_V, VanillaGui.THRESHOLD_W, VanillaGui.THRESHOLD_H,
                dx + 1, laneY);
        VanillaGui.sprite(g, VanillaGui.ARROW_U, VanillaGui.TILE_V, VanillaGui.ARROW_SIZE, VanillaGui.ARROW_SIZE,
                right - VanillaGui.ARROW_SIZE - 1, midY - 3);
    }

    private void renderLegend(GuiGraphics g) {
        AirportClearance.Result p = this.plan;
        if (p == null || p.slots() == null) return;
        RunwaySlots s = p.slots();
        g.drawString(this.font, I18n.get("gui.tacz_sewv.airport.legend.slots", s.capacity()),
                this.left + 8, this.top + 169, VanillaGui.LABEL, false);
        String size = s.length() + " x " + s.width();
        g.drawString(this.font, size, this.left + 240 - this.font.width(size), this.top + 169, VanillaGui.LABEL, false);
    }

    private void renderStatus(GuiGraphics g) {
        Component line = statusLine();
        if (line == null) return;
        int color = this.status == AirportClearance.Status.OK ? VanillaGui.OK : VanillaGui.BAD;
        List<FormattedCharSequence> lines = this.font.split(line, 228);
        for (int i = 0; i < Math.min(2, lines.size()); i++) {
            g.drawString(this.font, lines.get(i), this.left + 10, this.top + 205 + i * 9, color, true);
        }
    }

    @Nullable
    private Component statusLine() {
        return describe(this.status, this.stripLength, this.stripWidth, this.capacity, this.blocker);
    }

    /** One wording for a verdict, whether the server sent it or the client worked it out. */
    @Nullable
    private Component describe(AirportClearance.Status st, int length, int width, int capacity,
                               @Nullable BlockPos blocker) {
        return switch (st) {
            case NONE -> null;
            case OK -> Component.translatable("gui.tacz_sewv.airport.status.ok",
                    length, width, capacity);
            case ASPECT -> Component.translatable("gui.tacz_sewv.airport.status.aspect",
                    SewvConfig.AIRPORT_MIN_ASPECT_RATIO.get());
            case TOO_SHORT -> Component.translatable("gui.tacz_sewv.airport.status.too_short",
                    length, SewvConfig.AIRPORT_MIN_LENGTH_BLOCKS.get());
            case TOO_LARGE -> Component.translatable("gui.tacz_sewv.airport.status.too_large",
                    (long) length * (long) width, SewvConfig.AIRPORT_MAX_AREA_BLOCKS.get());
            case OBSTRUCTED -> blocker == null
                    ? Component.translatable("gui.tacz_sewv.airport.status.obstructed", 0, 0, 0)
                    : Component.translatable("gui.tacz_sewv.airport.status.obstructed",
                            blocker.getX(), blocker.getY(), blocker.getZ());
            case NOT_POOLED -> Component.translatable("gui.tacz_sewv.airport.status.not_pooled");
        };
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
