package com.neoalive.tacz_sewv.client.gui;

import java.util.List;

import javax.annotation.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.airport.RunwayTraffic.Contact;
import com.neoalive.tacz_sewv.airport.RunwayTraffic.Phase;
import com.neoalive.tacz_sewv.entity.ai.plane.PlaneNav;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketRequestRunwayTraffic;
import com.neoalive.tacz_sewv.network.PacketRunwayTraffic;

public final class AirportTrafficScreen extends Screen {

    private static final ResourceLocation PANEL = new ResourceLocation(TaczSewv.MODID, "textures/gui/radio.png");
    private static final int WIDTH = 248, HEIGHT = 230;
    private static final int ROW_HEIGHT = 23, LIST_Y = 153, ROWS = 3, LIST_HEIGHT = ROWS * ROW_HEIGHT;
    private static final int LIST_WIDTH = 216, SCROLL_X = 227, THUMB_HEIGHT = 15;
    private static final float SCOPE_SCALE = 0.75f;
    private final AirportScreen parent;
    private final BlockPos pos;
    private int left, top, scroll, ticks, received;
    private boolean dragging;
    private double dragOffset;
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
            screen.scroll = Math.min(screen.scroll, screen.maxScroll());
        }
    }

    @Override
    protected void init() {
        left = (this.width - WIDTH) / 2;
        top = (this.height - HEIGHT) / 2;
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), button -> onClose())
                .bounds(left + WIDTH - 64, top + 5, 57, 16).build());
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

    private int maxScroll() {
        return snapshot == null ? 0 : Math.max(0, snapshot.contacts().size() - ROWS);
    }

    private int thumbY() {
        return top + LIST_Y + Math.round((LIST_HEIGHT - THUMB_HEIGHT) * scroll / (float) Math.max(1, maxScroll()));
    }

    @Override
    public boolean mouseScrolled(double x, double y, double delta) {
        if (VanillaGui.inside(x, y, left + 7, top + LIST_Y, WIDTH - 14, LIST_HEIGHT)) {
            scroll = Mth.clamp(scroll - (int) Math.signum(delta), 0, maxScroll());
            return true;
        }
        return super.mouseScrolled(x, y, delta);
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (button == 0 && maxScroll() > 0 && VanillaGui.inside(x, y, left + SCROLL_X, top + LIST_Y, 12, LIST_HEIGHT)) {
            dragging = true;
            double offset = y - thumbY();
            dragOffset = offset >= 0 && offset < THUMB_HEIGHT ? offset : THUMB_HEIGHT / 2.0;
            scrollTo(y);
            return true;
        }
        return super.mouseClicked(x, y, button);
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (dragging && button == 0) {
            scrollTo(y);
            return true;
        }
        return super.mouseDragged(x, y, button, dx, dy);
    }

    private void scrollTo(double y) {
        double fraction = (y - top - LIST_Y - dragOffset) / (LIST_HEIGHT - THUMB_HEIGHT);
        scroll = (int) Math.round(Mth.clamp(fraction, 0, 1) * maxScroll());
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (button == 0) dragging = false;
        return super.mouseReleased(x, y, button);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        g.blitNineSliced(PANEL, left, top, WIDTH, HEIGHT, 4, 4, 32, 32, 0, 0);
        g.drawString(font, Component.translatable("gui.tacz_sewv.airport.title").append("  /  ").append(title),
                left + 8, top + 9, VanillaGui.LABEL, false);
        VanillaGui.rule(g, left + 8, left + 178, top + 19);

        var data = snapshot;
        List<Contact> contacts = data == null ? List.of() : data.contacts();
        renderSummary(g, data);
        int hovered = renderTraffic(g, data, contacts, mouseX, mouseY);
        super.render(g, mouseX, mouseY, partialTick);
        for (Contact contact : contacts) {
            if (contact.id() != hovered) continue;
            var label = Component.literal("#" + contact.id() + " ").append(contact.name());
            var phase = phaseLabel(contact);
            if (mouseY < top + LIST_Y || font.width(label) > LIST_WIDTH - 26 || font.width(phase) > LIST_WIDTH - 26) {
                g.renderComponentTooltip(font, List.of(label, phase), mouseX, mouseY);
            }
            break;
        }
    }

    private void renderSummary(GuiGraphics g, @Nullable PacketRunwayTraffic data) {
        int x = left + 134;
        if (data == null || data.length() == 0) {
            VanillaGui.icon(g, VanillaGui.ICON_UNKNOWN_U, VanillaGui.ICON_UNKNOWN_V, x + 45, top + 50);
            var prompt = Component.translatable(data == null ? "gui.tacz_sewv.runway.waiting" : "gui.tacz_sewv.runway.uncleared");
            g.drawWordWrap(font, prompt, x + 3, top + 72, 101, VanillaGui.LABEL);
            return;
        }

        int heading = Math.floorMod(Math.round(data.heading()), 360);
        String bearing = String.format(java.util.Locale.ROOT, "%03d°", heading);
        String size = data.length() + " x " + data.width();
        g.drawString(font, size, x, top + 28, VanillaGui.LABEL, false);
        g.drawString(font, bearing, left + WIDTH - 8 - font.width(bearing), top + 28, VanillaGui.LABEL, false);
        VanillaGui.well(g, x, top + 40, 106, 16);
        VanillaGui.tile(g, VanillaGui.PAVEMENT_U, VanillaGui.TILE_V, x + 1, top + 41, 104, 14);
        VanillaGui.sprite(g, VanillaGui.THRESHOLD_U, VanillaGui.TILE_V, 6, 14, x + 2, top + 41);
        for (int i = 11; i < 95; i += 8) {
            VanillaGui.sprite(g, VanillaGui.DASH_U, VanillaGui.TILE_V, 8, 1, x + i, top + 48);
        }
        VanillaGui.sprite(g, VanillaGui.ARROW_U, VanillaGui.TILE_V, 7, 7, x + 96, top + 45);

        renderStands(g, x, top + 64, data.free(), data.capacity());
        var departures = data.contacts().stream().filter(c -> c.queue() >= 0).toList();
        VanillaGui.rule(g, x, x + 105, top + 102);
        g.drawWordWrap(font, Component.translatable("gui.tacz_sewv.runway.departures", departures.size()),
                x, top + 109, 106, VanillaGui.LABEL);
        VanillaGui.well(g, x, top + 130, 106, 15);
        g.fill(x + 1, top + 131, x + 105, top + 144, 0xFF373737);
        String queue = departures.isEmpty() ? Component.translatable("gui.tacz_sewv.queue.empty").getString()
                : departures.stream().limit(5).map(c -> "#" + c.id()).collect(java.util.stream.Collectors.joining("  "));
        g.drawString(font, VanillaGui.clip(font, queue, 99), x + 4, top + 134,
                departures.isEmpty() ? VanillaGui.NEUTRAL : VanillaGui.WARN, false);
    }

    private void renderStands(GuiGraphics g, int x, int y, int value, int capacity) {
        g.drawWordWrap(font, Component.translatable("gui.tacz_sewv.runway.stands", value, capacity),
                x, y, 106, VanillaGui.LABEL);
        VanillaGui.well(g, x, y + 21, 106, 12);
        g.fill(x + 1, y + 22, x + 105, y + 32, 0xFF373737);
        int filled = Math.round(102f * value / Math.max(1, capacity));
        if (filled > 0) {
            g.fill(x + 2, y + 23, x + 2 + filled, y + 31, 0xFF67AE36);
            g.fill(x + 2, y + 23, x + 2 + filled, y + 25, 0x50FFFFFF);
        }
        if (capacity > 1 && capacity <= 16) {
            for (int i = 1; i < capacity; i++) {
                int px = x + 2 + Math.round(102f * i / capacity);
                g.fill(px, y + 23, px + 1, y + 31, 0xFF373737);
            }
        }
    }

    private static Component phaseLabel(Contact contact) {
        var phase = Component.translatable(contact.phase().translationKey());
        if (contact.queue() > 0) phase.append(" (" + (contact.queue() + 1) + ")");
        return phase;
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
        if (VanillaGui.inside(mouseX, mouseY, left + 8, top + LIST_Y, LIST_WIDTH, LIST_HEIGHT)) {
            int row = (mouseY - top - LIST_Y) / ROW_HEIGHT;
            if (row < ROWS && scroll + row < contacts.size()) hovered = contacts.get(scroll + row).id();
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

        renderList(g, contacts, hovered);
        return hovered;
    }

    private void renderList(GuiGraphics g, List<Contact> contacts, int hovered) {
        int x = left + 8, y = top + LIST_Y;
        VanillaGui.well(g, x - 1, y - 1, LIST_WIDTH + 2, LIST_HEIGHT + 2);
        VanillaGui.well(g, left + SCROLL_X - 1, y - 1, 14, LIST_HEIGHT + 2);
        VanillaGui.scroller(g, left + SCROLL_X, thumbY(), maxScroll() > 0);
        if (contacts.isEmpty()) {
            g.drawCenteredString(font, Component.translatable("gui.tacz_sewv.queue.empty"),
                    x + LIST_WIDTH / 2, y + LIST_HEIGHT / 2 - 4, VanillaGui.NEUTRAL);
            return;
        }
        for (int row = 0; row < ROWS && scroll + row < contacts.size(); row++) {
            Contact contact = contacts.get(scroll + row);
            int ry = y + row * ROW_HEIGHT;
            boolean selected = contact.id() == hovered;
            g.blitNineSliced(PANEL, x, ry, LIST_WIDTH, ROW_HEIGHT, 3, 3, 16, 16, 32, 0);
            if (selected) g.fill(x + 1, ry + 1, x + LIST_WIDTH - 1, ry + ROW_HEIGHT - 1, 0x60FFFFFF);
            VanillaGui.well(g, x + 3, ry + 3, 17, 17);
            g.fill(x + 4, ry + 4, x + 19, ry + 19, 0xFF373737);
            g.fill(x + 8, ry + 8, x + 15, ry + 15, color(contact.phase()));
            var label = "#" + contact.id() + " " + contact.name().getString();
            g.drawString(font, VanillaGui.clip(font, label, LIST_WIDTH - 26), x + 23, ry + 3, 0x1C1C1C, false);
            g.drawString(font, VanillaGui.clip(font, phaseLabel(contact).getString(), LIST_WIDTH - 26),
                    x + 23, ry + 13, VanillaGui.LABEL, false);
        }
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
