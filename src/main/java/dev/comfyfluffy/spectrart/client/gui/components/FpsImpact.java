package dev.comfyfluffy.spectrart.client.gui.components;

public enum FpsImpact {
    VERY_LOW("Very Low (<2%)", 1, 0xFF00F59B, 0xFF104028),
    LOW("Low (2-5%)", 2, 0xFF22C55E, 0xFF123E22),
    MODERATE("Moderate (5-12%)", 3, 0xFFFFB800, 0xFF4A3800),
    HIGH("High (15-25%)", 4, 0xFFFF7B00, 0xFF4A2400),
    VERY_HIGH("Very High (25%+)", 5, 0xFFFF3366, 0xFF4D0F1F);

    private final String label;
    private final int level; // 1 to 5
    private final int color;
    private final int bgBadgeColor;

    FpsImpact(String label, int level, int color, int bgBadgeColor) {
        this.label = label;
        this.level = level;
        this.color = color;
        this.bgBadgeColor = bgBadgeColor;
    }

    public String getLabel() {
        return label;
    }

    public int getLevel() {
        return level;
    }

    public int getColor() {
        return color;
    }

    public int getBgBadgeColor() {
        return bgBadgeColor;
    }
}
