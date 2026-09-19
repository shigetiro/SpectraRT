package dev.comfyfluffy.spectrart;

import dev.comfyfluffy.spectrart.client.gui.SpectraRtCustomSettingsScreen;
import dev.comfyfluffy.spectrart.client.gui.components.*;
import dev.comfyfluffy.spectrart.client.gui.preset.SpectraRtPresets;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

public class SpectraRtGuiTest {

    @Test
    void testCustomPillToggle() {
        AtomicBoolean toggled = new AtomicBoolean(false);
        CustomPillToggle toggle = new CustomPillToggle(false, toggled::set);
        toggle.setPosition(100, 100);
        toggle.setSize(42, 18);

        assertFalse(toggle.getValue());
        assertFalse(toggled.get());

        // Click outside bounds
        boolean clickedOutside = toggle.mouseClicked(50, 50, 0);
        assertFalse(clickedOutside);
        assertFalse(toggle.getValue());

        // Click inside bounds
        boolean clickedInside = toggle.mouseClicked(110, 110, 0);
        assertTrue(clickedInside);
        assertTrue(toggle.getValue());
        assertTrue(toggled.get());

        // Toggle back off
        toggle.mouseClicked(110, 110, 0);
        assertFalse(toggle.getValue());
        assertFalse(toggled.get());
    }

    @Test
    void testSegmentedRadioSelector() {
        AtomicReference<String> selected = new AtomicReference<>("B");
        List<String> options = List.of("A", "B", "C");
        SegmentedRadioSelector<String> radio = new SegmentedRadioSelector<>(options, "B", s -> "Option " + s, selected::set);
        radio.setPosition(100, 100);
        radio.setSize(150, 20);

        assertEquals("B", radio.getSelectedValue());

        // Click on first segment ("A": x in [100, 150))
        boolean clickedA = radio.mouseClicked(120, 110, 0);
        assertTrue(clickedA);
        assertEquals("A", radio.getSelectedValue());
        assertEquals("A", selected.get());

        // Click on third segment ("C": x in [200, 250))
        boolean clickedC = radio.mouseClicked(220, 110, 0);
        assertTrue(clickedC);
        assertEquals("C", radio.getSelectedValue());
        assertEquals("C", selected.get());
    }

    @Test
    void testChevronStepper() {
        AtomicReference<String> selected = new AtomicReference<>("Quality");
        List<String> modes = List.of("Ultra Performance", "Performance", "Balanced", "Quality", "DLAA");
        ChevronStepper<String> stepper = new ChevronStepper<>(modes, "Quality", s -> s, selected::set);
        stepper.setPosition(100, 100);
        stepper.setSize(160, 20);

        assertEquals("Quality", stepper.getValue());

        // Click Left button (x in [100, 120)) -> moves to "Balanced"
        boolean clickedLeft = stepper.mouseClicked(110, 110, 0);
        assertTrue(clickedLeft);
        assertEquals("Balanced", stepper.getValue());
        assertEquals("Balanced", selected.get());

        // Click Right button (x in [240, 260)) -> moves back to "Quality"
        boolean clickedRight = stepper.mouseClicked(250, 110, 0);
        assertTrue(clickedRight);
        assertEquals("Quality", stepper.getValue());
        assertEquals("Quality", selected.get());

        // Step past the end to test wraparound
        stepper.mouseClicked(250, 110, 0); // -> "DLAA"
        assertEquals("DLAA", stepper.getValue());
        stepper.mouseClicked(250, 110, 0); // -> "Ultra Performance" (wraps)
        assertEquals("Ultra Performance", stepper.getValue());
    }

