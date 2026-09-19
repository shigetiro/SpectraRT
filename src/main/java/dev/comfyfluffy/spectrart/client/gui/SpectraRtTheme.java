package dev.comfyfluffy.spectrart.client.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

public final class SpectraRtTheme {

    // Backgrounds & Surface Colors
    public static final int BG_DARK = 0xFF0B0E14;
    public static final int BG_PANEL = 0xEE111622;
    public static final int BG_CARD = 0xFF161C2B;
    public static final int BG_HEADER = 0xF40E121B;
    public static final int BG_FOOTER = 0xF40E121B;
    public static final int BG_ROW_NORMAL = 0x55151B27;
    public static final int BG_ROW_HOVER = 0x991E293B;
    public static final int BG_ROW_SELECTED = 0xCC1A2C42;

    // Borders & Dividers
    public static final int BORDER_SUBTLE = 0xFF222B3D;
    public static final int BORDER_HOVER = 0xFF3B4861;
    public static final int BORDER_ACTIVE = 0xFF00E5FF;
    public static final int BORDER_CARD = 0xFF1E283D;

    // Accent Colors
    public static final int CYAN_PRIMARY = 0xFF00E5FF;
    public static final int CYAN_HOVER = 0xFF38EDFF;
    public static final int CYAN_DIM = 0xFF0088A8;
    public static final int CYAN_GLOW = 0x4400E5FF;
    public static final int PURPLE_ACCENT = 0xFF9D4EDD;
    public static final int BLUE_ACCENT = 0xFF3B82F6;

    // Status Colors
    public static final int SUCCESS_GREEN = 0xFF00F59B;
    public static final int WARNING_AMBER = 0xFFFFB800;
    public static final int DANGER_RED = 0xFFFF3366;

    // Typography
    public static final int TEXT_PRIMARY = 0xFFFFFFFF;
    public static final int TEXT_SECONDARY = 0xFF94A3B8;
    public static final int TEXT_MUTED = 0xFF64748B;
    public static final int TEXT_CYAN = 0xFF38BDF8;
    public static final int TEXT_AMBER = 0xFFFCD34D;
    public static final int TEXT_GREEN = 0xFF6EE7B7;
    public static final int TEXT_RED = 0xFFFCA5A5;

    private SpectraRtTheme() {}

    public static int applyOpacity(int argb, float opacity) {
        int a = (argb >>> 24);
        int scaledA = Math.clamp((int) (a * Math.clamp(opacity, 0.0f, 1.0f)), 0, 255);
        return (scaledA << 24) | (argb & 0x00FFFFFF);
    }

    public static int getBgDark(float opacity) {
        int baseAlpha = (int) (0xDF * Math.clamp(opacity, 0.20f, 1.0f));
        return (baseAlpha << 24) | (BG_DARK & 0x00FFFFFF);
    }

    public static int getBgPanel(float opacity) {
        int baseAlpha = (int) (0xEE * Math.clamp(opacity, 0.20f, 1.0f));
        return (baseAlpha << 24) | (BG_PANEL & 0x00FFFFFF);
    }

    public static int getBgCard(float opacity) {
        int baseAlpha = (int) (0xF4 * Math.clamp(opacity, 0.20f, 1.0f));
        return (baseAlpha << 24) | (BG_CARD & 0x00FFFFFF);
    }

    public static int getBgHeader(float opacity) {
        int baseAlpha = (int) (0xF4 * Math.clamp(opacity, 0.20f, 1.0f));
        return (baseAlpha << 24) | (BG_HEADER & 0x00FFFFFF);
    }

    public static int getBgFooter(float opacity) {
        int baseAlpha = (int) (0xF4 * Math.clamp(opacity, 0.20f, 1.0f));
        return (baseAlpha << 24) | (BG_FOOTER & 0x00FFFFFF);
    }

    public static void drawCard(GuiGraphicsExtractor g, int x, int y, int width, int height, int bgColor, int borderColor) {
        g.fill(x, y, x + width, y + height, bgColor);
        g.outline(x, y, width, height, borderColor);
    }

    public static void drawHeaderBanner(GuiGraphicsExtractor g, int x, int y, int width, int height) {
        drawHeaderBanner(g, x, y, width, height, 1.0f);
    }

    public static void drawHeaderBanner(GuiGraphicsExtractor g, int x, int y, int width, int height, float opacity) {
        g.fill(x, y, x + width, y + height, getBgHeader(opacity));
        g.fill(x, y + height - 1, x + width, y + height, applyOpacity(BORDER_SUBTLE, opacity));
        // Subtle cyan highlight line under header
        g.fill(x, y + height - 2, x + Math.min(width, 180), y + height - 1, CYAN_PRIMARY);
    }

    public static void drawFooterBanner(GuiGraphicsExtractor g, int x, int y, int width, int height) {
        drawFooterBanner(g, x, y, width, height, 1.0f);
    }

    public static void drawFooterBanner(GuiGraphicsExtractor g, int x, int y, int width, int height, float opacity) {
        g.fill(x, y, x + width, y + height, getBgFooter(opacity));
        g.fill(x, y, x + width, y + 1, applyOpacity(BORDER_SUBTLE, opacity));
    }

    public static void drawBadge(GuiGraphicsExtractor g, Font font, String text, int x, int y, int bgColor, int textColor, int borderColor) {
        int textWidth = font.width(text);
        int padH = 4;
        int padV = 2;
        int badgeW = textWidth + padH * 2;
        int badgeH = font.lineHeight + padV * 2 - 1;
        g.fill(x, y, x + badgeW, y + badgeH, bgColor);
        if (borderColor != 0) {
            g.outline(x, y, badgeW, badgeH, borderColor);
        }
        g.text(font, text, x + padH, y + padV, textColor, false);
    }

    public static void drawPrismLogo(GuiGraphicsExtractor g, int x, int y, int size) {
        // Geometric SpectraRT Prism Logo
        int half = size / 2;
        // Top triangle (Cyan)
        g.fill(x + half - 2, y, x + half + 2, y + half, CYAN_PRIMARY);
        g.fill(x, y + half, x + size, y + half + 2, CYAN_PRIMARY);
        g.fill(x + 2, y + half + 2, x + half, y + size, PURPLE_ACCENT);
        g.fill(x + half, y + half + 2, x + size - 2, y + size, BLUE_ACCENT);
        // Center core glow
        g.fill(x + half - 2, y + half - 2, x + half + 2, y + half + 2, 0xFFFFFFFF);
    }
}
