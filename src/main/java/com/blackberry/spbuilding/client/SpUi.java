package com.blackberry.spbuilding.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * 畫面的小工具：顏色照對話編輯器（VS Code 深色那一套）、圓角用實際像素畫（不會一格一格的鋸齒）。
 */
final class SpUi {

    static final int BG = 0xF21b1b1e, BG2 = 0xFF1f1f22, S1 = 0xFF232327, S2 = 0xFF2a2a2f, S3 = 0xFF323238;
    static final int LINE = 0xFF38383f, LINE2 = 0xFF4a4a52;
    static final int FG = 0xFFd6d6dc, FG2 = 0xFFa9a9b2, DIM = 0xFF7f7f88;
    static final int ACC = 0xFF3794ff, ACC2 = 0xFF007acc, ACCBG = 0x333794ff;
    static final int RED = 0xFFf14c4c, REDBG = 0x33f14c4c, GRN = 0xFF89d185, YEL = 0xFFdcdcaa, ORG = 0xFFce9178;
    static final int WHITE = 0xFFFFFFFF;

    private SpUi() {}

    static float scale() {
        return (float) Minecraft.getInstance().getWindow().getGuiScale();
    }

    /** 顏色乘上透明度 */
    static int alpha(int col, float a) {
        int al = Math.round(((col >>> 24) & 0xFF) * Math.max(0f, Math.min(1f, a)));
        return (al << 24) | (col & 0xFFFFFF);
    }

    /** 兩個顏色之間 */
    static int mix(int c1, int c2, float t) {
        t = Math.max(0f, Math.min(1f, t));
        int a = Math.round(((c1 >>> 24) & 255) + (((c2 >>> 24) & 255) - ((c1 >>> 24) & 255)) * t);
        int r = Math.round(((c1 >> 16) & 255) + (((c2 >> 16) & 255) - ((c1 >> 16) & 255)) * t);
        int g = Math.round(((c1 >> 8) & 255) + (((c2 >> 8) & 255) - ((c1 >> 8) & 255)) * t);
        int b = Math.round((c1 & 255) + ((c2 & 255) - (c1 & 255)) * t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /** 圓角矩形（GUI 座標；r = 圓角半徑） */
    static void round(GuiGraphicsExtractor g, float x, float y, float w, float h, float r, int col) {
        if (w <= 0 || h <= 0 || (col >>> 24) == 0) return;
        float s = scale();
        int px = Math.round(x * s), py = Math.round(y * s), pw = Math.round(w * s), ph = Math.round(h * s);
        int pr = Math.round(Math.min(r, Math.min(w, h) / 2f) * s);
        g.pose().pushMatrix();
        g.pose().scale(1f / s, 1f / s);
        if (pr <= 0) {
            g.fill(px, py, px + pw, py + ph, col);
        } else {
            g.fill(px, py + pr, px + pw, py + ph - pr, col);
            for (int i = 0; i < pr; i++) {
                double dy = pr - i - 0.5;
                int in = (int) Math.round(pr - Math.sqrt(Math.max(0, pr * (double) pr - dy * dy)));
                g.fill(px + in, py + i, px + pw - in, py + i + 1, col);
                g.fill(px + in, py + ph - 1 - i, px + pw - in, py + ph - i, col);
            }
        }
        g.pose().popMatrix();
    }

    /** 有框線的圓角矩形（框線 1 個實際像素） */
    static void card(GuiGraphicsExtractor g, float x, float y, float w, float h, float r, int bg, int border) {
        float one = 1f / scale();
        round(g, x, y, w, h, r, border);
        round(g, x + one, y + one, w - 2 * one, h - 2 * one, Math.max(0, r - one), bg);
    }

    /** 一顆膠囊按鈕；回傳寬度 */
    static void pill(GuiGraphicsExtractor g, Font font, String label, float x, float y, float w, float h, int bg, int fg) {
        round(g, x, y, w, h, h / 2f, bg);
        text(g, font, label, x + (w - font.width(label)) / 2f, y + (h - 8) / 2f, fg);
    }

    /** 文字（可以是小數座標） */
    static void text(GuiGraphicsExtractor g, Font font, String s, float x, float y, int col) {
        g.pose().pushMatrix();
        g.pose().translate(x - (int) x, y - (int) y);
        g.text(font, s, (int) x, (int) y, col, false);
        g.pose().popMatrix();
    }

    /** 太長就截掉加 … */
    static String fit(Font font, String s, int w) {
        if (font.width(s) <= w) return s;
        return font.plainSubstrByWidth(s, Math.max(0, w - font.width("…"))) + "…";
    }

    /** 往目標值靠近（每幀叫一次；越大越快） */
    static float approach(float cur, float target, float speed, float dtSec) {
        return cur + (target - cur) * (1f - (float) Math.exp(-speed * dtSec));
    }

    /** 彈一下的曲線（0~1） */
    static float ease(float t) {
        t = Math.max(0f, Math.min(1f, t));
        return 1f - (1f - t) * (1f - t) * (1f - t);
    }
}