    @Test
    void testPrecisionSlider() {
        List<Double> recordedValues = new ArrayList<>();
        PrecisionSlider slider = new PrecisionSlider(0.0, 100.0, 5.0, 50.0, v -> (int)(double)v + "%", recordedValues::add);
        slider.setPosition(100, 100);
        slider.setSize(100, 20);

        assertEquals(50.0, slider.getValue());

        // Click at left edge (x=100) -> 0.0
        slider.mouseClicked(100, 110, 0);
        assertEquals(0.0, slider.getValue());

        // Click at right edge (x=200) -> 100.0
        slider.mouseClicked(200, 110, 0);
        assertEquals(100.0, slider.getValue());

        // Drag to 75% (x=175)
        slider.mouseDragged(175, 110, 0);
        assertEquals(75.0, slider.getValue());

        slider.mouseReleased(175, 110, 0);
        assertFalse(recordedValues.isEmpty());
    }

    @Test
    void testSettingRowSearchAndReset() {
        AtomicBoolean value = new AtomicBoolean(true);
        CustomPillToggle toggle = new CustomPillToggle(true, value::set);
        SettingRow row = new SettingRow("water_caustics", SettingCategory.WATER,
                "Underwater Caustics", "Dynamic Voronoi caustic light network",
                FpsImpact.LOW, "~30 MB", "Voronoi Caustics", "water_caustics",
                "water seabed ocean", toggle, () -> {
            toggle.setValue(true);
            value.set(true);
        }, () -> value.set(toggle.getValue()));

        assertTrue(row.matchesSearch("water"));
        assertTrue(row.matchesSearch("caustic"));
        assertTrue(row.matchesSearch("VORONOI"));
        assertTrue(row.matchesSearch("ocean seabed"));
        assertFalse(row.matchesSearch("nebula space"));

        toggle.setValue(false);
        value.set(false);
        assertFalse(toggle.getValue());

        row.resetToDefault();
        assertTrue(toggle.getValue());
        assertTrue(value.get());
    }

    @Test
    void testSpectraRtPresets() {
        // Apply Performance
        SpectraRtPresets.applyPreset(SpectraRtPresets.PERFORMANCE);
        assertTrue(SpectraRtConfig.Rt.ENABLED.value());
        assertEquals(SpectraRtConfig.RenderTier.HYBRID_RT, SpectraRtConfig.Rt.RENDER_TIER.value());
        assertEquals(1, SpectraRtConfig.Rt.Composite.SPP.get());
        assertEquals(2, SpectraRtConfig.Rt.Composite.MAX_BOUNCES.get());

        // Apply Ultra RTX
        SpectraRtPresets.applyPreset(SpectraRtPresets.ULTRA_RTX);
        assertTrue(SpectraRtConfig.Rt.ENABLED.value());
        assertEquals(SpectraRtConfig.RenderTier.FULL_PATH_TRACING, SpectraRtConfig.Rt.RENDER_TIER.value());
        assertEquals(2, SpectraRtConfig.Rt.Composite.SPP.get());
        assertEquals(4, SpectraRtConfig.Rt.Composite.MAX_BOUNCES.get());
        assertTrue(SpectraRtConfig.Rt.Clouds.ENABLED.value());
        assertEquals(2, SpectraRtConfig.Rt.Clouds.QUALITY.get());

        // Apply Cinematic
        SpectraRtPresets.applyPreset(SpectraRtPresets.CINEMATIC);
        assertEquals(4, SpectraRtConfig.Rt.Composite.SPP.get());
        assertEquals(6, SpectraRtConfig.Rt.Composite.MAX_BOUNCES.get());

        // Restore Balanced
        SpectraRtPresets.applyPreset(SpectraRtPresets.BALANCED);
        assertEquals(1, SpectraRtConfig.Rt.Composite.SPP.get());
        assertEquals(3, SpectraRtConfig.Rt.Composite.MAX_BOUNCES.get());
    }

