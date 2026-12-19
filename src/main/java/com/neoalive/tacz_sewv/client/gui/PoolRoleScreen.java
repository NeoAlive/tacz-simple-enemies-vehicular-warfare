package com.neoalive.tacz_sewv.client.gui;

import java.util.Locale;
import java.util.function.Consumer;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import com.neoalive.tacz_sewv.util.VehicleTags;

/**
 * Role overrides for one pool entry. Each role cycles Auto (what the vehicle data says), On and Off; a spawn
 * asking for a role then reads the corrected answer. Hull class is never overridden here.
 */
public final class PoolRoleScreen extends Screen {

    private static final int ROW_W = 220;

    private final Screen parent;
    private final String id;
    private final int auto;
    private final int[] edit;
    private final Consumer<int[]> done;

    public PoolRoleScreen(Screen parent, String id, int auto, int[] override, Consumer<int[]> done) {
        super(Component.translatable("gui.tacz_sewv.pool.roles.title", id));
        this.parent = parent;
        this.id = id;
        this.auto = auto;
        this.edit = override.clone();
        this.done = done;
    }

    @Override
    protected void init() {
        int x = (this.width - ROW_W) / 2;
        int y = 40;
        for (VehicleTags.Tag t : VehicleTags.Tag.values()) {
            if (t.hullClass() || t == VehicleTags.Tag.SPECIAL) continue;
            addRenderableWidget(Button.builder(label(t), b -> {
                cycle(t);
                b.setMessage(label(t));
            }).bounds(x, y, ROW_W, 20).build());
            y += 22;
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose())
                .bounds(x, y + 8, ROW_W, 20).build());
    }

    /** Auto, then forced on, then forced off, then Auto again. */
    private void cycle(VehicleTags.Tag t) {
        int bit = t.bit();
        if ((this.edit[0] & bit) != 0) {
            this.edit[0] &= ~bit;
            this.edit[1] |= bit;
        } else if ((this.edit[1] & bit) != 0) {
            this.edit[1] &= ~bit;
        } else {
            this.edit[0] |= bit;
        }
    }

    private Component label(VehicleTags.Tag t) {
        int bit = t.bit();
        String state = (this.edit[0] & bit) != 0 ? "on" : (this.edit[1] & bit) != 0 ? "off" : "auto";
        Component value = state.equals("auto")
                ? Component.translatable("gui.tacz_sewv.pool.roles.auto",
                        Component.translatable(VehicleTags.has(this.auto, t) ? "options.on" : "options.off"))
                : Component.translatable("gui.tacz_sewv.pool.roles." + state).withStyle(ChatFormatting.YELLOW);
        return Component.translatable("gui.tacz_sewv.pool.tag." + t.name().toLowerCase(Locale.ROOT))
                .append(": ").append(value);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        g.drawCenteredString(this.font, this.title, this.width / 2, 20, 0xFFFFFF);
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() {
        this.done.accept(this.edit);
        if (this.minecraft != null) this.minecraft.setScreen(this.parent);
    }
}
