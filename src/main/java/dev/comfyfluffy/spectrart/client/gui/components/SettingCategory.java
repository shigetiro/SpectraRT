package dev.comfyfluffy.spectrart.client.gui.components;

import dev.comfyfluffy.spectrart.client.gui.SpectraRtTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;

public enum SettingCategory {
    ENGINE("Engine", "Core & RT Backend", "⚡", "general_engine"),
    LIGHTING("Lighting", "GI & Radiance", "💡", "path_tracing_gi"),
    WATER("Water", "Caustics & Waves", "🌊", "water_caustics"),
    ATMOSPHERE("Atmosphere", "Sky & 3D Clouds", "☁", "clouds"),
    FOG("Fog & Rays", "Atmospheric Haze", "🌫", "god_rays"),
    UPSCALING("Upscaling", "DLSS & Frame Gen", "🚀", "dlss_upscaling"),
    PBR("Materials", "LabPBR & Relief", "🧱", "pbr_materials"),
    POST("Post-Process", "Bloom, HDR & Tonemap", "✨", "post_processing"),
    DIAGNOSTICS("Diagnostics", "Buffers & Timings", "🔍", "diagnostics");

    private final String shortName;
    private final String title;
    private final String iconGlyph;
    private final String defaultPreviewId;

    SettingCategory(String shortName, String title, String iconGlyph, String defaultPreviewId) {
        this.shortName = shortName;
        this.title = title;
        this.iconGlyph = iconGlyph;
        this.defaultPreviewId = defaultPreviewId;
    }

    public String getShortName() {
        return shortName;
    }

    public String getTitle() {
        return title;
    }

    public String getIconGlyph() {
        return iconGlyph;
    }

    public String getDefaultPreviewId() {
        return defaultPreviewId;
    }

    public void drawIcon(GuiGraphicsExtractor g, int x, int y, int size, int color) {
        int half = size / 2;
        switch (this) {
            case ENGINE -> {
                // Gear / Core icon
                g.outline(x + 2, y + 2, size - 4, size - 4, color);
                g.fill(x + half - 2, y + half - 2, x + half + 2, y + half + 2, color);
                g.fill(x + half - 1, y, x + half + 1, y + 3, color);
                g.fill(x + half - 1, y + size - 3, x + half + 1, y + size, color);
                g.fill(x, y + half - 1, x + 3, y + half + 1, color);
                g.fill(x + size - 3, y + half - 1, x + size, y + half + 1, color);
            }
            case LIGHTING -> {
                // Sun / Lightbulb icon
                g.fill(x + half - 3, y + 2, x + half + 3, y + size - 5, color);
                g.fill(x + 2, y + half - 3, x + size - 2, y + half + 1, color);
                g.fill(x + half - 2, y + size - 4, x + half + 2, y + size - 1, color);
            }
            case WATER -> {
                // Wave icon
                g.fill(x + 2, y + half, x + half, y + half + 2, color);
                g.fill(x + half, y + half - 3, x + size - 2, y + half - 1, color);
                g.fill(x + 2, y + half + 4, x + half, y + half + 6, color);
                g.fill(x + half, y + half + 1, x + size - 2, y + half + 3, color);
            }
            case ATMOSPHERE -> {
                // Cloud / Moon icon
                g.fill(x + 3, y + half + 1, x + size - 3, y + size - 2, color);
                g.fill(x + 5, y + half - 2, x + half + 2, y + half + 2, color);
                g.fill(x + half, y + 3, x + size - 5, y + half + 2, color);
            }
            case FOG -> {
                // Horizontal haze bars
                g.fill(x + 2, y + 3, x + size - 2, y + 5, color);
                g.fill(x + 5, y + half - 1, x + size - 5, y + half + 1, color);
                g.fill(x + 2, y + size - 5, x + size - 2, y + size - 3, color);
            }
            case UPSCALING -> {
                // Speed rocket / chevron
                g.fill(x + half - 1, y + 2, x + half + 1, y + size - 4, color);
                g.fill(x + 3, y + half + 2, x + half, y + half + 4, color);
                g.fill(x + half, y + half + 2, x + size - 3, y + half + 4, color);
            }
            case PBR -> {
                // Cube / Brick icon
                g.outline(x + 2, y + 2, size - 4, size - 4, color);
                g.fill(x + 2, y + half, x + size - 2, y + half + 1, color);
                g.fill(x + half, y + 2, x + half + 1, y + half, color);
            }
            case POST -> {
                // Sparkle / Star icon
                g.fill(x + half - 1, y + 1, x + half + 1, y + size - 1, color);
                g.fill(x + 1, y + half - 1, x + size - 1, y + half + 1, color);
                g.fill(x + half - 2, y + half - 2, x + half + 2, y + half + 2, color);
            }
            case DIAGNOSTICS -> {
                // Graph / Monitor icon
                g.outline(x + 2, y + 2, size - 4, size - 6, color);
                g.fill(x + half - 1, y + size - 4, x + half + 1, y + size - 1, color);
                g.fill(x + 4, y + half + 1, x + 6, y + half + 3, color);
                g.fill(x + 8, y + half - 2, x + 10, y + half + 3, color);
                g.fill(x + 12, y + 4, x + 14, y + half + 3, color);
            }
        }
    }
}
