package dev.comfyfluffy.spectrart.client.gui.components;

import dev.comfyfluffy.spectrart.client.gui.SpectraRtTheme;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

public class SettingRow {
    private final String id;
    private final SettingCategory category;
    private final String name;
    private final String description;
    private final FpsImpact fpsImpact;
    private final String vramOverhead;
    private final String rayType;
    private final String previewId;
    private final String keywords;
    private final Object widget;
    private final Runnable resetAction;
    private final Runnable applyAction;

    private int x;
    private int y;
    private int width;
    private int height = 36;
    private boolean hovered;
    private boolean selected;

    public SettingRow(String id, SettingCategory category, String name, String description,
                      FpsImpact fpsImpact, String vramOverhead, String rayType, String previewId,
                      String keywords, Object widget, Runnable resetAction, Runnable applyAction) {
        this.id = id;
        this.category = category;
        this.name = name;
        this.description = description;
        this.fpsImpact = fpsImpact;
        this.vramOverhead = vramOverhead;
        this.rayType = rayType;
        this.previewId = previewId;
        this.keywords = (name + " " + description + " " + category.getTitle() + " " + (keywords != null ? keywords : "")).toLowerCase();
        this.widget = widget;
        this.resetAction = resetAction;
        this.applyAction = applyAction;
    }

    public String getId() {
        return id;
    }

