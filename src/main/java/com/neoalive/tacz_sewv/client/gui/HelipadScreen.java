package com.neoalive.tacz_sewv.client.gui;

import javax.annotation.Nullable;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.airport.HelipadClearance;
import com.neoalive.tacz_sewv.client.AirportPreview;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketHelipadAction;

/**
 * Helipad panel in the vanilla container style: the cached clearance verdict, whether a helicopter
 * is snapped to the pad, Check Clearance and a world preview of the reserved volume.
 */
public class HelipadScreen extends Screen {

    private static final ResourceLocation TEXTURE = new ResourceLocation(TaczSewv.MODID, "textures/gui/helipad.png");
    private static final int PANEL_W = 224;
    private static final int PANEL_H = 97;
    private static final int TEXT_W = 184;

    /** Static like the runway preview: a survey aid meant to stay on while the GUI is shut. */
    private static boolean preview;

    private final BlockPos pos;
    private boolean cleared;
    private HelipadClearance.Status status;
    @Nullable private BlockPos blocker;
    private boolean occupied;

    private int left;
    private int top;

    public HelipadScreen(BlockPos pos, boolean cleared, HelipadClearance.Status status,
                         @Nullable BlockPos blocker, boolean occupied) {
        super(Component.translatable("gui.tacz_sewv.helipad.title"));
        this.pos = pos;
        this.cleared = cleared;
        this.status = status;
        this.blocker = blocker;
        this.occupied = occupied;
    }

    /** A fresh server verdict for the pad this screen is showing. */
    public void update(boolean cleared, HelipadClearance.Status status, @Nullable BlockPos blocker,
                       boolean occupied) {
        this.cleared = cleared;
        this.status = status;
        this.blocker = blocker;
        this.occupied = occupied;
        syncPreview();
    }

    public BlockPos pos() {
        return this.pos;
    }

    @Override
    protected void init() {
        this.left = (this.width - PANEL_W) / 2;
        this.top = (this.height - PANEL_H) / 2;
        addRenderableWidget(Button.builder(previewLabel(), b -> {
                    preview = !preview;
                    b.setMessage(previewLabel());
                    syncPreview();
                })
                .bounds(this.left + 7, this.top + 70, 103, 20)
                .tooltip(Tooltip.create(Component.translatable("gui.tacz_sewv.helipad.note")))
                .build());
        addRenderableWidget(Button.builder(Component.translatable("gui.tacz_sewv.airport.check"),
                        b -> NetworkHandler.CHANNEL.sendToServer(new PacketHelipadAction(this.pos)))
                .bounds(this.left + 114, this.top + 70, 103, 20)
                .build());
        syncPreview();
    }

    private static Component previewLabel() {
        return Component.translatable(preview ? "gui.tacz_sewv.airport.preview.on" : "gui.tacz_sewv.airport.preview.off");
    }

    private void syncPreview() {
        if (!preview) {
            AirportPreview.clear();
            return;
        }
        // Green once cleared, red with the offending block when blocked, amber before any check.
        float r = 1.0f;
        float g = 0.75f;
        float b = 0.15f;
        if (this.cleared) {
            r = 0.2f; g = 0.9f; b = 0.3f;
        } else if (this.blocker != null) {
            r = 1.0f; g = 0.2f; b = 0.2f;
        }
        AirportPreview.set(this.pos, HelipadClearance.volume(this.pos), this.blocker, r, g, b);
    }

    @Override
    public void renderBackground(GuiGraphics g) {
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int x0 = this.left;
        int y0 = this.top;
        VanillaGui.panel(g, TEXTURE, x0, y0, PANEL_W, PANEL_H);
        g.drawString(this.font, this.title, x0 + 8, y0 + 6, VanillaGui.LABEL, false);

        boolean obstructed = !this.cleared && this.status == HelipadClearance.Status.OBSTRUCTED;
        int iconU = this.cleared ? VanillaGui.ICON_OK_U : obstructed ? VanillaGui.ICON_BAD_U : VanillaGui.ICON_UNKNOWN_U;
        VanillaGui.icon(g, iconU, 0, x0 + 10, y0 + 21);
        String verdict = clearanceLine().getString();
        int verdictColor = this.cleared ? VanillaGui.OK : obstructed ? VanillaGui.BAD : VanillaGui.WARN;
        g.drawString(this.font, VanillaGui.clip(this.font, verdict, TEXT_W), x0 + 30, y0 + 25, verdictColor, true);

        if (this.occupied) {
            VanillaGui.icon(g, VanillaGui.ICON_PAD_BUSY_U, VanillaGui.ICON_PAD_BUSY_V, x0 + 10, y0 + 46);
        } else {
            VanillaGui.icon(g, VanillaGui.ICON_PAD_FREE_U, VanillaGui.ICON_PAD_FREE_V, x0 + 10, y0 + 46);
        }
        String label = Component.translatable("gui.tacz_sewv.helipad.occupancy").getString() + " ";
        g.drawString(this.font, label, x0 + 30, y0 + 50, VanillaGui.NEUTRAL, true);
        g.drawString(this.font,
                Component.translatable(this.occupied ? "gui.tacz_sewv.helipad.occupied" : "gui.tacz_sewv.helipad.free"),
                x0 + 30 + this.font.width(label), y0 + 50, this.occupied ? VanillaGui.WARN : VanillaGui.OK, true);

        super.render(g, mouseX, mouseY, partialTick);

        if (VanillaGui.inside(mouseX, mouseY, x0 + 7, y0 + 18, 210, 22)) {
            Component tip = Component.translatable("gui.tacz_sewv.helipad.clearance").append(" ").append(clearanceLine());
            g.renderTooltip(this.font, tip, mouseX, mouseY);
        }
    }

    private Component clearanceLine() {
        if (this.cleared) return Component.translatable("gui.tacz_sewv.helipad.clear");
        if (this.status == HelipadClearance.Status.OBSTRUCTED) {
            return this.blocker == null
                    ? Component.translatable("gui.tacz_sewv.helipad.obstructed", 0, 0, 0)
                    : Component.translatable("gui.tacz_sewv.helipad.obstructed",
                            this.blocker.getX(), this.blocker.getY(), this.blocker.getZ());
        }
        return Component.translatable("gui.tacz_sewv.helipad.unchecked");
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
