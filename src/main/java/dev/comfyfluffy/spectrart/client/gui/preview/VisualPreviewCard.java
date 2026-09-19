package dev.comfyfluffy.spectrart.client.gui.preview;

import dev.comfyfluffy.spectrart.client.gui.SpectraRtTheme;
import dev.comfyfluffy.spectrart.client.gui.components.FpsImpact;
import dev.comfyfluffy.spectrart.client.gui.components.SettingRow;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.List;

public class VisualPreviewCard {
    private int x;
    private int y;
    private int width;
    private int height;

    private SettingRow currentSetting;
    private float splitPosition = 0.50f; // 0.05f to 0.95f
    private boolean isDraggingSplit;

    public VisualPreviewCard() {}

    public void setBounds(int x, int y, int width, int height) {
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
    }

    public void setSetting(SettingRow setting) {
        this.currentSetting = setting;
    }

    public SettingRow getSetting() {
        return currentSetting;
    }

    public void render(GuiGraphicsExtractor g, Font font, int mouseX, int mouseY, float partialTick) {
        if (width <= 50 || height <= 50) return;

        float opacity = dev.comfyfluffy.spectrart.SpectraRtConfig.Rt.Ui.GUI_OPACITY.get();
        // Card outer container
        g.fill(x, y, x + width, y + height, SpectraRtTheme.getBgCard(opacity));
        g.outline(x, y, width, height, SpectraRtTheme.applyOpacity(SpectraRtTheme.BORDER_CARD, opacity));

        // Header strip
        g.fill(x + 1, y + 1, x + width - 1, y + 26, SpectraRtTheme.applyOpacity(0xFF121722, opacity));
        g.fill(x + 1, y + 26, x + width - 1, y + 27, SpectraRtTheme.applyOpacity(SpectraRtTheme.BORDER_SUBTLE, opacity));

        String title = currentSetting != null ? currentSetting.getName() : "Visual Feature Preview";
        String categoryTag = currentSetting != null ? currentSetting.getCategory().getTitle().toUpperCase() : "SPECTRART RTX";

        int maxTitleW = width - font.width(categoryTag) - 30;
        if (font.width(title) > maxTitleW) {
            title = font.plainSubstrByWidth(title, maxTitleW - 8) + "...";
        }

        g.text(font, title, x + 8, y + 8, SpectraRtTheme.TEXT_PRIMARY, false);

        int tagW = font.width(categoryTag) + 8;
        int tagX = x + width - tagW - 8;
        g.fill(tagX, y + 5, tagX + tagW, y + 21, 0xFF003852);
        g.outline(tagX, y + 5, tagW, 16, SpectraRtTheme.CYAN_PRIMARY);
        g.text(font, categoryTag, tagX + 4, y + 9, SpectraRtTheme.CYAN_PRIMARY, false);

        // Viewport dimensions for before/after comparison
        int pad = 8;
        int vpX = x + pad;
        int vpY = y + 34;
        int vpWidth = width - pad * 2;
        int vpHeight = Math.max(70, Math.min((int) (vpWidth * 9.0f / 16.0f), height / 2 - 20));

        // Viewport Frame
        g.fill(vpX, vpY, vpX + vpWidth, vpY + vpHeight, 0xFF0A0D14);
        g.outline(vpX, vpY, vpWidth, vpHeight, SpectraRtTheme.BORDER_SUBTLE);

        String previewId = currentSetting != null ? currentSetting.getPreviewId() : "path_tracing_gi";
        Identifier beforeTex = Identifier.fromNamespaceAndPath("spectrart", "textures/gui/preview/" + previewId + "_before.png");
        Identifier afterTex = Identifier.fromNamespaceAndPath("spectrart", "textures/gui/preview/" + previewId + "_after.png");

        int splitX = vpX + (int) (vpWidth * splitPosition);

        // 1. Render Left Side (Vanilla Before)
        if (splitX > vpX + 1) {
            g.enableScissor(vpX, vpY, splitX, vpY + vpHeight);
            drawProceduralPreview(g, vpX, vpY, vpWidth, vpHeight, previewId, false);
            try {
                g.blit(beforeTex, vpX, vpX + vpWidth, vpY, vpY + vpHeight, 0.0f, 1.0f, 0.0f, 1.0f);
            } catch (Throwable ignored) {}
            g.disableScissor();
        }

        // 2. Render Right Side (SpectraRT After)
        if (splitX < vpX + vpWidth - 1) {
            g.enableScissor(splitX, vpY, vpX + vpWidth, vpY + vpHeight);
            drawProceduralPreview(g, vpX, vpY, vpWidth, vpHeight, previewId, true);
            try {
                g.blit(afterTex, vpX, vpX + vpWidth, vpY, vpY + vpHeight, 0.0f, 1.0f, 0.0f, 1.0f);
            } catch (Throwable ignored) {}
            g.disableScissor();
        }

        // 3. Draggable Vertical Split Divider Line
        g.fill(splitX - 1, vpY, splitX + 1, vpY + vpHeight, SpectraRtTheme.CYAN_PRIMARY);

        // 4. Split Handle Circle in Center
        int handleY = vpY + vpHeight / 2;
        int handleR = 7;
        g.fill(splitX - handleR, handleY - handleR, splitX + handleR, handleY + handleR, 0xFF0B101B);
        g.outline(splitX - handleR, handleY - handleR, handleR * 2, handleR * 2, SpectraRtTheme.CYAN_PRIMARY);
        g.centeredText(font, "|", splitX, handleY - font.lineHeight / 2, SpectraRtTheme.CYAN_PRIMARY);

        // 5. Corner Badges in Viewport
        // Left Badge
        int beforeBadgeW = font.width("VANILLA") + 6;
        g.fill(vpX + 4, vpY + 4, vpX + 4 + beforeBadgeW, vpY + 16, 0xCC111622);
        g.outline(vpX + 4, vpY + 4, beforeBadgeW, 12, 0xFF475569);
        g.text(font, "VANILLA", vpX + 7, vpY + 6, 0xFF94A3B8, false);

        // Right Badge
        int afterBadgeW = font.width("SPECTRART RTX") + 6;
        int afterBadgeX = vpX + vpWidth - afterBadgeW - 4;
        g.fill(afterBadgeX, vpY + 4, afterBadgeX + afterBadgeW, vpY + 16, 0xCC002B3D);
        g.outline(afterBadgeX, vpY + 4, afterBadgeW, 12, SpectraRtTheme.CYAN_PRIMARY);
        g.text(font, "SPECTRART RTX", afterBadgeX + 3, vpY + 6, SpectraRtTheme.CYAN_PRIMARY, false);

        // ── Bottom Details Section ──────────────────────────────────────────
        int infoY = vpY + vpHeight + 10;

        // Performance Impact Gauge Header
        g.text(font, "PERFORMANCE IMPACT", x + pad, infoY, SpectraRtTheme.TEXT_SECONDARY, false);

        FpsImpact impact = currentSetting != null ? currentSetting.getFpsImpact() : FpsImpact.LOW;
        String impactLabel = impact.getLabel();

        int impactBadgeW = font.width(impactLabel) + 8;
        int impactBadgeX = x + width - impactBadgeW - pad;
        g.fill(impactBadgeX, infoY - 2, impactBadgeX + impactBadgeW, infoY + 12, impact.getBgBadgeColor());
        g.outline(impactBadgeX, infoY - 2, impactBadgeW, 14, impact.getColor());
        g.text(font, impactLabel, impactBadgeX + 4, infoY + 1, impact.getColor(), false);

        // 5-Segment Bar Meter
        int meterY = infoY + 14;
        int meterWidth = width - pad * 2;
        int barSpacing = 3;
        int barWidth = Math.max(2, (meterWidth - barSpacing * 4) / 5);

        for (int i = 0; i < 5; i++) {
            int bx = x + pad + i * (barWidth + barSpacing);
            boolean filled = i < impact.getLevel();
            int barColor = filled ? impact.getColor() : 0xFF1E283A;
            g.fill(bx, meterY, bx + barWidth, meterY + 4, barColor);
        }

        // Secondary Info Chips: VRAM & Pipeline Ray Type
        int chipY = meterY + 10;
        String vramStr = "VRAM: " + (currentSetting != null ? currentSetting.getVramOverhead() : "< 50 MB");
        String rayStr = "TYPE: " + (currentSetting != null ? currentSetting.getRayType() : "Hardware BVH RT");

        int vramW = font.width(vramStr) + 6;
        g.fill(x + pad, chipY, x + pad + vramW, chipY + 13, 0xFF141A26);
        g.outline(x + pad, chipY, vramW, 13, SpectraRtTheme.BORDER_SUBTLE);
        g.text(font, vramStr, x + pad + 3, chipY + 3, SpectraRtTheme.TEXT_MUTED, false);

        int rayW = font.width(rayStr) + 6;
        int rayX = x + pad + vramW + 4;
        if (rayX + rayW <= x + width - pad) {
            g.fill(rayX, chipY, rayX + rayW, chipY + 13, 0xFF141A26);
            g.outline(rayX, chipY, rayW, 13, SpectraRtTheme.BORDER_SUBTLE);
            g.text(font, rayStr, rayX + 3, chipY + 3, SpectraRtTheme.TEXT_MUTED, false);
        }

        // Detailed Description Paragraph
        int descY = chipY + 20;
        g.fill(x + pad, descY - 4, x + width - pad, descY - 3, SpectraRtTheme.BORDER_SUBTLE);

        String fullDesc = currentSetting != null ? currentSetting.getDescription() :
                "Real-time hardware accelerated path tracing engine for Minecraft Vulkan.";

        List<net.minecraft.util.FormattedCharSequence> lines = font.split(Component.literal(fullDesc), width - pad * 2);
        int maxLines = (y + height - descY - 6) / (font.lineHeight + 2);
        for (int i = 0; i < Math.min(lines.size(), maxLines); i++) {
            g.text(font, lines.get(i), x + pad, descY + i * (font.lineHeight + 2), 0xFFCBD5E1);
        }
    }

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int pad = 8;
        int vpX = x + pad;
        int vpY = y + 34;
        int vpWidth = width - pad * 2;
        int vpHeight = Math.max(70, Math.min((int) (vpWidth * 9.0f / 16.0f), height / 2 - 20));

