package com.neoalive.tacz_sewv.client.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketOpenShipHelipadGui;
import com.neoalive.tacz_sewv.network.PacketShipHelipadAction;

/**
 * Neo Arms ship helipad panel, same vanilla-container look and footprint as {@link HelipadScreen}:
 * hold-station verdict, occupancy (+ parked helicopter charge), Deploy and the charging switch.
 * Polls the server once a second while open so the charge readout moves.
 */
public class ShipHelipadScreen extends Screen {

    private static final ResourceLocation TEXTURE = new ResourceLocation(TaczSewv.MODID, "textures/gui/helipad.png");
    private static final int PANEL_W = 224;
    private static final int PANEL_H = 97;
    private static final int TEXT_W = 184;
    private static final int REFRESH_TICKS = 20;

    private PacketOpenShipHelipadGui.Snapshot snap;
    private Button deploy;
    private Button charging;
    private int left;
    private int top;
    private int ticks;

    public ShipHelipadScreen(PacketOpenShipHelipadGui.Snapshot snap) {
        super(Component.translatable("gui.tacz_sewv.ship_helipad.title"));
        this.snap = snap;
    }

    public int shipId() {
        return this.snap.shipId();
    }

    public void update(PacketOpenShipHelipadGui.Snapshot snap) {
        this.snap = snap;
        syncButtons();
    }

    @Override
    protected void init() {
        this.left = (this.width - PANEL_W) / 2;
        this.top = (this.height - PANEL_H) / 2;
        this.deploy = addRenderableWidget(Button.builder(Component.translatable("gui.tacz_sewv.ship_helipad.deploy"),
                        b -> send(PacketShipHelipadAction.DEPLOY, false))
                .bounds(this.left + 7, this.top + 70, 103, 20)
                .tooltip(Tooltip.create(Component.translatable("gui.tacz_sewv.ship_helipad.deploy.tip")))
                .build());
        this.charging = addRenderableWidget(Button.builder(chargingLabel(),
                        b -> send(PacketShipHelipadAction.SET_CHARGING, !this.snap.charging()))
                .bounds(this.left + 114, this.top + 70, 103, 20)
                .tooltip(Tooltip.create(Component.translatable("gui.tacz_sewv.ship_helipad.charging.tip")))
                .build());
        syncButtons();
    }

    private void send(int action, boolean flag) {
        NetworkHandler.CHANNEL.sendToServer(new PacketShipHelipadAction(this.snap.shipId(), action, flag));
    }

    private Component chargingLabel() {
        return Component.translatable(this.snap.charging()
                ? "gui.tacz_sewv.ship_helipad.charging.on" : "gui.tacz_sewv.ship_helipad.charging.off");
    }

    private void syncButtons() {
        if (this.deploy == null) return;
        this.deploy.active = this.snap.holding() && !this.snap.occupied();
        this.charging.setMessage(chargingLabel());
    }

    @Override
    public void tick() {
        if (++this.ticks % REFRESH_TICKS == 0) send(PacketShipHelipadAction.REFRESH, false);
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

        boolean holding = this.snap.holding();
        VanillaGui.icon(g, holding ? VanillaGui.ICON_OK_U : VanillaGui.ICON_UNKNOWN_U, 0, x0 + 10, y0 + 21);
        String mode = Component.translatable(holding
                ? "gui.tacz_sewv.ship_helipad.holding" : "gui.tacz_sewv.ship_helipad.underway").getString();
        g.drawString(this.font, VanillaGui.clip(this.font, mode, TEXT_W), x0 + 30, y0 + 25,
                holding ? VanillaGui.OK : VanillaGui.WARN, true);

        boolean occupied = this.snap.occupied();
        if (occupied) {
            VanillaGui.icon(g, VanillaGui.ICON_PAD_BUSY_U, VanillaGui.ICON_PAD_BUSY_V, x0 + 10, y0 + 46);
        } else {
            VanillaGui.icon(g, VanillaGui.ICON_PAD_FREE_U, VanillaGui.ICON_PAD_FREE_V, x0 + 10, y0 + 46);
        }
        String label = Component.translatable("gui.tacz_sewv.helipad.occupancy").getString() + " ";
        g.drawString(this.font, label, x0 + 30, y0 + 50, VanillaGui.NEUTRAL, true);
        String state;
        if (!occupied) {
            state = Component.translatable("gui.tacz_sewv.helipad.free").getString();
        } else if (this.snap.heliEnergyPct() >= 0) {
            state = Component.translatable("gui.tacz_sewv.ship_helipad.occupied_charge",
                    this.snap.heliName(), this.snap.heliEnergyPct()).getString();
        } else {
            state = this.snap.heliName();
        }
        int sx = x0 + 30 + this.font.width(label);
        g.drawString(this.font, VanillaGui.clip(this.font, state, x0 + 30 + TEXT_W - sx), sx, y0 + 50,
                occupied ? VanillaGui.WARN : VanillaGui.OK, true);

        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