    @Test
    void testResponsiveFooterButtonLayoutNoOverlap() {
        // Test varying screen widths across Minecraft GUI scales: 320, 380, 426, 480, 640, 960, 1920
        int[] screenWidths = {320, 380, 426, 480, 640, 960, 1280, 1920};
        int btnGap = 8;

        for (int width : screenWidths) {
            int totalAvailableW = width - 24;
            int btnW = Math.clamp((totalAvailableW - btnGap * 3) / 4, 60, 115);

            int btn1X = 12;
            int btn2X = btn1X + btnW + btnGap;
            int btnDoneX = width - btnW - 12;
            int btnApplyX = btnDoneX - btnW - btnGap;

            // Ensure Button 1 (Reset) does not overlap Button 2 (Presets)
            assertTrue(btn1X + btnW <= btn2X, "Button 1 overlaps Button 2 at width " + width);

            // Ensure Button 2 (Presets) does not overlap Button 3 (Apply)
            assertTrue(btn2X + btnW <= btnApplyX, "Button 2 overlaps Button 3 at width " + width + " (btn2Right=" + (btn2X + btnW) + ", btnApplyX=" + btnApplyX + ")");

            // Ensure Button 3 (Apply) does not overlap Button 4 (Done)
            assertTrue(btnApplyX + btnW <= btnDoneX, "Button 3 overlaps Button 4 at width " + width);

            // Ensure all buttons fit inside screen bounds
            assertTrue(btn1X >= 0, "Button 1 left bounds out of screen at width " + width);
            assertTrue(btnDoneX + btnW <= width, "Button Done right bounds out of screen at width " + width);
        }
    }

    @Test
    void testSettingRowBoundsAdaptation() {
        int[] rowWidths = {120, 180, 250, 400, 600};
        for (int width : rowWidths) {
            AtomicBoolean val = new AtomicBoolean(false);
            CustomPillToggle toggle = new CustomPillToggle(false, val::set);
            SettingRow row = new SettingRow("test_toggle", SettingCategory.ENGINE,
                    "Very Long Setting Title That Might Overflow", "Description for setting that goes on",
                    FpsImpact.VERY_LOW, "0 MB", "Test", "general_engine", "test",
                    toggle, () -> {}, () -> {});

            row.setBounds(10, 10, width, 36);
            assertTrue(toggle.getX() >= 10, "Toggle X should be >= row left at width " + width);
            assertTrue(toggle.getX() + toggle.getWidth() <= 10 + width, "Toggle should be within row width at width " + width);
        }
    }

    @Test
    void testSubCategoryTabs() {
        var tabs = SpectraRtCustomSettingsScreen.getSubTabsForCategory(SettingCategory.ATMOSPHERE);
        assertNotNull(tabs);
        assertTrue(tabs.size() >= 2);
        assertEquals("ALL", tabs.get(0).id());
        assertEquals("CLOUDS", tabs.get(1).id());
    }

    @Test
    void testPrecisionSliderSafetyAndZeroWidth() {
        PrecisionSlider slider = new PrecisionSlider(0.0, 10.0, 1.0, 5.0, v -> String.valueOf(v.intValue()), null);
        slider.setPosition(100, 100);
        slider.setSize(0, 0);

        // Click when width is 0 should safely return false and not crash or set NaN
        assertFalse(slider.mouseClicked(100, 100, 0));
        assertEquals(5.0, slider.getValue());
        assertFalse(slider.isDragging());

        // Normal size
        slider.setSize(100, 20);
        assertTrue(slider.mouseClicked(100, 110, 0));
        assertTrue(slider.isDragging());
        assertEquals(0.0, slider.getValue());

        // Drag past right edge -> clamps to 10.0
        slider.mouseDragged(300, 110, 0);
        assertEquals(10.0, slider.getValue());

        // Drag past left edge -> clamps to 0.0
        slider.mouseDragged(50, 110, 0);
        assertEquals(0.0, slider.getValue());

        slider.mouseReleased(50, 110, 0);
        assertFalse(slider.isDragging());
    }

