package com.neoalive.tacz_sewv.client.xaero;

import java.util.List;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;

import com.neoalive.tacz_sewv.client.radial.OrderQueueClient;

/** The wheel's order queue on the World Map: running order first, the rest after, bottom right. */
public final class MapQueuePanel {

    private static final int PAD = 5;
    private static final int MARGIN = 6;
    private static final int MIN_W = 90;
    private static final int MAX_ROWS = 8;
    private static final long FLASH_MS = 600;

    private MapQueuePanel() {}

    /** Draws with its bottom edge at {@code bottom}, right edge at {@code right}. */
    public static void render(GuiGraphics g, Font font, int right, int bottom) {
        boolean on = OrderQueueClient.isOn();
        boolean flash = System.currentTimeMillis() - OrderQueueClient.toggledAtMs() < FLASH_MS;
        if (!on && !flash) return;
        String title = I18n.get("gui.tacz_sewv.map.queue.title") + " "
                + I18n.get(on ? "gui.tacz_sewv.map.queue.on" : "gui.tacz_sewv.map.queue.off");
        List<String> labels = on ? OrderQueueClient.labels() : List.of();
        int rows = Math.min(labels.size(), MAX_ROWS);
        int w = Math.max(MIN_W, font.width(title) + PAD * 2);
        for (int i = 0; i < rows; i++) w = Math.max(w, font.width(labels.get(i)) + PAD * 2 + 10);
        int h = XaeroTheme.LINE_H + rows * XaeroTheme.LINE_H + (rows > 0 ? PAD : 0);
        int x = right - MARGIN - w;
        int y = bottom - MARGIN - h;
        XaeroTheme.panel(g, x, y, w, h, false);
        XaeroTheme.titleRow(g, font, x, y, w, XaeroTheme.LINE_H, title);
        int ry = y + XaeroTheme.LINE_H + 2;
        for (int i = 0; i < rows; i++) {
            String s = (i + 1) + ". " + labels.get(i);
            XaeroTheme.text(g, font, XaeroTheme.fit(font, s, w - PAD * 2), x + PAD, ry,
                    i == 0 ? XaeroTheme.GOLD : XaeroTheme.DIM);
            ry += XaeroTheme.LINE_H;
        }
    }
}
