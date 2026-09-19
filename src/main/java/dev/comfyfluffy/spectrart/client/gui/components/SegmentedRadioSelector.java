package dev.comfyfluffy.spectrart.client.gui.components;

import dev.comfyfluffy.spectrart.client.gui.SpectraRtTheme;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

public class SegmentedRadioSelector<T> {
    private int x;
    private int y;
    private int width = 160;
    private int height = 20;
    private final List<T> options;
    private final Function<T, String> nameProvider;
    private T selectedValue;
    private final Consumer<T> onSelect;
    private int hoveredIndex = -1;

    public SegmentedRadioSelector(List<T> options, T initialValue, Function<T, String> nameProvider, Consumer<T> onSelect) {
        this.options = options != null ? options : List.of();
        this.selectedValue = initialValue != null ? initialValue : (this.options.isEmpty() ? null : this.options.get(0));
        this.nameProvider = nameProvider;
        this.onSelect = onSelect;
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

    public T getSelectedValue() {
        return selectedValue;
    }

    public void setSelectedValue(T value) {
        this.selectedValue = value;
    }

    public void selectNext() {
        if (options == null || options.size() <= 1) return;
        int curIdx = options.indexOf(selectedValue);
        int nextIdx = (curIdx + 1) % options.size();
        setSelectedValue(options.get(nextIdx));
        if (onSelect != null) {
            onSelect.accept(options.get(nextIdx));
        }
    }

    public void render(GuiGraphicsExtractor g, Font font, int mouseX, int mouseY, float partialTick) {
        hoveredIndex = -1;
        if (options == null || options.isEmpty() || width <= 0 || height <= 0) return;

        int numSegments = options.size();
        int segWidth = Math.max(1, width / numSegments);

        // Container Box
        g.fill(x + 1, y, x + width - 1, y + height, 0xFF141923);
        g.fill(x, y + 1, x + width, y + height - 1, 0xFF141923);
        g.outline(x, y, width, height, SpectraRtTheme.BORDER_SUBTLE);

        for (int i = 0; i < numSegments; i++) {
            T opt = options.get(i);
            int sx = x + i * segWidth;
            int sw = (i == numSegments - 1) ? Math.max(1, x + width - sx) : segWidth;
            boolean isSelected = opt != null && opt.equals(selectedValue);
            boolean isHovered = mouseX >= sx && mouseX < sx + sw && mouseY >= y && mouseY <= y + height;

            if (isHovered) {
                hoveredIndex = i;
            }

            // Divider line between segments (if not selected)
            if (i > 0 && !isSelected && !(i - 1 >= 0 && options.get(i - 1).equals(selectedValue))) {
                g.fill(sx, y + 3, sx + 1, y + height - 3, 0xFF2A3447);
            }

            // Segment background
            if (isSelected) {
                // Active cyan pill
                g.fill(sx + 1, y + 1, sx + sw - 1, y + height - 1, 0xFF003852);
                g.fill(sx + 2, y + 2, sx + sw - 2, y + height - 2, 0xFF004C70);
                g.outline(sx + 1, y + 1, Math.max(1, sw - 2), Math.max(1, height - 2), SpectraRtTheme.CYAN_PRIMARY);
            } else if (isHovered) {
                g.fill(sx + 1, y + 1, sx + sw - 1, y + height - 1, 0xFF1E283A);
            }

            // Text
            String label = nameProvider != null && opt != null ? nameProvider.apply(opt) : String.valueOf(opt);
            int availableTextW = sw - 4;
            if (font.width(label) > availableTextW && availableTextW > 10) {
                label = font.plainSubstrByWidth(label, Math.max(4, availableTextW - 6)) + "..";
            }
            int textWidth = font.width(label);
            int tx = sx + Math.max(2, (sw - textWidth) / 2);
            int ty = y + (height - font.lineHeight) / 2 + 1;

            int textColor = isSelected ? SpectraRtTheme.TEXT_PRIMARY : (isHovered ? 0xFFE2E8F0 : SpectraRtTheme.TEXT_MUTED);
            g.text(font, label, tx, ty, textColor, false);
        }
    }

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (options == null || options.isEmpty() || width <= 0 || height <= 0) return false;
        if (mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + height) {
            int numSegments = options.size();
            int segWidth = Math.max(1, width / numSegments);
            int index = (int) ((mouseX - x) / segWidth);
            index = Math.clamp(index, 0, numSegments - 1);
            T chosen = options.get(index);
            this.selectedValue = chosen;
            if (onSelect != null) {
                onSelect.accept(chosen);
            }
            return true;
        }
        return false;
    }
}
