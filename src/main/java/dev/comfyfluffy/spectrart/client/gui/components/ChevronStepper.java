package dev.comfyfluffy.spectrart.client.gui.components;

import dev.comfyfluffy.spectrart.client.gui.SpectraRtTheme;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

public class ChevronStepper<T> {
    private int x;
    private int y;
    private int width = 160;
    private int height = 20;
    private final List<T> values;
    private int currentIndex;
    private final Function<T, String> nameProvider;
    private final Consumer<T> onChange;
    private boolean hoveredLeft;
    private boolean hoveredRight;

    public ChevronStepper(List<T> values, T initialValue, Function<T, String> nameProvider, Consumer<T> onChange) {
        this.values = values != null ? values : List.of();
        this.nameProvider = nameProvider;
        this.onChange = onChange;
        int idx = (initialValue != null && !this.values.isEmpty()) ? this.values.indexOf(initialValue) : -1;
        this.currentIndex = idx >= 0 ? idx : 0;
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

    public T getValue() {
        if (values.isEmpty() || currentIndex < 0 || currentIndex >= values.size()) return null;
        return values.get(currentIndex);
    }

    public void setSelectedValue(T value) {
        int idx = values.indexOf(value);
        if (idx >= 0) {
            this.currentIndex = idx;
        }
    }

    public void setValue(T value) {
        setSelectedValue(value);
    }

    public void stepNext() {
        if (values.isEmpty()) return;
        currentIndex++;
        if (currentIndex >= values.size()) {
            currentIndex = 0;
        }
        if (onChange != null) {
            onChange.accept(values.get(currentIndex));
        }
    }

    public void render(GuiGraphicsExtractor g, Font font, int mouseX, int mouseY, float partialTick) {
        if (width <= 0 || height <= 0) return;
        int btnWidth = Math.min(20, Math.max(12, width / 6));
        hoveredLeft = mouseX >= x && mouseX < x + btnWidth && mouseY >= y && mouseY <= y + height;
        hoveredRight = mouseX >= x + width - btnWidth && mouseX <= x + width && mouseY >= y && mouseY <= y + height;

        // Center Container
        g.fill(x + 1, y, x + width - 1, y + height, 0xFF141923);
        g.fill(x, y + 1, x + width, y + height - 1, 0xFF141923);
        g.outline(x, y, width, height, SpectraRtTheme.BORDER_SUBTLE);

        // Left `<` Button
        int leftBtnBg = hoveredLeft ? 0xFF1E283A : 0xFF181F2C;
        g.fill(x + 1, y + 1, x + btnWidth, y + height - 1, leftBtnBg);
        int leftArrowColor = hoveredLeft ? SpectraRtTheme.CYAN_PRIMARY : SpectraRtTheme.TEXT_SECONDARY;
        g.centeredText(font, "<", x + btnWidth / 2, y + (height - font.lineHeight) / 2 + 1, leftArrowColor);

        // Right `>` Button
        int rightBtnBg = hoveredRight ? 0xFF1E283A : 0xFF181F2C;
        g.fill(x + width - btnWidth, y + 1, x + width - 1, y + height - 1, rightBtnBg);
        int rightArrowColor = hoveredRight ? SpectraRtTheme.CYAN_PRIMARY : SpectraRtTheme.TEXT_SECONDARY;
        g.centeredText(font, ">", x + width - btnWidth / 2, y + (height - font.lineHeight) / 2 + 1, rightArrowColor);

        // Center Text
        if (!values.isEmpty()) {
            T current = values.get(currentIndex);
            String label = nameProvider != null && current != null ? nameProvider.apply(current) : String.valueOf(current);
            int textWidth = font.width(label);
            int availableWidth = width - btnWidth * 2 - 4;
            if (textWidth > availableWidth && availableWidth > 10) {
                // Trim if too long
                label = font.plainSubstrByWidth(label, Math.max(4, availableWidth - 8)) + "...";
            }
            int tx = x + Math.max(btnWidth + 2, (width - font.width(label)) / 2);
            int ty = y + (height - font.lineHeight) / 2 + 1;
            g.text(font, label, tx, ty, SpectraRtTheme.TEXT_PRIMARY, false);
        }
    }

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (values.isEmpty() || width <= 0 || height <= 0) return false;
        int btnWidth = Math.min(20, Math.max(12, width / 6));

        if (mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + height) {
            if (mouseX < x + btnWidth) {
                // Step Left
                currentIndex--;
                if (currentIndex < 0) {
                    currentIndex = values.size() - 1;
                }
            } else {
                // Step Right (middle or right arrow)
                currentIndex++;
                if (currentIndex >= values.size()) {
                    currentIndex = 0;
                }
            }
            if (onChange != null) {
                onChange.accept(values.get(currentIndex));
            }
            return true;
        }

        return false;
    }
}
