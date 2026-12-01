package com.neoalive.tacz_sewv.client.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

import com.neoalive.tacz_sewv.TaczSewv;

/**
 * Shared bits of the vanilla styled block screens (FOB, runway, helipad): the icon sheet, the
 * stonecutter scroller and the text colours. Panels are 256x256 sheets with the panel at 0,0.
 */
final class VanillaGui {

    static final ResourceLocation ICONS = new ResourceLocation(TaczSewv.MODID, "textures/gui/sewv_gui_icons.png");
    static final int ICONS_W = 128;
    static final int ICONS_H = 96;
    static final ResourceLocation SCROLLER = new ResourceLocation("textures/gui/container/stonecutter.png");

    static final int LABEL = 0x404040;
    static final int OK = 0x80FF20;
    static final int BAD = 0xFF6060;
    static final int WARN = 0xFFFF55;
    static final int NEUTRAL = 0xE0E0E0;

    // icon sheet, 16x16 unless noted
    static final int ICON_OK_U = 0, ICON_OK_V = 0;
    static final int ICON_BAD_U = 16, ICON_BAD_V = 0;
    static final int ICON_UNKNOWN_U = 32, ICON_UNKNOWN_V = 0;
    static final int ICON_THREAT_IDLE_U = 48, ICON_THREAT_U = 64;
    static final int ICON_ALARM_LIT_U = 80, ICON_ALARM_DIM_U = 96;
    static final int ICON_PAD_FREE_U = 112, ICON_PAD_FREE_V = 0;
    static final int ICON_PAD_BUSY_U = 0, ICON_PAD_BUSY_V = 16;
    static final int ICON_EYE_OPEN_U = 16, ICON_EYE_SHUT_U = 32, ICON_FLIP_U = 48, ICON_GLYPH_V = 16;
    static final int CHECKBOX_V = 32, CHECKBOX_SIZE = 9;
    static final int TILE_V = 48;
    static final int PAVEMENT_U = 0, SLOT_U = 16, RUN_U = 32;
    static final int THRESHOLD_U = 64, THRESHOLD_W = 6, THRESHOLD_H = 30;
    static final int ARROW_U = 72, ARROW_SIZE = 7;
    static final int DASH_U = 80, DASH_W = 8;

    private VanillaGui() {}

    static void panel(GuiGraphics g, ResourceLocation tex, int x, int y, int w, int h) {
        g.blit(tex, x, y, 0, 0, w, h, 256, 256);
    }

    static void icon(GuiGraphics g, int u, int v, int x, int y) {
        sprite(g, u, v, 16, 16, x, y);
    }

    static void sprite(GuiGraphics g, int u, int v, int w, int h, int x, int y) {
        g.blit(ICONS, x, y, u, v, w, h, ICONS_W, ICONS_H);
    }

    /** Repeats a 16x16 tile over the rect, cropping the last row and column. */
    static void tile(GuiGraphics g, int u, int v, int x, int y, int w, int h) {
        for (int ty = 0; ty < h; ty += 16) {
            for (int tx = 0; tx < w; tx += 16) {
                sprite(g, u, v, Math.min(16, w - tx), Math.min(16, h - ty), x + tx, y + ty);
            }
        }
    }

    /** 16x16 source with a 2px border; the edges and centre repeat rather than stretch. */
    static void nineSlice(GuiGraphics g, int u, int v, int x, int y, int w, int h) {
        int b = 2;
        if (w < b * 2 || h < b * 2) {
            sprite(g, u + b, v + b, Math.min(w, 12), Math.min(h, 12), x, y);
            return;
        }
        int iw = w - b * 2;
        int ih = h - b * 2;
        sprite(g, u, v, b, b, x, y);
        sprite(g, u + 16 - b, v, b, b, x + w - b, y);
        sprite(g, u, v + 16 - b, b, b, x, y + h - b);
        sprite(g, u + 16 - b, v + 16 - b, b, b, x + w - b, y + h - b);
        for (int tx = 0; tx < iw; tx += 12) {
            int cw = Math.min(12, iw - tx);
            sprite(g, u + b, v, cw, b, x + b + tx, y);
            sprite(g, u + b, v + 16 - b, cw, b, x + b + tx, y + h - b);
        }
        for (int ty = 0; ty < ih; ty += 12) {
            int ch = Math.min(12, ih - ty);
            sprite(g, u, v + b, b, ch, x, y + b + ty);
            sprite(g, u + 16 - b, v + b, b, ch, x + w - b, y + b + ty);
            for (int tx = 0; tx < iw; tx += 12) {
                sprite(g, u + b, v + b, Math.min(12, iw - tx), ch, x + b + tx, y + b + ty);
            }
        }
    }

    static void scroller(GuiGraphics g, int x, int y, boolean enabled) {
        g.blit(SCROLLER, x, y, enabled ? 176 : 188, 0, 12, 15, 256, 256);
    }

    /** The text cut to fit, with an ellipsis when cut. */
    static String clip(Font font, String text, int maxW) {
        if (font.width(text) <= maxW) return text;
        String dots = "...";
        return font.plainSubstrByWidth(text, Math.max(0, maxW - font.width(dots))) + dots;
    }

    static boolean clipped(Font font, String text, int maxW) {
        return font.width(text) > maxW;
    }

    static boolean inside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }
}
