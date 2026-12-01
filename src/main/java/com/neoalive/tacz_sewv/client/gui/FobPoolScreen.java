package com.neoalive.tacz_sewv.client.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import javax.annotation.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.fob.FobGuiSnapshot;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketFobData;

/**
 * FOB assignment panel in the vanilla container style. Click a row to assign or unassign it; Esc
 * closes. Layout coordinates match the wells baked into fob_command.png / fob_parking.png.
 */
abstract class FobPoolScreen extends Screen {

    private static final ResourceLocation TEX_COMMAND =
            new ResourceLocation(TaczSewv.MODID, "textures/gui/fob_command.png");
    private static final ResourceLocation TEX_PARKING =
            new ResourceLocation(TaczSewv.MODID, "textures/gui/fob_parking.png");

    private static final int PANEL_W = 248;
    private static final int H_COMMAND = 226;
    private static final int H_PARKING = 181;

    private static final int LIST_X = 8;
    private static final int LIST_Y = 51;
    private static final int LIST_W = 216;
    private static final int LIST_ROWS = 7;
    private static final int ROW_H = 14;
    private static final int TRACK_X = 228;
    private static final int TRACK_Y = 51;
    private static final int TRACK_TRAVEL = 83;
    private static final int BUTTONS_Y = 154;
    private static final int BUTTON_W = 115;
    private static final int FIELD_Y = 203;

    protected record FobRow(UUID id, String label, boolean assigned) {}

    protected record FobButton(Component label, Runnable action, BooleanSupplier enabled) {
        FobButton(Component label, Runnable action) {
            this(label, action, () -> true);
        }
    }

    protected FobGuiSnapshot snapshot;
    protected int scroll;
    protected List<FobRow> rows = List.of();

    private int left;
    private int top;
    private boolean draggingScroller;
    private final List<Button> buttons = new ArrayList<>();
    private final List<BooleanSupplier> buttonGates = new ArrayList<>();

    @Nullable private EditBox intField;
    /** Typed text outlives a snapshot refresh, which rebuilds the widgets. */
    private String intFieldText;

    protected FobPoolScreen(Component title, FobGuiSnapshot snapshot) {
        super(title);
        this.snapshot = snapshot;
    }

    public void applySnapshot(FobGuiSnapshot snapshot) {
        this.snapshot = snapshot;
        boolean typing = this.intField != null && this.intField.isFocused();
        this.rebuildWidgets();
        if (typing && this.intField != null) this.setFocused(this.intField);
    }

    protected abstract FobGuiSnapshot.GuiKind guiKind();

    protected abstract void refreshRows();

    protected abstract void toggleRow(int index);

    protected abstract Component listHint();

    protected abstract Component listCaption();

    protected List<FobButton> extraFooterButtons() {
        return List.of();
    }

    protected boolean hasIntField() {
        return false;
    }

    protected Component intFieldLabel() {
        return Component.empty();
    }

    protected Component intFieldTooltip() {
        return Component.empty();
    }

    protected int intFieldInitialValue() {
        return 0;
    }

    /** Called with each valid value as it is typed. */
    protected void onIntFieldChanged(int value) {}

    protected int assignedCount() {
        int n = 0;
        for (FobRow row : this.rows) {
            if (row.assigned()) n++;
        }
        return n;
    }

    private boolean command() {
        return guiKind() == FobGuiSnapshot.GuiKind.COMMAND;
    }

    private int panelH() {
        return command() ? H_COMMAND : H_PARKING;
    }

    private int maxScroll() {
        return Math.max(0, this.rows.size() - LIST_ROWS);
    }

