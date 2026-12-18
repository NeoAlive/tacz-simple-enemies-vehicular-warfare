package com.neoalive.tacz_sewv.client.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketConfigShortcut;

/** /sewv pool: pick which pool editor to open. The editors return here on Esc. */
public class PoolMenuScreen extends Screen {

    private static final int PANEL_H = 174;
    private static final int RESET_OFFSET = 132;
    private static final Component CLEAR_LOCAL = Component.translatable("gui.tacz_sewv.pool_menu.clear_local");
    private static final Component RESET_GLOBAL = Component.translatable("gui.tacz_sewv.pool_menu.reset_global");
    private static final Component LOCAL = Component.translatable("gui.tacz_sewv.pool_menu.local");
    private static final Component GLOBAL = Component.translatable("gui.tacz_sewv.pool_menu.global");
    private static final Component CONFIRM = Component.translatable("gui.tacz_sewv.pool_menu.confirm");
    private static final Component CONFIRM_HINT = Component.translatable("gui.tacz_sewv.pool_menu.confirm_hint");

    private final Screen back;
    private boolean global;
    private Button localTab;
    private Button globalTab;
    private Button resetButton;
    private int panelWidth;
    private boolean confirmingReset;

    public PoolMenuScreen(boolean global, Screen back) {
        super(Component.translatable("gui.tacz_sewv.pool_menu.title"));
        this.global = global;
        this.back = back;
    }

    /** Where an editor opened now should return to: this menu if it is showing, else the game. */
    public static Screen backFrom(Screen current) {
        return current instanceof PoolMenuScreen ? current : null;
    }

    public static void open(boolean global) {
        Minecraft client = Minecraft.getInstance();
        Screen back = client.screen instanceof com.neoalive.tacz_sewv.client.gui.config.ConfigHomeScreen
                ? client.screen : null;
        client.setScreen(new PoolMenuScreen(global, back));
    }

    @Override
    public void onClose() {
        this.minecraft.setScreen(this.back);
    }

    static Component editorTitle(String key, boolean global) {
        return Component.translatable(key).append(" / ").append(global ? GLOBAL : LOCAL);
    }

    private Component resetLabel() {
        return this.global ? RESET_GLOBAL : CLEAR_LOCAL;
    }

    private void selectScope(boolean global) {
        this.global = global;
        this.confirmingReset = false;
        this.resetButton.setMessage(resetLabel());
        this.localTab.active = global;
        this.globalTab.active = !global;
    }

    @Override
    protected void init() {
        int x = (width - 120) / 2;
        int top = (height - PANEL_H) / 2;
        int tabWidth = Math.max(font.width(LOCAL), font.width(GLOBAL)) + 16;
        int tabLeft = (width - 2 * tabWidth - 4) / 2;
        this.localTab = addRenderableWidget(Button.builder(LOCAL, b -> selectScope(false))
                .bounds(tabLeft, top + 24, tabWidth, 20).build());
        this.globalTab = addRenderableWidget(Button.builder(GLOBAL, b -> selectScope(true))
                .bounds(tabLeft + tabWidth + 4, top + 24, tabWidth, 20).build());
        int y = top + 50;
        add(x, y, "vehicles", "pool");
        add(x, y + 24, "weapons", "weapons");
        add(x, y + 48, "misc", "misc");
        int resetWidth = Math.max(120, Math.max(font.width(CLEAR_LOCAL), font.width(RESET_GLOBAL)) + 16);
        this.panelWidth = Math.max(2 * tabWidth + 28, Math.max(resetWidth + 24, font.width(CONFIRM_HINT) + 24));
        this.confirmingReset = false;
        this.resetButton = addRenderableWidget(Button.builder(resetLabel(), b -> {
            this.confirmingReset = true;
            b.setMessage(CONFIRM);
        }).bounds((width - resetWidth) / 2, top + RESET_OFFSET, resetWidth, 20).build());
        selectScope(this.global);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (this.confirmingReset && button == GLFW.GLFW_MOUSE_BUTTON_RIGHT
                && hasShiftDown() && this.resetButton.isMouseOver(mouseX, mouseY)) {
            this.confirmingReset = false;
            this.resetButton.setMessage(resetLabel());
            NetworkHandler.CHANNEL.sendToServer(new PacketConfigShortcut(this.global ? "reset_global_pools" : "clear_local_pools"));
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    private void add(int x, int y, String key, String action) {
        addRenderableWidget(Button.builder(Component.translatable("gui.tacz_sewv.pool_menu." + key),
                        b -> NetworkHandler.CHANNEL.sendToServer(new PacketConfigShortcut(this.global ? "global_" + action : action)))
                .bounds(x, y, 120, 20).build());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        int left = (width - this.panelWidth) / 2;
        int top = (height - PANEL_H) / 2;
        g.fill(left, top, left + this.panelWidth, top + PANEL_H, 0xE0101010);
        g.renderOutline(left, top, this.panelWidth, PANEL_H, 0xFF8A8A8A);
        g.drawCenteredString(font, title, width / 2, top + 8, 0xFFE0B040);
        if (this.confirmingReset) {
            g.drawCenteredString(font, CONFIRM_HINT, width / 2, top + RESET_OFFSET + 24, 0xFFFFCC66);
        }
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
