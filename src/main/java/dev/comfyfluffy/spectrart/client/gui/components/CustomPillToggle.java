package dev.comfyfluffy.spectrart.client.gui.components;

import dev.comfyfluffy.spectrart.client.gui.SpectraRtTheme;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.sounds.SoundEvents;

import java.util.function.Consumer;

public class CustomPillToggle {
    private int x;
    private int y;
    private int width = 42;
    private int height = 18;
    private boolean value;
    private final Consumer<Boolean> onToggle;
    private boolean hovered;
    private float animationProgress; // 0.0 (off) to 1.0 (on)

    public CustomPillToggle(boolean initialValue, Consumer<Boolean> onToggle) {
        this.value = initialValue;
        this.animationProgress = initialValue ? 1.0f : 0.0f;
        this.onToggle = onToggle;
    }

    public void setPosition(int x, int y) {
        this.x = x;
        this.y = y;
    }

    public void setSize(int width, int height) {
        this.width = width;
        this.height = height;
    }

    public int getX() {
        return x;
    }

    public int getY() {
        return y;
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    public boolean getValue() {
        return value;
    }

    public void setValue(boolean value) {
        this.value = value;
    }

    public void render(GuiGraphicsExtractor g, Font font, int mouseX, int mouseY, float partialTick) {
        this.hovered = mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + height;

        // Smooth animation transition towards target value
        float target = value ? 1.0f : 0.0f;
        animationProgress += (target - animationProgress) * Math.min(1.0f, partialTick * 0.35f + 0.15f);
        if (Math.abs(target - animationProgress) < 0.01f) {
            animationProgress = target;
        }

        // Background Capsule
        int rOff = 0x24, gOff = 0x2C, bOff = 0x3D;
        int rOn = 0x00, gOn = 0x90, bOn = 0xE0;
        int rCurrent = (int) (rOff + (rOn - rOff) * animationProgress);
        int gCurrent = (int) (gOff + (gOn - gOff) * animationProgress);
        int bCurrent = (int) (bOff + (bOn - bOff) * animationProgress);
        int bgColor = 0xFF000000 | (rCurrent << 16) | (gCurrent << 8) | bCurrent;

        int borderColor = value
                ? (hovered ? SpectraRtTheme.CYAN_HOVER : SpectraRtTheme.CYAN_PRIMARY)
                : (hovered ? SpectraRtTheme.BORDER_HOVER : SpectraRtTheme.BORDER_SUBTLE);

        // Render rounded pill background
        g.fill(x + 2, y, x + width - 2, y + height, bgColor);
        g.fill(x, y + 2, x + width, y + height - 2, bgColor);
        g.outline(x, y, width, height, borderColor);

        // Active Cyan Glow when ON
        if (animationProgress > 0.1f) {
            int glowAlpha = (int) (0x44 * animationProgress);
            g.fill(x + 2, y + 2, x + width - 2, y + height - 2, (glowAlpha << 24) | 0x00E5FF);
        }

        // Sliding Thumb Circle
        int thumbRadius = (height - 4) / 2;
        int thumbMinX = x + 2 + thumbRadius;
        int thumbMaxX = x + width - 2 - thumbRadius;
        int thumbCenterX = (int) (thumbMinX + (thumbMaxX - thumbMinX) * animationProgress);
        int thumbCenterY = y + height / 2;

        int thumbColor = value ? 0xFFFFFFFF : (hovered ? 0xFFCBD5E1 : 0xFF94A3B8);

        g.fill(thumbCenterX - thumbRadius, thumbCenterY - thumbRadius + 1, thumbCenterX + thumbRadius, thumbCenterY + thumbRadius - 1, thumbColor);
        g.fill(thumbCenterX - thumbRadius + 1, thumbCenterY - thumbRadius, thumbCenterX + thumbRadius - 1, thumbCenterY + thumbRadius, thumbColor);

        // Status text on side
        String label = value ? "ON" : "OFF";
        int labelColor = value ? SpectraRtTheme.CYAN_PRIMARY : SpectraRtTheme.TEXT_MUTED;
        g.text(font, label, x + width + 6, y + (height - font.lineHeight) / 2 + 1, labelColor, false);
    }

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (mouseX >= x - 2 && mouseX <= x + width + 28 && mouseY >= y && mouseY <= y + height) {
            this.value = !this.value;
            if (onToggle != null) {
                onToggle.accept(this.value);
            }
            return true;
        }
        return false;
    }
}