    @Override
    protected void init() {
        refreshRows();
        this.scroll = Math.min(this.scroll, maxScroll());
        this.left = (this.width - PANEL_W) / 2;
        this.top = (this.height - panelH()) / 2;

        this.buttons.clear();
        this.buttonGates.clear();
        List<FobButton> all = new ArrayList<>();
        all.add(new FobButton(Component.translatable("gui.tacz_sewv.fob.check_layout"), this::requestLayoutCheck));
        all.addAll(extraFooterButtons());
        for (int i = 0; i < all.size(); i++) {
            FobButton spec = all.get(i);
            boolean lone = i == all.size() - 1 && i % 2 == 0;
            int x = this.left + 7 + (i % 2) * (BUTTON_W + 4);
            int y = this.top + BUTTONS_Y + (i / 2) * 24;
            Button b = Button.builder(spec.label(), btn -> spec.action().run())
                    .bounds(x, y, lone ? BUTTON_W * 2 + 4 : BUTTON_W, 20).build();
            b.active = spec.enabled().getAsBoolean();
            this.buttons.add(addRenderableWidget(b));
            this.buttonGates.add(spec.enabled());
        }

        this.intField = null;
        if (hasIntField()) {
            if (this.intFieldText == null) this.intFieldText = Integer.toString(intFieldInitialValue());
            EditBox box = new EditBox(this.font, this.left + 182, this.top + FIELD_Y, 58, 14, intFieldLabel());
            box.setMaxLength(6);
            box.setFilter(t -> t.chars().allMatch(Character::isDigit));
            box.setValue(this.intFieldText);
            box.setTooltip(Tooltip.create(intFieldTooltip()));
            box.setResponder(text -> {
                this.intFieldText = text;
                if (text.isEmpty()) return;
                try {
                    onIntFieldChanged(Integer.parseInt(text));
                } catch (NumberFormatException ignored) {
                    // digits only and 6 long, so unreachable
                }
            });
            this.intField = addRenderableWidget(box);
        }
    }

    @Override
    public void tick() {
        for (int i = 0; i < this.buttons.size(); i++) {
            this.buttons.get(i).active = this.buttonGates.get(i).getAsBoolean();
        }
        if (this.intField != null) this.intField.tick();
    }

    private void requestLayoutCheck() {
        NetworkHandler.CHANNEL.sendToServer(PacketFobData.request(this.snapshot.anchorPos(), guiKind()));
    }

    private static void click() {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
    }