        if (mouseX >= vpX && mouseX <= vpX + vpWidth && mouseY >= vpY && mouseY <= vpY + vpHeight) {
            this.isDraggingSplit = true;
            updateSplitFromMouse(mouseX, vpX, vpWidth);
            return true;
        }
        return false;
    }

    public boolean mouseDragged(double mouseX, double mouseY, int button) {
        if (isDraggingSplit) {
            int pad = 8;
            int vpX = x + pad;
            int vpWidth = width - pad * 2;
            updateSplitFromMouse(mouseX, vpX, vpWidth);
            return true;
        }
        return false;
    }

    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (isDraggingSplit) {
            isDraggingSplit = false;
            return true;
        }
        return false;
    }

    private void updateSplitFromMouse(double mouseX, int vpX, int vpWidth) {
        if (vpWidth <= 0) return;
        float p = (float) ((mouseX - vpX) / (double) vpWidth);
        this.splitPosition = Math.clamp(p, 0.05f, 0.95f);
    }

    private void drawProceduralPreview(GuiGraphicsExtractor g, int vx, int vy, int vw, int vh, String previewId, boolean isAfter) {
        if ("water_caustics".equalsIgnoreCase(previewId) || previewId.contains("water")) {
            if (!isAfter) {
                // Vanilla flat blue water with dark grid
                g.fill(vx, vy, vx + vw, vy + vh, 0xFF194A7A);
                for (int gx = 0; gx < vw; gx += 20) {
                    g.fill(vx + gx, vy, vx + gx + 1, vy + vh, 0x33000000);
                }
                for (int gy = 0; gy < vh; gy += 20) {
                    g.fill(vx, vy + gy, vx + vw, vy + gy + 1, 0x33000000);
                }
            } else {
                // RTX Translucent turquoise water with wave crests and dancing caustics
                for (int i = 0; i < vh; i++) {
                    float f = (float) i / (float) Math.max(1, vh);
                    int r = (int) (0x00 * (1 - f) + 0x02 * f);
                    int gr = (int) (0x80 * (1 - f) + 0x2E * f);
                    int b = (int) (0xAA * (1 - f) + 0x48 * f);
                    g.fill(vx, vy + i, vx + vw, vy + i + 1, 0xFF000000 | (r << 16) | (gr << 8) | b);
                }
                // Sandy seabed
                int seaBedY = vy + (int) (vh * 0.65f);
                for (int i = seaBedY; i < vy + vh; i++) {
                    float sf = (float) (i - seaBedY) / (float) Math.max(1, vy + vh - seaBedY);
                    int sr = (int) (0x9E * (1 - sf) + 0x6E * sf);
                    int sg = (int) (0x86 * (1 - sf) + 0x5C * sf);
                    int sb = (int) (0x54 * (1 - sf) + 0x3A * sf);
                    g.fill(vx, i, vx + vw, i + 1, 0xFF000000 | (sr << 16) | (sg << 8) | sb);
                }
                // Animated dancing fluid caustics web
                int t = (int) ((System.currentTimeMillis() / 45) % 360);
                for (int cx = 0; cx < vw; cx += 14) {
                    int offset1 = (int) (Math.sin((cx + t) * 0.09) * 8);
                    int offset2 = (int) (Math.cos((cx - t) * 0.07) * 7);
                    g.fill(vx + cx + offset1, seaBedY, vx + cx + offset1 + 2, vy + vh, 0x7700F5FF);
                    g.fill(vx, seaBedY + (cx / 2 + offset2) % (vy + vh - seaBedY), vx + vw, seaBedY + (cx / 2 + offset2) % (vy + vh - seaBedY) + 2, 0x5538EDFF);
                }
                // Animated surface wave ripples
                for (int wx = 0; wx < vw; wx += 24) {
                    int waveY = vy + 12 + (int) (Math.sin((wx + t * 2) * 0.1) * 3);
                    g.fill(vx + wx, waveY, vx + wx + 16, waveY + 2, 0x88FFFFFF);
                }
            }
        } else if ("post_processing".equalsIgnoreCase(previewId) || previewId.contains("bloom") || previewId.contains("post")) {
            if (!isAfter) {
                // Vanilla dark stone room with flat orange torch and no glow
                g.fill(vx, vy, vx + vw, vy + vh, 0xFF14171E);
                g.fill(vx + vw / 2 - 2, vy + vh / 2 - 4, vx + vw / 2 + 2, vy + vh / 2 + 16, 0xFF5C3C1A);
                g.fill(vx + vw / 2 - 3, vy + vh / 2 - 12, vx + vw / 2 + 3, vy + vh / 2 - 4, 0xFFFF9900);
            } else {
                // RTX Radiant HDR Torch with Atmospheric Bloom, Glow Halos & Tone Response
                g.fill(vx, vy, vx + vw, vy + vh, 0xFF0D1017);
                int tx = vx + vw / 2;
                int ty = vy + vh / 2 - 8;
                // Soft radial multi-layer bloom halos
                int[] bloomRadii = {42, 30, 20, 12, 6};
                int[] bloomAlphas = {0x15, 0x25, 0x40, 0x70, 0xB0};
                for (int b = 0; b < bloomRadii.length; b++) {
                    int br = bloomRadii[b];
                    int col = (bloomAlphas[b] << 24) | 0xFFA020;
                    g.fill(tx - br, ty - br, tx + br, ty + br, col);
                }
                // Torch stick & blinding white/golden core
                g.fill(tx - 2, ty + 4, tx + 2, ty + 24, 0xFF8A5A2B);
                g.fill(tx - 3, ty - 4, tx + 3, ty + 4, 0xFFFFD700);
                g.fill(tx - 2, ty - 3, tx + 2, ty + 1, 0xFFFFFFFF);
                // Anamorphic horizontal bloom glare flare
                g.fill(tx - 50, ty - 1, tx + 50, ty + 1, 0x44FFE080);
                g.fill(tx - 25, ty - 1, tx + 25, ty + 1, 0x88FFFFFF);
            }
        } else if ("clouds".equalsIgnoreCase(previewId) || "atmosphere".equalsIgnoreCase(previewId)) {
            if (!isAfter) {
                // Vanilla flat 2D sky with white rectangle boxes
                g.fill(vx, vy, vx + vw, vy + vh, 0xFF78A7FF);
                g.fill(vx + 15, vy + 15, vx + 65, vy + 28, 0xFFFFFFFF);
                g.fill(vx + 75, vy + 22, vx + 130, vy + 35, 0xFFFFFFFF);
                g.fill(vx + 35, vy + 40, vx + 100, vy + 52, 0xFFFFFFFF);
            } else {
                // RTX Sunset Sky with Multi-Layer Volumetric Clouds
                for (int i = 0; i < vh; i++) {
                    float f = (float) i / (float) Math.max(1, vh);
                    int r = (int) (0x24 * (1 - f) + 0xE0 * f);
                    int gr = (int) (0x38 * (1 - f) + 0x6A * f);
                    int b = (int) (0x75 * (1 - f) + 0x2A * f);
                    g.fill(vx, vy + i, vx + vw, vy + i + 1, 0xFF000000 | (r << 16) | (gr << 8) | b);
                }
                int sunX = vx + vw - 35;
                int sunY = vy + vh / 2 - 10;
                g.fill(sunX - 16, sunY - 16, sunX + 16, sunY + 16, 0x44FFE066);
                g.fill(sunX - 10, sunY - 10, sunX + 10, sunY + 10, 0xAAFFF3B0);
                g.fill(sunX - 6, sunY - 6, sunX + 6, sunY + 6, 0xFFFFFFFF);
                g.fill(vx + 10, vy + 25, vx + 85, vy + 48, 0xCCFFFFFF);
                g.fill(vx + 18, vy + 18, vx + 68, vy + 35, 0xEEFFF0D0);
                g.fill(vx + 10, vy + 44, vx + 85, vy + 50, 0x889A7B68);
                g.fill(vx + 60, vy + 35, vx + 140, vy + 58, 0xCCFFFFFF);
                g.fill(vx + 72, vy + 28, vx + 125, vy + 45, 0xEEFFE4B5);
                g.fill(vx + 60, vy + 54, vx + 140, vy + 60, 0x888A6B58);
            }
        } else if ("god_rays".equalsIgnoreCase(previewId)) {
            if (!isAfter) {
                g.fill(vx, vy, vx + vw, vy + vh, 0xFF5B84B1);
                g.fill(vx, vy + vh / 2, vx + vw, vy + vh, 0xFF1C381E);
            } else {
                g.fill(vx, vy, vx + vw, vy + vh, 0xFF1B263B);
                g.fill(vx, vy + vh / 2, vx + vw, vy + vh, 0xFF0D1B0F);
                for (int s = 0; s < 4; s++) {
                    int sx = vx + 20 + s * 30;
                    g.fill(sx, vy, sx + 18, vy + vh, 0x33FFE89E);
                    g.fill(sx + 4, vy, sx + 14, vy + vh, 0x44FFF4CC);
                }
            }
        } else if ("pbr_materials".equalsIgnoreCase(previewId) || previewId.contains("reflections") || previewId.contains("pbr")) {
            if (!isAfter) {
                // Vanilla flat matte block
                g.fill(vx, vy, vx + vw, vy + vh, 0xFF22262E);
                g.fill(vx + vw / 2 - 24, vy + vh / 2 - 24, vx + vw / 2 + 24, vy + vh / 2 + 24, 0xFF8A6A2C);
            } else {
                // RTX Polished Metallic Gold & Mirror Specular Sphere
                g.fill(vx, vy, vx + vw, vy + vh, 0xFF0E121B);
                int cx = vx + vw / 2;
                int cy = vy + vh / 2;
                int r = 24;
                for (int dy = -r; dy <= r; dy++) {
                    int dx = (int) Math.sqrt(Math.max(0, r * r - dy * dy));
                    float normY = (float) dy / r;
                    int goldCol = (normY < -0.35f) ? 0xFFFFE57F : ((normY < 0.15f) ? 0xFFFFC107 : 0xFFB28704);
                    g.fill(cx - dx, cy + dy, cx + dx, cy + dy + 1, goldCol);
                }
                // Sharp HDR Specular Highlight and Sky Reflection
                g.fill(cx - 10, cy - 10, cx - 2, cy - 2, 0xFFFFFFFF);
                g.fill(cx - 14, cy - 6, cx + 8, cy - 2, 0x88FFFFFF);
            }
        } else if ("omm_foliage".equalsIgnoreCase(previewId) || previewId.contains("waving") || previewId.contains("foliage")) {
            if (!isAfter) {
                // Vanilla stiff static grass
                g.fill(vx, vy, vx + vw, vy + vh, 0xFF1C2430);
                int gx = vx + vw / 2;
                int gy = vy + vh / 2;
                g.fill(gx - 2, gy - 20, gx + 2, gy + 20, 0xFF4C8A2C);
                g.fill(gx - 10, gy - 10, gx + 10, gy - 6, 0xFF4C8A2C);
            } else {
                // RTX Wind-waving grass & foliage with sunlight translucency
                g.fill(vx, vy, vx + vw, vy + vh, 0xFF0E141E);
                int gx = vx + vw / 2;
                int gy = vy + vh / 2;
                int wt = (int) ((System.currentTimeMillis() / 60) % 360);
                int bend = (int) (Math.sin(wt * 0.1) * 10);
                g.fill(gx - 2 + bend, gy - 22, gx + 3 + bend, gy - 8, 0xFF76D63E);
                g.fill(gx - 2 + bend / 2, gy - 8, gx + 3 + bend / 2, gy + 6, 0xFF52A324);
                g.fill(gx - 3, gy + 6, gx + 3, gy + 22, 0xFF356B16);
                // Wind gust streaks
                g.fill(vx + 10, gy - 15, vx + 50, gy - 13, 0x4488FFB0);
                g.fill(vx + vw - 60, gy + 5, vx + vw - 15, gy + 7, 0x4488FFB0);
            }
        } else if ("dlss_upscaling".equalsIgnoreCase(previewId) || previewId.contains("upscale")) {
            if (!isAfter) {
                g.fill(vx, vy, vx + vw, vy + vh, 0xFF1E293B);
                for (int st = 0; st < 5; st++) {
                    g.fill(vx + 20 + st * 15, vy + 55 - st * 8, vx + 20 + (st + 1) * 15, vy + vh, 0xFF94A3B8);
                }
            } else {
                g.fill(vx, vy, vx + vw, vy + vh, 0xFF0F172A);
                for (int st = 0; st < 5; st++) {
                    g.fill(vx + 20 + st * 15, vy + 55 - st * 8, vx + 20 + (st + 1) * 15, vy + vh, 0xFF38BDF8);
                }
                g.fill(vx + vw - 45, vy + 10, vx + vw - 10, vy + 24, 0xFF00E5FF);
                g.fill(vx + vw - 43, vy + 12, vx + vw - 12, vy + 22, 0xFF002B3D);
            }
        } else {
            if (!isAfter) {
                // Vanilla flat direct lighting with pitch black unbounced shadow
                g.fill(vx, vy, vx + vw, vy + vh, 0xFF181E29);
                g.fill(vx + 20, vy + 20, vx + 70, vy + 55, 0xFF475569);
                g.fill(vx + 20, vy + 55, vx + 70, vy + vh - 10, 0xFF05070A);
            } else {
                // RTX Full Path Tracing Multi-Bounce Color Bleed & Soft GI
                g.fill(vx, vy, vx + vw, vy + vh, 0xFF0B101B);
                g.fill(vx + 20, vy + 20, vx + 70, vy + 55, 0xFFF1F5F9);
                g.fill(vx + 20, vy + 55, vx + 70, vy + vh - 10, 0xFF1E3A5F);
                g.fill(vx + 70, vy + 30, vx + vw - 20, vy + vh - 10, 0x5500E5FF);
            }
        }
    }
}