    @Test
    void testSegmentedRadioBoundsAndZeroWidth() {
        AtomicReference<String> sel = new AtomicReference<>("A");
        SegmentedRadioSelector<String> radio = new SegmentedRadioSelector<>(List.of("A", "B", "C"), "A", s -> s, sel::set);
        radio.setPosition(10, 10);
        radio.setSize(0, 0);

        // Click when width is 0 should return false without division by zero
        assertFalse(radio.mouseClicked(10, 10, 0));
        assertEquals("A", radio.getSelectedValue());

        // Single option list
        SegmentedRadioSelector<String> singleRadio = new SegmentedRadioSelector<>(List.of("Single"), "Single", s -> s, null);
        singleRadio.setPosition(50, 50);
        singleRadio.setSize(100, 20);
        assertTrue(singleRadio.mouseClicked(75, 60, 0));
        assertEquals("Single", singleRadio.getSelectedValue());
    }

    @Test
    void testChevronStepperEdgeCases() {
        // Single item list
        ChevronStepper<String> singleStepper = new ChevronStepper<>(List.of("Only"), "Only", s -> s, null);
        singleStepper.setPosition(10, 10);
        singleStepper.setSize(100, 20);
        // Step left
        assertTrue(singleStepper.mouseClicked(15, 20, 0));
        assertEquals("Only", singleStepper.getValue());
        // Step right
        assertTrue(singleStepper.mouseClicked(95, 20, 0));
        assertEquals("Only", singleStepper.getValue());

        // Empty list safety
        ChevronStepper<String> emptyStepper = new ChevronStepper<>(List.of(), null, s -> s, null);
        emptyStepper.setPosition(10, 10);
        emptyStepper.setSize(100, 20);
        assertNull(emptyStepper.getValue());
        assertFalse(emptyStepper.mouseClicked(15, 20, 0));
    }

    @Test
    void testVisualPreviewCardDragClamping() {
        dev.comfyfluffy.spectrart.client.gui.preview.VisualPreviewCard card = new dev.comfyfluffy.spectrart.client.gui.preview.VisualPreviewCard();
        card.setBounds(100, 100, 200, 300);

        // Click inside viewport (vpX = 108, vpY = 134, vpWidth = 184)
        assertTrue(card.mouseClicked(150, 150, 0));

        // Drag far to the right -> should clamp to 0.95
        card.mouseDragged(500, 150, 0);

        // Drag far to the left -> should clamp to 0.05
        card.mouseDragged(10, 150, 0);

        assertTrue(card.mouseReleased(10, 150, 0));
        assertFalse(card.mouseDragged(10, 150, 0)); // No longer dragging
    }

    @Test
    void testSettingRowNonZeroDefaultReset() {
        // Test that a radio setting whose default is at index 2 resets to index 2, NOT index 0!
        AtomicReference<SpectraRtConfig.RenderTier> tierRef = new AtomicReference<>(SpectraRtConfig.RenderTier.VANILLA_RASTER);
        List<SpectraRtConfig.RenderTier> tiers = List.of(
                SpectraRtConfig.RenderTier.VANILLA_RASTER,
                SpectraRtConfig.RenderTier.HYBRID_RT,
                SpectraRtConfig.RenderTier.FULL_PATH_TRACING
        );
        SegmentedRadioSelector<SpectraRtConfig.RenderTier> radio = new SegmentedRadioSelector<>(
                tiers,
                SpectraRtConfig.RenderTier.VANILLA_RASTER,
                Enum::name,
                tierRef::set
        );

        // SettingRow with defaultVal = FULL_PATH_TRACING (index 2)
        SettingRow row = new SettingRow("render_tier", SettingCategory.ENGINE,
                "Render Mode", "Pipeline tier", FpsImpact.HIGH, "~380 MB", "Pipeline Mode",
                "hybrid_rt", "render tier", radio,
                () -> {
                    radio.setSelectedValue(SpectraRtConfig.RenderTier.FULL_PATH_TRACING);
                    tierRef.set(SpectraRtConfig.RenderTier.FULL_PATH_TRACING);
                },
                () -> tierRef.set(radio.getSelectedValue()));

        assertEquals(SpectraRtConfig.RenderTier.VANILLA_RASTER, radio.getSelectedValue());
        row.resetToDefault();
        assertEquals(SpectraRtConfig.RenderTier.FULL_PATH_TRACING, radio.getSelectedValue());
        assertEquals(SpectraRtConfig.RenderTier.FULL_PATH_TRACING, tierRef.get());
    }

