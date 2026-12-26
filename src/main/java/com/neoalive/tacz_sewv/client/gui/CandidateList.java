package com.neoalive.tacz_sewv.client.gui;

import java.util.List;
import java.util.function.Function;

import javax.annotation.Nullable;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/** The autofill lines under a catalog's add box: a backdrop, three rows and a wheel scroll. */
final class CandidateList {

    private static final int LINES = 3;
    private static final int ROW_H = 10;
    static final int HEIGHT = LINES * ROW_H;
    private static final int BAR_W = 3;

    private List<String> items = List.of();
    private int scroll;
    private int left;
    private int top;
    private int width;

    void layout(int left, int top, int width) {
        this.left = left;
        this.top = top;
        this.width = width;
    }

    /** Keeps the scroll position when the same list is set again. */
    void set(List<String> next) {
        if (!next.equals(this.items)) this.scroll = 0;
        this.items = next;
    }

    boolean isEmpty() {
        return this.items.isEmpty();
    }

    /** The best match, which Tab and Enter take whatever the scroll is. */
    String first() {
        return this.items.get(0);
    }

    private boolean over(double mx, double my) {
        return !isEmpty() && mx >= this.left && mx < this.left + this.width && my >= this.top && my < this.top + HEIGHT;
    }

    @Nullable
    String at(double mx, double my) {
        if (!over(mx, my)) return null;
        int i = this.scroll + (int) ((my - this.top) / ROW_H);
        return i < this.items.size() ? this.items.get(i) : null;
    }

    boolean mouseScrolled(double mx, double my, double delta) {
        if (!over(mx, my)) return false;
        this.scroll = Math.max(0, Math.min(this.items.size() - LINES, this.scroll - (int) Math.signum(delta)));
        return true;
    }

    void render(GuiGraphics g, Font font, Function<String, String> line, boolean markFirst) {
        if (isEmpty()) return;
        g.fill(this.left - 1, this.top - 2, this.left + this.width + 1, this.top + HEIGHT, 0xFF555555);
        g.fill(this.left, this.top - 1, this.left + this.width, this.top + HEIGHT - 1, 0xF0101010);
        for (int row = 0; row < LINES && this.scroll + row < this.items.size(); row++) {
            int i = this.scroll + row;
            g.drawString(font, font.plainSubstrByWidth(line.apply(this.items.get(i)), this.width - BAR_W - 4),
                    this.left + 2, this.top + row * ROW_H, markFirst && i == 0 ? 0xFFFFFF55 : 0xFFB0B0B0, false);
        }
        if (this.items.size() <= LINES) return;
        int track = HEIGHT - 1;
        int thumb = Math.max(4, track * LINES / this.items.size());
        int y = this.top - 1 + (track - thumb) * this.scroll / (this.items.size() - LINES);
        g.fill(this.left + this.width - BAR_W, y, this.left + this.width, y + thumb, 0xFF999999);
    }
}