    // --- Input --------------------------------------------------------------

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            if (VanillaGui.inside(mouseX, mouseY, this.left + LIST_X, this.top + LIST_Y, LIST_W, LIST_ROWS * ROW_H)) {
                int row = (int) ((mouseY - this.top - LIST_Y) / ROW_H) + this.scroll;
                if (row >= 0 && row < this.rows.size()) {
                    toggleRow(row);
                    click();
                    return true;
                }
            }
            if (maxScroll() > 0
                    && VanillaGui.inside(mouseX, mouseY, this.left + TRACK_X, this.top + TRACK_Y, 12, TRACK_TRAVEL + 15)) {
                this.draggingScroller = true;
                scrollTo(mouseY);
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (this.draggingScroller) {
            scrollTo(mouseY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        this.draggingScroller = false;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    private void scrollTo(double mouseY) {
        double frac = (mouseY - this.top - TRACK_Y - 7.5) / TRACK_TRAVEL;
        this.scroll = (int) Math.round(Math.max(0.0, Math.min(1.0, frac)) * maxScroll());
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (delta > 0 && this.scroll > 0) this.scroll--;
        else if (delta < 0 && this.scroll < maxScroll()) this.scroll++;
        return true;
    }

    // --- Render -------------------------------------------------------------

    @Override
    public void renderBackground(GuiGraphics g) {
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int x0 = this.left;
        int y0 = this.top;
        VanillaGui.panel(g, command() ? TEX_COMMAND : TEX_PARKING, x0, y0, PANEL_W, panelH());

        g.drawString(this.font, VanillaGui.clip(this.font, this.title.getString(), 232), x0 + 8, y0 + 6,
                VanillaGui.LABEL, false);

        Component tooltip = renderStatus(g, mouseX, mouseY);

        g.drawString(this.font, listCaption(), x0 + 8, y0 + 40, VanillaGui.LABEL, false);
        String hint = listHint().getString();
        g.drawString(this.font, hint, x0 + 240 - this.font.width(hint), y0 + 40, VanillaGui.LABEL, false);

        Component rowTip = renderList(g, mouseX, mouseY);
        if (rowTip != null) tooltip = rowTip;

        int thumbY = maxScroll() == 0 ? 0 : TRACK_TRAVEL * this.scroll / maxScroll();
        VanillaGui.scroller(g, x0 + TRACK_X, y0 + TRACK_Y + thumbY, maxScroll() > 0);

        if (this.intField != null) {
            g.drawString(this.font, VanillaGui.clip(this.font, intFieldLabel().getString(), 169),
                    x0 + 8, y0 + 206, VanillaGui.LABEL, false);
        }

        super.render(g, mouseX, mouseY, partialTick);

        if (tooltip != null) g.renderTooltip(this.font, tooltip, mouseX, mouseY);
    }

    /** Layout and threat wells. Returns the tooltip for whatever is hovered there. */
    @Nullable
    private Component renderStatus(GuiGraphics g, int mouseX, int mouseY) {
        int x0 = this.left;
        int y0 = this.top;
        Component tooltip = null;

        boolean valid = this.snapshot.valid();
        VanillaGui.icon(g, valid ? VanillaGui.ICON_OK_U : VanillaGui.ICON_BAD_U, 0, x0 + 8, y0 + 19);
        String layout = Component.translatable(valid ? "gui.tacz_sewv.fob.valid" : "gui.tacz_sewv.fob.layout_invalid")
                .getString();
        g.drawString(this.font, VanillaGui.clip(this.font, layout, 133), x0 + 26, y0 + 23,
                valid ? VanillaGui.OK : VanillaGui.BAD, true);
        if (VanillaGui.inside(mouseX, mouseY, x0 + 7, y0 + 18, 154, 18)) {
            String reason = this.snapshot.invalidReason();
            if (!valid && reason != null && !reason.isEmpty()) tooltip = Component.literal(reason);
            else if (VanillaGui.clipped(this.font, layout, 133)) tooltip = Component.literal(layout);
        }

        int threat = this.snapshot.threatScore();
        boolean scramble = this.snapshot.scrambleActive();
        int iconU;
        if (scramble) {
            boolean lit = (System.currentTimeMillis() / 500L) % 2L == 0L;
            iconU = lit ? VanillaGui.ICON_ALARM_LIT_U : VanillaGui.ICON_ALARM_DIM_U;
        } else {
            iconU = threat > 0 ? VanillaGui.ICON_THREAT_U : VanillaGui.ICON_THREAT_IDLE_U;
        }
        VanillaGui.icon(g, iconU, 0, x0 + 165, y0 + 19);
        String threatText = Component.translatable("gui.tacz_sewv.fob.threat_short", threat).getString();
        int threatColor = scramble ? VanillaGui.BAD : threat > 0 ? VanillaGui.WARN : VanillaGui.NEUTRAL;
        g.drawString(this.font, VanillaGui.clip(this.font, threatText, 56), x0 + 183, y0 + 23, threatColor, true);
        if (VanillaGui.inside(mouseX, mouseY, x0 + 164, y0 + 18, 77, 18)) {
            tooltip = scramble
                    ? Component.translatable("gui.tacz_sewv.fob.scramble_active")
                    : Component.literal(threatText);
        }
        return tooltip;
    }

    @Nullable
    private Component renderList(GuiGraphics g, int mouseX, int mouseY) {
        int lx = this.left + LIST_X;
        int ly = this.top + LIST_Y;
        Component tooltip = null;

        if (this.rows.isEmpty()) {
            g.drawCenteredString(this.font, Component.translatable("gui.tacz_sewv.fob.list_empty"),
                    lx + LIST_W / 2, ly + LIST_ROWS * ROW_H / 2 - 4, VanillaGui.NEUTRAL);
            return null;
        }

        for (int i = 0; i < LIST_ROWS; i++) {
            int idx = i + this.scroll;
            if (idx >= this.rows.size()) break;
            FobRow row = this.rows.get(idx);
            int ry = ly + i * ROW_H;
            boolean hover = VanillaGui.inside(mouseX, mouseY, lx, ry, LIST_W, ROW_H);
            if (row.assigned()) g.fill(lx, ry, lx + LIST_W, ry + ROW_H, 0x4080FF20);
            if (hover) g.fill(lx, ry, lx + LIST_W, ry + ROW_H, 0x30FFFFFF);
            int u = (row.assigned() ? 2 : 0) * VanillaGui.CHECKBOX_SIZE + (hover ? VanillaGui.CHECKBOX_SIZE : 0);
            VanillaGui.sprite(g, u, VanillaGui.CHECKBOX_V, VanillaGui.CHECKBOX_SIZE, VanillaGui.CHECKBOX_SIZE,
                    lx + 3, ry + 2);
            g.drawString(this.font, VanillaGui.clip(this.font, row.label(), 198), lx + 16, ry + 3,
                    VanillaGui.NEUTRAL, true);
            if (hover && VanillaGui.clipped(this.font, row.label(), 198)) tooltip = Component.literal(row.label());
        }
        return tooltip;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