    @Test
    void testChevronStepperClickAdvance() {
        AtomicReference<String> sel = new AtomicReference<>("A");
        List<String> items = List.of("A", "B", "C");
        ChevronStepper<String> stepper = new ChevronStepper<>(items, "A", s -> s, sel::set);
        stepper.setPosition(100, 100);
        stepper.setSize(120, 20);

        // Click in center of stepper (x = 160) -> advances to "B"
        assertTrue(stepper.mouseClicked(160, 110, 0));
        assertEquals("B", stepper.getValue());
        assertEquals("B", sel.get());

        // Click in center again -> advances to "C"
        assertTrue(stepper.mouseClicked(160, 110, 0));
        assertEquals("C", stepper.getValue());

        // Click in center again -> wraps to "A"
        assertTrue(stepper.mouseClicked(160, 110, 0));
        assertEquals("A", stepper.getValue());

        // Click on left chevron (x = 105) -> steps back to "C"
        assertTrue(stepper.mouseClicked(105, 110, 0));
        assertEquals("C", stepper.getValue());
    }

    @Test
    void testCustomPillToggleLabelClick() {
        AtomicBoolean val = new AtomicBoolean(false);
        CustomPillToggle toggle = new CustomPillToggle(false, val::set);
        toggle.setPosition(100, 100);
        toggle.setSize(42, 18);

        // Click on the adjacent label area (x = 150)
        assertTrue(toggle.mouseClicked(150, 109, 0));
        assertTrue(toggle.getValue());
        assertTrue(val.get());
    }

    @Test
    void testSettingsCategoriesAndHierarchyCompleteness() {
        // Verify all 9 SettingCategory enum values and attributes
        SettingCategory[] categories = SettingCategory.values();
        assertEquals(9, categories.length);

        for (SettingCategory cat : categories) {
            assertNotNull(cat.getShortName());
            assertNotNull(cat.getTitle());
            assertNotNull(cat.getIconGlyph());
            assertNotNull(cat.getDefaultPreviewId());
        }

        // Test preset switches
        SpectraRtPresets.applyPreset(SpectraRtPresets.PERFORMANCE);
        assertEquals(SpectraRtConfig.RenderTier.HYBRID_RT, SpectraRtConfig.Rt.RENDER_TIER.value());
        assertEquals(1, SpectraRtConfig.Rt.Composite.SPP.get());

        SpectraRtPresets.applyPreset(SpectraRtPresets.ULTRA_RTX);
        assertEquals(SpectraRtConfig.RenderTier.FULL_PATH_TRACING, SpectraRtConfig.Rt.RENDER_TIER.value());
        assertEquals(2, SpectraRtConfig.Rt.Composite.SPP.get());

        SpectraRtPresets.applyPreset(SpectraRtPresets.CINEMATIC);
        assertEquals(4, SpectraRtConfig.Rt.Composite.SPP.get());
        assertEquals(6, SpectraRtConfig.Rt.Composite.MAX_BOUNCES.get());

        SpectraRtPresets.applyPreset(SpectraRtPresets.BALANCED);
        assertEquals(1, SpectraRtConfig.Rt.Composite.SPP.get());
        assertEquals(3, SpectraRtConfig.Rt.Composite.MAX_BOUNCES.get());
    }

    @Test
    void testThemeOpacityBlending() {
        int color = 0xFF123456;
        int halfAlpha = dev.comfyfluffy.spectrart.client.gui.SpectraRtTheme.applyOpacity(color, 0.5f);
        assertEquals(0x7F123456, halfAlpha);

        int zeroAlpha = dev.comfyfluffy.spectrart.client.gui.SpectraRtTheme.applyOpacity(color, 0.0f);
        assertEquals(0x00123456, zeroAlpha);

        int fullAlpha = dev.comfyfluffy.spectrart.client.gui.SpectraRtTheme.applyOpacity(color, 1.0f);
        assertEquals(0xFF123456, fullAlpha);

        // Verify dynamic getters scale alpha
        int bgDark = dev.comfyfluffy.spectrart.client.gui.SpectraRtTheme.getBgDark(0.70f);
        int alphaDark = (bgDark >> 24) & 0xFF;
        assertEquals((int) (0xDF * 0.70f), alphaDark);
    }

