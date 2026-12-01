package com.neoalive.tacz_sewv.client.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

import com.neoalive.tacz_sewv.TaczSewv;

/**
 * Shared bits of the vanilla styled block screens (FOB, runway, helipad): the icon sheet, the
 * stonecutter scroller and the text colours. Panels are 256x256 sheets with the panel at 0,0.
 */
public final class VanillaGui {

    public static final ResourceLocation ICONS = new ResourceLocation(TaczSewv.MODID, "textures/gui/sewv_gui_icons.png");
    public static final int ICONS_W = 128;
    public static final int ICONS_H = 96;
    public static final ResourceLocation SCROLLER = new ResourceLocation("textures/gui/container/stonecutter.png");

    public static final int LABEL = 0x404040;
    public static final int OK = 0x80FF20;
    public static final int BAD = 0xFF6060;
    public static final int WARN = 0xFFFF55;
    public static final int NEUTRAL = 0xE0E0E0;

    // icon sheet, 16x16 unless noted
    public static final int ICON_OK_U = 0, ICON_OK_V = 0;
    public static final int ICON_BAD_U = 16, ICON_BAD_V = 0;
    public static final int ICON_UNKNOWN_U = 32, ICON_UNKNOWN_V = 0;
    public static final int ICON_THREAT_IDLE_U = 48, ICON_THREAT_U = 64;
    public static final int ICON_ALARM_LIT_U = 80, ICON_ALARM_DIM_U = 96;
    public static final int ICON_PAD_FREE_U = 112, ICON_PAD_FREE_V = 0;
    public static final int ICON_PAD_BUSY_U = 0, ICON_PAD_BUSY_V = 16;
    public static final int ICON_EYE_OPEN_U = 16, ICON_EYE_SHUT_U = 32, ICON_FLIP_U = 48, ICON_GLYPH_V = 16;
    public static final int CHECKBOX_V = 32, CHECKBOX_SIZE = 9;
    public static final int TILE_V = 48;
    public static final int PAVEMENT_U = 0, SLOT_U = 16, RUN_U = 32;
    public static final int THRESHOLD_U = 64, THRESHOLD_W = 6, THRESHOLD_H = 30;
    public static final int ARROW_U = 72, ARROW_SIZE = 7;
    public static final int DASH_U = 80, DASH_W = 8;

    private VanillaGui() {}

    public static void panel(GuiGraphics g, ResourceLocation tex, int x, int y, int w, int h) {
        g.blit(tex, x, y, 0, 0, w, h, 256, 256);
    }

    public static void icon(GuiGraphics g, int u, int v, int x, int y) {
        sprite(g, u, v, 16, 16, x, y);
    }

    public static void sprite(GuiGraphics g, int u, int v, int w, int h, int x, int y) {
        g.blit(ICONS, x, y, u, v, w, h, ICONS_W, ICONS_H);
    }

    /** Repeats a 16x16 tile over the rect, cropping the last row and column. */
    public static void tile(GuiGraphics g, int u, int v, int x, int y, int w, int h) {
        for (int ty = 0; ty < h; ty += 16) {
            for (int tx = 0; tx < w; tx += 16) {
                sprite(g, u, v, Math.min(16, w - tx), Math.min(16, h - ty), x + tx, y + ty);
            }
        }
    }

    /** 16x16 source with a 2px border; the edges and centre repeat rather than stretch. */
    public static void nineSlice(GuiGraphics g, int u, int v, int x, int y, int w, int h) {
        nineSlice(g, ICONS, ICONS_W, ICONS_H, u, v, x, y, w, h);
    }

    public static void nineSlice(GuiGraphics g, ResourceLocation tex, int texW, int texH, int u, int v, int x, int y,
                                 int w, int h) {
        int b = 2;
        if (w < b * 2 || h < b * 2) {
            g.blit(tex, x, y, u + b, v + b, Math.min(w, 12), Math.min(h, 12), texW, texH);
            return;
        }
        int iw = w - b * 2;
        int ih = h - b * 2;
        g.blit(tex, x, y, u, v, b, b, texW, texH);
        g.blit(tex, x + w - b, y, u + 16 - b, v, b, b, texW, texH);
        g.blit(tex, x, y + h - b, u, v + 16 - b, b, b, texW, texH);
        g.blit(tex, x + w - b, y + h - b, u + 16 - b, v + 16 - b, b, b, texW, texH);
        for (int tx = 0; tx < iw; tx += 12) {
            int cw = Math.min(12, iw - tx);
            g.blit(tex, x + b + tx, y, u + b, v, cw, b, texW, texH);
            g.blit(tex, x + b + tx, y + h - b, u + b, v + 16 - b, cw, b, texW, texH);
        }
        for (int ty = 0; ty < ih; ty += 12) {
            int ch = Math.min(12, ih - ty);
            g.blit(tex, x, y + b + ty, u, v + b, b, ch, texW, texH);
            g.blit(tex, x + w - b, y + b + ty, u + 16 - b, v + b, b, ch, texW, texH);
            for (int tx = 0; tx < iw; tx += 12) {
                g.blit(tex, x + b + tx, y + b + ty, u + b, v + b, Math.min(12, iw - tx), ch, texW, texH);
            }
        }
    }

    /** A recessed slot like the panel wells: dark top and left, white bottom and right. */
    public static void well(GuiGraphics g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, 0xFF8B8B8B);
        g.fill(x, y, x + w - 1, y + 1, 0xFF373737);
        g.fill(x, y, x + 1, y + h - 1, 0xFF373737);
        g.fill(x + 1, y + h - 1, x + w, y + h, 0xFFFFFFFF);
        g.fill(x + w - 1, y + 1, x + w, y + h, 0xFFFFFFFF);
    }

    /** Engraved 2px rule, shadow over highlight. */
    public static void rule(GuiGraphics g, int x0, int x1, int y) {
        if (x1 <= x0) return;
        g.fill(x0, y, x1, y + 1, 0xFF555555);
        g.fill(x0 + 1, y + 1, x1 + 1, y + 2, 0xFFFFFFFF);
    }

    public static void scroller(GuiGraphics g, int x, int y, boolean enabled) {
        g.blit(SCROLLER, x, y, enabled ? 176 : 188, 0, 12, 15, 256, 256);
    }

    /** The text cut to fit, with an ellipsis when cut. */
    public static String clip(Font font, String text, int maxW) {
        if (font.width(text) <= maxW) return text;
        String dots = "...";
        return font.plainSubstrByWidth(text, Math.max(0, maxW - font.width(dots))) + dots;
    }

    public static boolean clipped(Font font, String text, int maxW) {
        return font.width(text) > maxW;
    }

    public static boolean inside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }
}
