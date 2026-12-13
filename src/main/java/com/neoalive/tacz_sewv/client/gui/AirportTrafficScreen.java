package com.neoalive.tacz_sewv.client.gui;

import java.util.List;

import javax.annotation.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import com.neoalive.tacz_sewv.airport.RunwayTraffic.Contact;
import com.neoalive.tacz_sewv.airport.RunwayTraffic.Phase;
import com.neoalive.tacz_sewv.entity.ai.plane.PlaneNav;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketRequestRunwayTraffic;
import com.neoalive.tacz_sewv.network.PacketRunwayTraffic;

public final class AirportTrafficScreen extends Screen {

    private static final int WIDTH = 248, ROW_HEIGHT = 18, LIST_Y = 151;
    private static final float SCOPE_SCALE = 0.75f;
    private final AirportScreen parent;
    private final BlockPos pos;
    private int left, top, panelHeight, rows, scroll, ticks, received;
    @Nullable private PacketRunwayTraffic snapshot;

    AirportTrafficScreen(AirportScreen parent, BlockPos pos) {
        super(Component.translatable("gui.tacz_sewv.runway.traffic"));
        this.parent = parent;
        this.pos = pos;
    }

    public static void accept(PacketRunwayTraffic packet) {
        if (Minecraft.getInstance().screen instanceof AirportTrafficScreen screen && screen.pos.equals(packet.pos())) {
            screen.snapshot = packet;
            screen.received = screen.ticks;
            screen.scroll = Mth.clamp(screen.scroll, 0, Math.max(0, packet.contacts().size() - screen.rows));
        }
    }