    public SettingCategory getCategory() {
        return category;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public FpsImpact getFpsImpact() {
        return fpsImpact;
    }

    public String getVramOverhead() {
        return vramOverhead;
    }

    public String getRayType() {
        return rayType;
    }

    public String getPreviewId() {
        return previewId != null ? previewId : category.getDefaultPreviewId();
    }

    public String getKeywords() {
        return keywords;
    }

    public Object getWidget() {
        return widget;
    }

    public boolean matchesSearch(String query) {
        if (query == null || query.isBlank()) return true;
        String[] terms = query.toLowerCase().trim().split("\\s+");
        for (String term : terms) {
            if (!keywords.contains(term)) {
                return false;
            }
        }
        return true;
    }

    public void resetToDefault() {
        if (resetAction != null) {
            resetAction.run();
        }
    }

    public void applySetting() {
        if (applyAction != null) {
            applyAction.run();
        }
    }

    public void setBounds(int x, int y, int width, int height) {
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;

        // Position the widget on the right half of the row
        int rightMargin = 8;
        if (widget instanceof CustomPillToggle toggle) {
            int widgetW = 42;
            int widgetH = 18;
            int wx = x + width - widgetW - 36 - rightMargin;
            int wy = y + (height - widgetH) / 2;
            toggle.setPosition(wx, wy);
            toggle.setSize(widgetW, widgetH);
        } else if (widget instanceof SegmentedRadioSelector<?> radio) {
            int widgetW = Math.min(220, Math.max(90, width / 2 - 10));
            int widgetH = 20;
            int wx = x + width - widgetW - rightMargin;
            int wy = y + (height - widgetH) / 2;
            radio.setPosition(wx, wy);
            radio.setSize(widgetW, widgetH);
        } else if (widget instanceof ChevronStepper<?> stepper) {
            int widgetW = Math.min(200, Math.max(90, width / 2 - 10));
            int widgetH = 20;
            int wx = x + width - widgetW - rightMargin;
            int wy = y + (height - widgetH) / 2;
            stepper.setPosition(wx, wy);
            stepper.setSize(widgetW, widgetH);
        } else if (widget instanceof PrecisionSlider slider) {
            int badgeReserve = 54;
            int widgetW = Math.min(160, Math.max(60, width / 2 - 20 - badgeReserve));
            int widgetH = 20;
            int wx = x + width - widgetW - badgeReserve - rightMargin;
            int wy = y + (height - widgetH) / 2;
            slider.setPosition(wx, wy);
            slider.setSize(widgetW, widgetH);
        }
    }

    public boolean isMouseOver(double mouseX, double mouseY) {
        return mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + height;
    }

    public void render(GuiGraphicsExtractor g, Font font, int mouseX, int mouseY, float partialTick, boolean isSelected) {
        this.hovered = isMouseOver(mouseX, mouseY);
        this.selected = isSelected;

        // Row background with GUI opacity
        float opacity = dev.comfyfluffy.spectrart.SpectraRtConfig.Rt.Ui.GUI_OPACITY.get();
        int baseBg = selected ? SpectraRtTheme.BG_ROW_SELECTED : (hovered ? SpectraRtTheme.BG_ROW_HOVER : SpectraRtTheme.BG_ROW_NORMAL);
        int bgColor = SpectraRtTheme.applyOpacity(baseBg, opacity);
        int borderColor = selected ? SpectraRtTheme.CYAN_PRIMARY : (hovered ? SpectraRtTheme.BORDER_HOVER : SpectraRtTheme.applyOpacity(SpectraRtTheme.BORDER_SUBTLE, opacity));

        g.fill(x, y, x + width, y + height - 2, bgColor);
        g.outline(x, y, width, height - 2, borderColor);

        // Left Cyan Notch when hovered or selected
        if (selected) {
            g.fill(x, y, x + 3, y + height - 2, SpectraRtTheme.CYAN_PRIMARY);
        } else if (hovered) {
            g.fill(x, y, x + 2, y + height - 2, SpectraRtTheme.CYAN_DIM);
        }

        // Calculate right boundary for text so it never collides with widgets
        int widgetLeftX = x + width;
        if (widget instanceof CustomPillToggle toggle) {
            widgetLeftX = toggle.getX();
        } else if (widget instanceof SegmentedRadioSelector<?> radio) {
            widgetLeftX = radio.getX();
        } else if (widget instanceof ChevronStepper<?> stepper) {
            widgetLeftX = stepper.getX();
        } else if (widget instanceof PrecisionSlider slider) {
            widgetLeftX = slider.getX();
        }

        int maxTextWidth = Math.max(40, widgetLeftX - x - 18);

        // Title text on left
        String titleStr = name;
        if (font.width(titleStr) > maxTextWidth) {
            titleStr = font.plainSubstrByWidth(titleStr, maxTextWidth - 8) + "...";
        }
        int titleColor = (selected || hovered) ? SpectraRtTheme.TEXT_PRIMARY : 0xFFE2E8F0;
        g.text(font, titleStr, x + 10, y + 6, titleColor, false);

        // Subtitle / Description preview
        String descStr = description;
        if (font.width(descStr) > maxTextWidth) {
            descStr = font.plainSubstrByWidth(descStr, maxTextWidth - 8) + "...";
        }
        g.text(font, descStr, x + 10, y + 19, SpectraRtTheme.TEXT_MUTED, false);

        // Render Widget on right
        if (widget instanceof CustomPillToggle toggle) {
            toggle.render(g, font, mouseX, mouseY, partialTick);
        } else if (widget instanceof SegmentedRadioSelector<?> radio) {
            radio.render(g, font, mouseX, mouseY, partialTick);
        } else if (widget instanceof ChevronStepper<?> stepper) {
            stepper.render(g, font, mouseX, mouseY, partialTick);
        } else if (widget instanceof PrecisionSlider slider) {
            slider.render(g, font, mouseX, mouseY, partialTick);
        }
    }

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!isMouseOver(mouseX, mouseY)) return false;

        if (widget instanceof CustomPillToggle toggle) {
            if (toggle.mouseClicked(mouseX, mouseY, button)) return true;
            // Clicking anywhere on the row toggles the toggle
            toggle.setValue(!toggle.getValue());
            return true;
        } else if (widget instanceof SegmentedRadioSelector<?> radio) {
            if (radio.mouseClicked(mouseX, mouseY, button)) return true;
            // Clicking row text cycles the radio
            radio.selectNext();
            return true;
        } else if (widget instanceof ChevronStepper<?> stepper) {
            if (stepper.mouseClicked(mouseX, mouseY, button)) return true;
            stepper.stepNext();
            return true;
        } else if (widget instanceof PrecisionSlider slider) {
            if (slider.mouseClicked(mouseX, mouseY, button)) return true;
        }
        return false;
    }

    public boolean mouseDragged(double mouseX, double mouseY, int button) {
        if (widget instanceof PrecisionSlider slider) {
            return slider.mouseDragged(mouseX, mouseY, button);
        }
        return false;
    }

    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (widget instanceof PrecisionSlider slider) {
            return slider.mouseReleased(mouseX, mouseY, button);
        }
        return false;
    }
}
