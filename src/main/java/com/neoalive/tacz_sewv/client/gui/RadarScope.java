package com.neoalive.tacz_sewv.client.gui;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.math.Axis;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

final class RadarScope {

    static final ResourceLocation RADAR = new ResourceLocation("superbwarfare", "textures/gui/radar.png");
    private static final ResourceLocation SCAN = new ResourceLocation("superbwarfare", "textures/gui/radar_scan.png");
    static final int ATLAS_W = 358, ATLAS_H = 328;
    static final int WIDTH = 163, HEIGHT = 166, CX = 81, CY = 84, RADIUS = 74;

    private RadarScope() {}

    static void background(GuiGraphics g, int x, int y, boolean sweep) {
        g.blit(RADAR, x, y, 0, 0, WIDTH, HEIGHT, ATLAS_W, ATLAS_H);
        sweep(g, x, y, sweep);
    }

    static void insetBackground(GuiGraphics g, int x, int y, boolean sweep) {
        g.blit(RADAR, x + 7, y + 10, 7, 10, 148, 148, ATLAS_W, ATLAS_H);
        sweep(g, x, y, sweep);
    }

    private static void sweep(GuiGraphics g, int x, int y, boolean sweep) {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        if (sweep) {
            g.pose().pushPose();
            g.pose().rotateAround(Axis.ZP.rotationDegrees(System.currentTimeMillis() % 36000000 / 30f),
                    x + 9 + 145 / 2f, y + 12 + 145 / 2f, 0f);
            g.blit(SCAN, x + 9, y + 12, 0, 0, 145, 145, 145, 145);
            g.pose().popPose();
        }
    }

    static void grid(GuiGraphics g, int x, int y) {
        RenderSystem.blendFunc(GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE);
        g.blit(RADAR, x + 8, y + 11, 0, 167, 147, 147, ATLAS_W, ATLAS_H);
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableBlend();
    }
}