    @Override
    protected void init() {
        panelHeight = Math.min(244, this.height - 4);
        rows = Math.max(1, (panelHeight - LIST_Y - 4) / ROW_HEIGHT);
        left = (this.width - WIDTH) / 2;
        top = (this.height - panelHeight) / 2;
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), button -> onClose())
                .bounds(left + WIDTH - 62, top + 5, 56, 16).build());
    }

    @Override
    public void tick() {
        if (ticks++ % 20 == 0) NetworkHandler.CHANNEL.sendToServer(new PacketRequestRunwayTraffic(pos));
        if (snapshot != null && ticks - received > 65) snapshot = null;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) this.minecraft.setScreen(parent);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double delta) {
        if (snapshot != null && x >= left && x < left + WIDTH && y >= top + LIST_Y && y < top + panelHeight) {
            scroll = Mth.clamp(scroll - (int) Math.signum(delta), 0, Math.max(0, snapshot.contacts().size() - rows));
            return true;
        }
        return super.mouseScrolled(x, y, delta);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        g.fill(left, top, left + WIDTH, top + panelHeight, 0xFFC6C6C6);
        g.renderOutline(left, top, WIDTH, panelHeight, 0xFF373737);
        g.drawString(font, title, left + 8, top + 9, VanillaGui.LABEL, false);

        var data = snapshot;
        List<Contact> contacts = data == null ? List.of() : data.contacts();
        var summary = data == null ? Component.translatable("gui.tacz_sewv.runway.waiting")
                : data.length() == 0 ? Component.translatable("gui.tacz_sewv.runway.uncleared")
                : Component.translatable("gui.tacz_sewv.runway.stands", data.free(), data.capacity());
        g.drawWordWrap(font, summary, left + 136, top + 30, WIDTH - 144, VanillaGui.LABEL);
        if (data != null && data.length() > 0) {
            long queue = contacts.stream().filter(c -> c.queue() >= 0).count();
            g.drawString(font, font.plainSubstrByWidth(Component.translatable("gui.tacz_sewv.runway.departures", queue).getString(),
                    WIDTH - 144), left + 136, top + 52, VanillaGui.LABEL, false);
        }
        int hovered = renderTraffic(g, data, contacts, mouseX, mouseY);
        super.render(g, mouseX, mouseY, partialTick);
        for (Contact contact : contacts) {
            if (contact.id() == hovered) {
                g.renderTooltip(font, Component.literal("#" + contact.id() + " ").append(contact.name())
                        .append(" | ").append(Component.translatable(contact.phase().translationKey())), mouseX, mouseY);
                break;
            }
        }
    }

    private int renderTraffic(GuiGraphics g, @Nullable PacketRunwayTraffic data, List<Contact> contacts, int mouseX, int mouseY) {
        int sx = left + 7, sy = top + 24;
        double scale = RadarScope.RADIUS / (data == null ? 64.0 : Math.max(64.0, data.length()));
        var dir = PlaneNav.directionFromBearingDeg(data == null ? 0 : data.heading());
        double centerX = data == null ? 0 : dir.x * (data.length() - 1) * 0.5;
        double centerZ = data == null ? 0 : dir.z * (data.length() - 1) * 0.5;
        int hovered = -1;
        double nearest = 36;
        for (Contact contact : contacts) {
            double dx = (contact.x() - centerX) * scale, dz = (contact.z() - centerZ) * scale;
            if (dx * dx + dz * dz > RadarScope.RADIUS * RadarScope.RADIUS) continue;
            double mx = mouseX - (sx + (RadarScope.CX + dx) * SCOPE_SCALE);
            double my = mouseY - (sy + (RadarScope.CY + dz) * SCOPE_SCALE);
            double distance = mx * mx + my * my;
            if (distance < nearest) {
                hovered = contact.id();
                nearest = distance;
            }
        }
        if (mouseX >= left + 7 && mouseX < left + WIDTH - 7 && mouseY >= top + LIST_Y) {
            int row = (mouseY - top - LIST_Y) / ROW_HEIGHT;
            if (row < rows && scroll + row < contacts.size()) hovered = contacts.get(scroll + row).id();
        }

        g.pose().pushPose();
        g.pose().translate(sx, sy, 0);
        g.pose().scale(SCOPE_SCALE, SCOPE_SCALE, 1);
        RadarScope.background(g, 0, 0, data != null && data.length() > 0);
        RadarScope.grid(g, 0, 0);
        if (data != null && data.length() > 0) {
            int halfX = Math.max(1, (int) (scale * (Math.abs(dir.x) * data.length() + Math.abs(dir.z) * data.width()) * 0.5));
            int halfZ = Math.max(1, (int) (scale * (Math.abs(dir.z) * data.length() + Math.abs(dir.x) * data.width()) * 0.5));
            g.renderOutline(RadarScope.CX - halfX, RadarScope.CY - halfZ, halfX * 2 + 1, halfZ * 2 + 1, 0xFFB8B8B8);
        }
        for (Contact contact : contacts) {
            double dx = (contact.x() - centerX) * scale, dz = (contact.z() - centerZ) * scale;
            if (dx * dx + dz * dz > RadarScope.RADIUS * RadarScope.RADIUS) continue;
            int x = RadarScope.CX + (int) Math.round(dx), y = RadarScope.CY + (int) Math.round(dz);
            g.fill(x - 3, y - 3, x + 4, y + 4, contact.id() == hovered ? 0xFFFFFFFF : 0xFF151515);
            g.fill(x - 2, y - 2, x + 3, y + 3, color(contact.phase()));
            if (contact.id() == hovered) g.drawString(font, "#" + contact.id(), x + 5, y - 5, 0xFFFFFFFF);
        }
        g.pose().popPose();

        for (int row = 0; row < rows && scroll + row < contacts.size(); row++) {
            Contact contact = contacts.get(scroll + row);
            int y = top + LIST_Y + row * ROW_HEIGHT;
            g.fill(left + 7, y, left + WIDTH - 7, y + ROW_HEIGHT - 1,
                    contact.id() == hovered ? 0xFF525252 : 0xFF373737);
            g.fill(left + 10, y + 6, left + 16, y + 12, color(contact.phase()));
            var label = Component.literal("#" + contact.id() + " ").append(contact.name());
            var phase = Component.translatable(contact.phase().translationKey());
            if (contact.queue() > 0) phase.append(" (" + (contact.queue() + 1) + ")");
            g.drawString(font, font.plainSubstrByWidth(label.getString(), WIDTH - 32), left + 20, y + 1, 0xFFFFFFFF, false);
            g.drawString(font, font.plainSubstrByWidth(phase.getString(), WIDTH - 32), left + 20, y + 9, 0xFFE0E0E0, false);
        }
        if (contacts.size() > rows) {
            int track = rows * ROW_HEIGHT - 1;
            int thumb = Math.max(6, track * rows / contacts.size());
            int offset = (track - thumb) * scroll / (contacts.size() - rows);
            int x = left + WIDTH - 6, y = top + LIST_Y;
            g.fill(x, y, x + 3, y + track, 0xFF373737);
            g.fill(x, y + offset, x + 3, y + offset + thumb, 0xFF8B8B8);
        }
        return hovered;
    }

    private static int color(Phase phase) {
        return switch (phase) {
            case PARKED -> 0xFF70D570;
            case QUEUED, HOLDING -> 0xFFFFCF5A;
            case APPROACHING, TAXIING, DIVERTING -> 0xFF70BFFF;
            case DEPARTING -> 0xFFFFFFFF;
            case BLOCKED, GO_AROUND, RECOVERING -> 0xFFFF7878;
        };
    }
}
