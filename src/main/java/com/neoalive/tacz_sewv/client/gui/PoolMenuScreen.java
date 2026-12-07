package com.neoalive.tacz_sewv.client.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketConfigShortcut;

/** /sewv pool: pick which pool editor to open. The editors return here on Esc. */
public class PoolMenuScreen extends Screen {

    private static final int PANEL_W = 160;
    private static final int PANEL_H = 104;

    public PoolMenuScreen() {
        super(Component.translatable("gui.tacz_sewv.pool_menu.title"));
    }

    /** Where an editor opened now should return to: this menu if it is showing, else the game. */
    public static Screen backFrom(Screen current) {
        return current instanceof PoolMenuScreen ? current : null;
    }

    public static void open() {
        Minecraft.getInstance().setScreen(new PoolMenuScreen());
    }

    @Override
    protected void init() {
        int x = (width - 120) / 2;
        int y = (height - PANEL_H) / 2 + 24;
        add(x, y, "vehicles", "pool");
        add(x, y + 24, "weapons", "weapons");
        add(x, y + 48, "misc", "misc");
    }

    private void add(int x, int y, String key, String action) {
        addRenderableWidget(Button.builder(Component.translatable("gui.tacz_sewv.pool_menu." + key),
                        b -> NetworkHandler.CHANNEL.sendToServer(new PacketConfigShortcut(action)))
                .bounds(x, y, 120, 20).build());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        int left = (width - PANEL_W) / 2;
        int top = (height - PANEL_H) / 2;
        g.fill(left, top, left + PANEL_W, top + PANEL_H, 0xE0101010);
        g.renderOutline(left, top, PANEL_W, PANEL_H, 0xFF8A8A8A);
        g.drawCenteredString(font, title, width / 2, top + 8, 0xFFE0B040);
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