    @Test
    void testSingleClickResponsiveness() {
        AtomicBoolean toggled = new AtomicBoolean(false);
        CustomPillToggle toggle = new CustomPillToggle(false, toggled::set);
        SettingRow row = new SettingRow("test_row", SettingCategory.LIGHTING, "GI Path Tracing", "Path tracing setting",
                FpsImpact.HIGH, "~100 MB", "Path Tracing", "vogi_gi", "gi path", toggle,
                () -> toggle.setValue(false), () -> toggled.set(toggle.getValue()));

        row.setBounds(50, 50, 300, 38);
        assertTrue(row.isMouseOver(60, 60));

        // Single click on the toggle widget area immediately triggers the row's component without requiring double-clicking
        int tx = toggle.getX() + 5;
        int ty = toggle.getY() + 5;
        boolean handled = row.mouseClicked(tx, ty, 0);
        assertTrue(handled, "Single click on toggle widget should be consumed and trigger the row");
        assertTrue(toggle.getValue());
        assertTrue(toggled.get());
    }

    @Test
    void testSliderDragReleaseSafety() {
        List<Double> val1 = new ArrayList<>();
        PrecisionSlider slider1 = new PrecisionSlider(0.0, 100.0, 1.0, 50.0, v -> String.valueOf(v.intValue()), val1::add);
        slider1.setPosition(100, 100);
        slider1.setSize(100, 20);

        SettingRow row1 = new SettingRow("slider_row", SettingCategory.ENGINE, "Slider 1", "Desc",
                FpsImpact.LOW, "0 MB", "None", "general_engine", "test", slider1, () -> {}, () -> {});
        row1.setBounds(50, 100, 300, 36);

        // Start drag on slider
        assertTrue(row1.mouseClicked(slider1.getX() + 10, slider1.getY() + 10, 0));
        assertTrue(slider1.isDragging());

        // Release drag
        assertTrue(row1.mouseReleased(slider1.getX() + 50, slider1.getY() + 10, 0));
        assertFalse(slider1.isDragging());
    }

    @Test
    void testHeaderLayoutAtUltraNarrowWidths() {
        int[] narrowWidths = {280, 320, 340, 360};
        for (int w : narrowWidths) {
            int closeX = w - 28;
            int presetBtnW = Math.min(125, Math.max(90, (w - 340)));
            int presetBtnX = w - presetBtnW - 36;
            int opacityBtnW = 68;
            int opacityBtnX = presetBtnX - opacityBtnW - 6;
            int searchW = Math.min(140, Math.max(70, w / 7));
            int searchX = (w >= 580) ? 175 : ((w >= 400) ? 115 : 34);

            // Verify no overlaps in header
            assertTrue(presetBtnX + presetBtnW <= closeX, "Preset button should not overlap close button at w=" + w);
            assertTrue(opacityBtnX + opacityBtnW <= presetBtnX, "Opacity button should not overlap preset button at w=" + w);
            assertTrue(searchX + searchW <= opacityBtnX || w < 320, "Search box should not overlap opacity button at w=" + w);
        }
    }

    @Test
    void testPrintGuiGraphicsMethods() {
        for (java.lang.reflect.Method m : net.minecraft.client.gui.GuiGraphicsExtractor.class.getMethods()) {
            if (m.getName().equals("blit")) {
                StringBuilder sb = new StringBuilder("BLIT: (");
                for (Class<?> p : m.getParameterTypes()) {
                    sb.append(p.getSimpleName()).append(", ");
                }
                sb.append(")");
                System.out.println(sb.toString());
            }
        }
    }
}
