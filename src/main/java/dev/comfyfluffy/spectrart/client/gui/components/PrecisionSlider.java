package dev.comfyfluffy.spectrart.client.gui.components;

import dev.comfyfluffy.spectrart.client.gui.SpectraRtTheme;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.function.Consumer;
import java.util.function.Function;

public class PrecisionSlider {
    private int x;
    private int y;
    private int width = 160;
    private int height = 20;
    private final double min;
    private final double max;
    private final double step;
    private double value;
    private final Function<Double, String> formatter;
    private final Consumer<Double> onChange;
    private boolean dragging;
    private boolean hovered;

    public PrecisionSlider(double min, double max, double step, double initialValue, Function<Double, String> formatter, Consumer<Double> onChange) {
        this.min = min;
        this.max = max;
        this.step = step;
        this.value = clamp(initialValue);
        this.formatter = formatter;
        this.onChange = onChange;
    }

    private double clamp(double v) {
        if (step > 0) {
            v = Math.round((v - min) / step) * step + min;
        }
        return Math.clamp(v, min, max);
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

    public double getValue() {
        return value;
    }

    public void setValue(double value) {
        this.value = clamp(value);
    }

    public boolean isDragging() {
        return dragging;
    }

    public void render(GuiGraphicsExtractor g, Font font, int mouseX, int mouseY, float partialTick) {
        if (width <= 0 || height <= 0) return;
        this.hovered = mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + height;

        int trackY = y + (height - 6) / 2;
        int trackHeight = 6;

        // Track Bar Background
        g.fill(x + 2, trackY, x + width - 2, trackY + trackHeight, 0xFF141924);
        g.fill(x, trackY + 1, x + width, trackY + trackHeight - 1, 0xFF141924);
        g.outline(x, trackY, width, trackHeight, SpectraRtTheme.BORDER_SUBTLE);

        // Filled Progress Portion
        float progress = (float) ((value - min) / (max - min));
        progress = Math.clamp(progress, 0.0f, 1.0f);
        int filledWidth = (int) (width * progress);

        if (filledWidth > 2) {
            g.fill(x + 1, trackY + 1, x + filledWidth, trackY + trackHeight - 1, 0xFF00B4D8);
            g.fill(x + 1, trackY + 1, x + filledWidth, trackY + 2, 0xFF38EDFF);
        }

        // Thumb Circle
        int thumbRadius = 6;
        int thumbCenterX = x + (int) (width * progress);
        int thumbCenterY = y + height / 2;

        int thumbColor = (dragging || hovered) ? 0xFFFFFFFF : 0xFFE2E8F0;
        int thumbBorder = SpectraRtTheme.CYAN_PRIMARY;

        g.fill(thumbCenterX - thumbRadius, thumbCenterY - thumbRadius + 1, thumbCenterX + thumbRadius, thumbCenterY + thumbRadius - 1, thumbColor);
        g.fill(thumbCenterX - thumbRadius + 1, thumbCenterY - thumbRadius, thumbCenterX + thumbRadius - 1, thumbCenterY + thumbRadius, thumbColor);
        g.outline(thumbCenterX - thumbRadius, thumbCenterY - thumbRadius, thumbRadius * 2, thumbRadius * 2, thumbBorder);

        String formatted = formatter != null ? formatter.apply(value) : String.format("%.2f", value);

        // Floating numerical value badge above the thumb (Active on Hover or Drag)
        if (dragging || hovered) {
            int floatBadgeW = font.width(formatted) + 8;
            int floatBadgeH = 13;
            int floatBadgeX = Math.clamp(thumbCenterX - floatBadgeW / 2, x, Math.max(x, x + width - floatBadgeW));
            int floatBadgeY = y - 10;

            // Tooltip background + cyan border + arrow pointer
            g.fill(floatBadgeX - 1, floatBadgeY - 1, floatBadgeX + floatBadgeW + 1, floatBadgeY + floatBadgeH + 1, 0xAA000000);
            g.fill(floatBadgeX, floatBadgeY, floatBadgeX + floatBadgeW, floatBadgeY + floatBadgeH, 0xF00A111E);
            g.outline(floatBadgeX, floatBadgeY, floatBadgeW, floatBadgeH, SpectraRtTheme.CYAN_PRIMARY);
            g.fill(thumbCenterX - 1, floatBadgeY + floatBadgeH, thumbCenterX + 1, floatBadgeY + floatBadgeH + 2, SpectraRtTheme.CYAN_PRIMARY);
            g.text(font, formatted, floatBadgeX + 4, floatBadgeY + 3, SpectraRtTheme.CYAN_PRIMARY, false);
        }

        // Value text / badge floating on the right side
        int badgeWidth = font.width(formatted) + 8;
        int badgeX = x + width + 8;
        int badgeY = y + (height - 14) / 2;

        g.fill(badgeX, badgeY, badgeX + badgeWidth, badgeY + 14, 0xFF161E2E);
        g.outline(badgeX, badgeY, badgeWidth, 14, SpectraRtTheme.BORDER_SUBTLE);
        g.text(font, formatted, badgeX + 4, badgeY + 3, (dragging || hovered) ? SpectraRtTheme.CYAN_PRIMARY : 0xFFCBD5E1, false);
    }

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (width <= 0) return false;
        if (mouseX >= x - 4 && mouseX <= x + width + 4 && mouseY >= y - 12 && mouseY <= y + height) {
            this.dragging = true;
            updateValueFromMouse(mouseX);
            return true;
        }
        return false;
    }

    public boolean mouseDragged(double mouseX, double mouseY, int button) {
        if (dragging) {
            updateValueFromMouse(mouseX);
            return true;
        }
        return false;
    }

    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (dragging) {
            dragging = false;
            return true;
        }
        return false;
    }

    private void updateValueFromMouse(double mouseX) {
        if (width <= 0) return;
        double progress = (mouseX - x) / (double) width;
        progress = Math.clamp(progress, 0.0, 1.0);
        double newVal = clamp(min + progress * (max - min));
        if (Double.compare(newVal, this.value) != 0) {
            this.value = newVal;
            if (onChange != null) {
                onChange.accept(this.value);
            }
        }
    }
}
