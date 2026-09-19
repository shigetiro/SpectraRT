package dev.comfyfluffy.spectrart;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

public class PreviewAssetGenerator {

    private static final int WIDTH = 512;
    private static final int HEIGHT = 288;
    private static final Path OUT_DIR = Path.of("src/main/resources/assets/spectrart/textures/gui/preview");

    @Test
    public void generateAllPreviewTextures() throws IOException {
        Files.createDirectories(OUT_DIR);

        saveImage("water_caustics_before.png", generateWaterBefore());
        saveImage("water_caustics_after.png", generateWaterAfter());

        saveImage("god_rays_before.png", generateGodRaysBefore());
        saveImage("god_rays_after.png", generateGodRaysAfter());

        saveImage("pbr_materials_before.png", generatePbrBefore());
        saveImage("pbr_materials_after.png", generatePbrAfter());

        saveImage("dlss_upscaling_before.png", generateDlssBefore());
        saveImage("dlss_upscaling_after.png", generateDlssAfter());

        saveImage("path_tracing_gi_before.png", generateGiBefore());
        saveImage("path_tracing_gi_after.png", generateGiAfter());

        saveImage("clouds_before.png", generateCloudsBefore());
        saveImage("clouds_after.png", generateCloudsAfter());

        saveImage("atmosphere_before.png", generateAtmosphereBefore());
        saveImage("atmosphere_after.png", generateAtmosphereAfter());

        saveImage("post_processing_before.png", generatePostBefore());
        saveImage("post_processing_after.png", generatePostAfter());

        saveImage("hybrid_rt_before.png", generateHybridBefore());
        saveImage("hybrid_rt_after.png", generateHybridAfter());

        saveImage("omm_foliage_before.png", generateOmmBefore());
        saveImage("omm_foliage_after.png", generateOmmAfter());

        saveImage("general_engine_before.png", generateEngineBefore());
        saveImage("general_engine_after.png", generateEngineAfter());

        saveImage("diagnostics_before.png", generateDiagBefore());
        saveImage("diagnostics_after.png", generateDiagAfter());

        System.out.println("Successfully generated all 24 preview textures in " + OUT_DIR.toAbsolutePath());
    }

    private void saveImage(String filename, BufferedImage img) throws IOException {
        File file = OUT_DIR.resolve(filename).toFile();
        ImageIO.write(img, "png", file);
    }

    private static Graphics2D initG2D(BufferedImage img) {
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        return g;
    }

    // 1. Water Caustics
    private BufferedImage generateWaterBefore() {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = initG2D(img);
        // Flat blue water surface
        g.setPaint(new GradientPaint(0, 0, new Color(0x3B, 0x7A, 0xC4), 0, HEIGHT, new Color(0x1E, 0x48, 0x7E)));
        g.fillRect(0, 0, WIDTH, HEIGHT);
        // Sandy floor with blocky grid
        g.setColor(new Color(0xD8, 0xC8, 0x8C));
        g.fillRect(0, HEIGHT / 2, WIDTH, HEIGHT / 2);
        g.setColor(new Color(0xB8, 0xA8, 0x70));
        for (int x = 0; x < WIDTH; x += 32) {
            for (int y = HEIGHT / 2; y < HEIGHT; y += 32) {
                g.drawRect(x, y, 32, 32);
            }
        }
        g.dispose();
        return img;
    }

    private BufferedImage generateWaterAfter() {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = initG2D(img);
        // Deep turquoise water gradient
        g.setPaint(new GradientPaint(0, 0, new Color(0x05, 0x50, 0x70), 0, HEIGHT, new Color(0x00, 0x22, 0x38)));
        g.fillRect(0, 0, WIDTH, HEIGHT);

        // Sandy seabed with depth shading
        g.setPaint(new GradientPaint(0, HEIGHT / 2, new Color(0x10, 0x80, 0x90), 0, HEIGHT, new Color(0x04, 0x30, 0x40)));
        g.fillRect(0, HEIGHT / 2, WIDTH, HEIGHT / 2);

        // Voronoi Caustic light network
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.45f));
        g.setColor(new Color(0x60, 0xFF, 0xEE));
        Random rnd = new Random(42);
        for (int i = 0; i < 40; i++) {
            int cx = rnd.nextInt(WIDTH);
            int cy = HEIGHT / 2 + rnd.nextInt(HEIGHT / 2);
            int r = 20 + rnd.nextInt(35);
            g.drawOval(cx - r, cy - r / 2, r * 2, r);
            g.fillOval(cx - 3, cy - 2, 6, 4);
        }

        // Volumetric underwater sunbeams
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.25f));
        for (int i = 0; i < 5; i++) {
            Polygon poly = new Polygon();
            int sx = 50 + i * 90;
            poly.addPoint(sx, 0);
            poly.addPoint(sx + 30, 0);
            poly.addPoint(sx + 100, HEIGHT);
            poly.addPoint(sx + 40, HEIGHT);
            g.setPaint(new GradientPaint(sx, 0, new Color(0x80, 0xFF, 0xFF), sx + 80, HEIGHT, new Color(0x00, 0x00, 0x00, 0)));
            g.fillPolygon(poly);
        }
        g.dispose();
        return img;
    }

    // 2. God Rays & Fog
    private BufferedImage generateGodRaysBefore() {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = initG2D(img);
        // Plain sky
        g.setPaint(new GradientPaint(0, 0, new Color(0x70, 0x98, 0xC0), 0, HEIGHT, new Color(0xC0, 0xD4, 0xE8)));
        g.fillRect(0, 0, WIDTH, HEIGHT);
        // Flat pine trees
        g.setColor(new Color(0x18, 0x30, 0x18));
        for (int i = 0; i < 8; i++) {
            int tx = i * 70;
            Polygon tree = new Polygon();
            tree.addPoint(tx + 35, 60 + (i % 3) * 20);
            tree.addPoint(tx, HEIGHT);
            tree.addPoint(tx + 70, HEIGHT);
            g.fillPolygon(tree);
        }
        g.dispose();
        return img;
    }

    private BufferedImage generateGodRaysAfter() {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = initG2D(img);
        // Rich warm sky
        g.setPaint(new GradientPaint(0, 0, new Color(0x28, 0x48, 0x78), 0, HEIGHT, new Color(0xF8, 0xD0, 0x90)));
        g.fillRect(0, 0, WIDTH, HEIGHT);

        // Sun disc
        g.setPaint(new RadialGradientPaint(120, 70, 160, new float[]{0.0f, 0.3f, 1.0f},
                new Color[]{new Color(0xFF, 0xFF, 0xF0), new Color(0xFF, 0xDF, 0x80, 180), new Color(0xFF, 0x90, 0x20, 0)}));
        g.fillOval(120 - 160, 70 - 160, 320, 320);

        // Trees
        g.setColor(new Color(0x0C, 0x18, 0x10));
        for (int i = 0; i < 8; i++) {
            int tx = i * 70;
            Polygon tree = new Polygon();
            tree.addPoint(tx + 35, 60 + (i % 3) * 20);
            tree.addPoint(tx, HEIGHT);
            tree.addPoint(tx + 70, HEIGHT);
            g.fillPolygon(tree);
        }

        // Volumetric god ray shafts streaming through trees
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.40f));
        for (int i = 0; i < 7; i++) {
            Polygon beam = new Polygon();
            beam.addPoint(120, 70);
            beam.addPoint(120 + 20, 70);
            beam.addPoint(i * 90 + 60, HEIGHT);
            beam.addPoint(i * 90 - 20, HEIGHT);
            g.setPaint(new GradientPaint(120, 70, new Color(0xFF, 0xFA, 0xD0), i * 90, HEIGHT, new Color(0xFF, 0xAA, 0x40, 30)));
            g.fillPolygon(beam);
        }

        // Height fog near ground
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.35f));
        g.setPaint(new GradientPaint(0, HEIGHT - 90, new Color(0, 0, 0, 0), 0, HEIGHT, new Color(0xFF, 0xE4, 0xB0)));
        g.fillRect(0, HEIGHT - 90, WIDTH, 90);

        g.dispose();
        return img;
    }

    // 3. PBR Materials
    private BufferedImage generatePbrBefore() {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = initG2D(img);
        g.setColor(new Color(0x30, 0x30, 0x35));
        g.fillRect(0, 0, WIDTH, HEIGHT);
        // Flat cobblestone / stone bricks
        g.setColor(new Color(0x70, 0x70, 0x70));
        g.fillRect(50, 40, 180, 200);
        g.setColor(new Color(0x50, 0x50, 0x50));
        for (int y = 40; y < 240; y += 40) {
            g.drawLine(50, y, 230, y);
            for (int x = 50 + ((y / 40) % 2) * 45; x < 230; x += 90) {
                g.drawLine(x, y, x, y + 40);
            }
        }
        // Flat copper block
        g.setColor(new Color(0xC0, 0x68, 0x4C));
        g.fillRect(280, 40, 180, 200);
        g.dispose();
        return img;
    }

    private BufferedImage generatePbrAfter() {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = initG2D(img);
        g.setColor(new Color(0x10, 0x14, 0x1C));
        g.fillRect(0, 0, WIDTH, HEIGHT);

        // PBR Relief Stone with POM Depth & Ambient Occlusion
        g.setPaint(new GradientPaint(50, 40, new Color(0x88, 0x8C, 0x96), 230, 240, new Color(0x40, 0x44, 0x4E)));
        g.fillRect(50, 40, 180, 200);
        for (int y = 40; y < 240; y += 40) {
            // Shadowed deep mortar groove
            g.setColor(new Color(0x10, 0x10, 0x14));
            g.fillRect(50, y - 2, 180, 5);
            // Highlighted top bevel edge
            g.setColor(new Color(0xCC, 0xD0, 0xDC));
            g.fillRect(50, y + 3, 180, 2);

            for (int x = 50 + ((y / 40) % 2) * 45; x < 230; x += 90) {
                g.setColor(new Color(0x10, 0x10, 0x14));
                g.fillRect(x - 2, y, 4, 40);
                g.setColor(new Color(0xCC, 0xD0, 0xDC));
                g.fillRect(x + 2, y, 2, 40);
            }
        }

        // PBR Polished Copper with Metallic Specular Sheen & Fresnel
        g.setPaint(new GradientPaint(280, 40, new Color(0xE0, 0x85, 0x60), 460, 240, new Color(0x70, 0x30, 0x1C)));
        g.fillRect(280, 40, 180, 200);

        // Specular highlight band
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.65f));
        g.setPaint(new RadialGradientPaint(370, 110, 90, new float[]{0.0f, 0.4f, 1.0f},
                new Color[]{new Color(0xFF, 0xEE, 0xDD), new Color(0xF0, 0x90, 0x70, 150), new Color(0, 0, 0, 0)}));
        g.fillOval(370 - 90, 110 - 70, 180, 140);

        g.dispose();
        return img;
    }

    // 4. DLSS & Upscaling
    private BufferedImage generateDlssBefore() {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = initG2D(img);
        g.setColor(new Color(0x1A, 0x20, 0x2C));
        g.fillRect(0, 0, WIDTH, HEIGHT);

        // Aliased pixelated stair-step edges
        g.setColor(new Color(0x00, 0xE5, 0xFF));
        int px = 40, py = 220;
        while (px < 460 && py > 60) {
            g.fillRect(px, py, 18, 12);
            px += 18;
            py -= 7;
        }

        g.setColor(new Color(0xFF, 0xD0, 0x40));
        for (int i = 0; i < 15; i++) {
            g.fillRect(100 + i * 22, 100 + (i % 2) * 15, 8, 8);
        }
        g.dispose();
        return img;
    }

    private BufferedImage generateDlssAfter() {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = initG2D(img);
        g.setColor(new Color(0x1A, 0x20, 0x2C));
        g.fillRect(0, 0, WIDTH, HEIGHT);

        // Smooth sub-pixel reconstructed line
        g.setColor(new Color(0x00, 0xE5, 0xFF));
        g.setStroke(new BasicStroke(10.0f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawLine(40, 220, 460, 60);

        // Glow
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.35f));
        g.setStroke(new BasicStroke(20.0f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawLine(40, 220, 460, 60);

        g.setComposite(AlphaComposite.SrcOver);
        g.setColor(new Color(0xFF, 0xD0, 0x40));
        for (int i = 0; i < 15; i++) {
            g.fillOval(100 + i * 22, 100 + (i % 2) * 15, 9, 9);
        }

        g.dispose();
        return img;
    }

    // 5. Global Illumination (Path Tracing)
    private BufferedImage generateGiBefore() {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = initG2D(img);
        // Harsh dark room with 1 point light
        g.setColor(new Color(0x08, 0x08, 0x0C));
        g.fillRect(0, 0, WIDTH, HEIGHT);
        // Torch
        g.setColor(new Color(0xFF, 0x90, 0x10));
        g.fillOval(250, 130, 12, 12);
        // Small harsh circle around torch
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.4f));
        g.setColor(new Color(0xFF, 0xC0, 0x40));
        g.fillOval(256 - 60, 136 - 60, 120, 120);
        g.dispose();
        return img;
    }

    private BufferedImage generateGiAfter() {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = initG2D(img);
        // Rich multi-bounce indirect GI
        g.setPaint(new RadialGradientPaint(256, 136, 240, new float[]{0.0f, 0.4f, 0.8f, 1.0f},
                new Color[]{new Color(0xFF, 0xF0, 0xC0), new Color(0xF0, 0x90, 0x40, 180), new Color(0x80, 0x30, 0x50, 90), new Color(0x10, 0x12, 0x20)}));
        g.fillRect(0, 0, WIDTH, HEIGHT);

        // Sunlight bounce on floor
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.5f));
        g.setPaint(new GradientPaint(0, HEIGHT - 80, new Color(0xFF, 0xDD, 0x88), 0, HEIGHT, new Color(0x90, 0x40, 0x10)));
        g.fillRect(0, HEIGHT - 80, WIDTH, 80);

        // Soft contact AO in corners
        g.setPaint(new GradientPaint(0, 0, new Color(0x05, 0x05, 0x0A, 220), 0, 40, new Color(0, 0, 0, 0)));
        g.fillRect(0, 0, WIDTH, 40);

        // Colored light source (Soul lantern / Amethyst)
        g.setPaint(new RadialGradientPaint(80, 180, 90, new float[]{0.0f, 0.5f, 1.0f},
                new Color[]{new Color(0x00, 0xFF, 0xDD), new Color(0x00, 0x88, 0xFF, 120), new Color(0, 0, 0, 0)}));
        g.fillRect(0, 90, 180, 180);

        g.dispose();
        return img;
    }

    // 6. Volumetric Clouds
    private BufferedImage generateCloudsBefore() {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = initG2D(img);
        g.setPaint(new GradientPaint(0, 0, new Color(0x4A, 0x8A, 0xD4), 0, HEIGHT, new Color(0x88, 0xB8, 0xE8)));
        g.fillRect(0, 0, WIDTH, HEIGHT);
        // Flat white rectangles
        g.setColor(new Color(0xEE, 0xF2, 0xF8));
        g.fillRect(40, 80, 140, 24);
        g.fillRect(220, 60, 180, 28);
        g.fillRect(100, 120, 260, 26);
        g.dispose();
        return img;
    }

    private BufferedImage generateCloudsAfter() {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = initG2D(img);
        // Sunset sky
        g.setPaint(new GradientPaint(0, 0, new Color(0x18, 0x30, 0x60), 0, HEIGHT, new Color(0xF8, 0x90, 0x50)));
        g.fillRect(0, 0, WIDTH, HEIGHT);

        // 3D volumetric cloud puffs
        Random rnd = new Random(100);
        for (int i = 0; i < 25; i++) {
            int cx = 60 + rnd.nextInt(380);
            int cy = 60 + rnd.nextInt(120);
            int r = 35 + rnd.nextInt(45);

            // Shaded cloud base
            g.setPaint(new RadialGradientPaint(cx, cy, r, new float[]{0.0f, 0.7f, 1.0f},
                    new Color[]{new Color(0xFF, 0xFF, 0xFA), new Color(0xEA, 0xBE, 0x9E), new Color(0x80, 0x50, 0x70, 0)}));
            g.fillOval(cx - r, cy - r / 2, r * 2, r);

            // Golden silver-lining highlight
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.4f));
            g.setColor(new Color(0xFF, 0xE0, 0x80));
            g.drawOval(cx - r, cy - r / 2, r * 2, r);
            g.setComposite(AlphaComposite.SrcOver);
        }
        g.dispose();
        return img;
    }

    // 7. Atmosphere & Celestial
    private BufferedImage generateAtmosphereBefore() {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = initG2D(img);
        g.setColor(new Color(0x06, 0x08, 0x10));
        g.fillRect(0, 0, WIDTH, HEIGHT);
        // Square moon
        g.setColor(new Color(0xFA, 0xFA, 0xF0));
        g.fillRect(220, 60, 48, 48);
        // Random white dots
        g.setColor(Color.WHITE);
        Random r = new Random(123);
        for (int i = 0; i < 50; i++) {
            g.fillRect(r.nextInt(WIDTH), r.nextInt(HEIGHT), 2, 2);
        }
        g.dispose();
        return img;
    }

    private BufferedImage generateAtmosphereAfter() {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = initG2D(img);
        g.setColor(new Color(0x04, 0x06, 0x10));
        g.fillRect(0, 0, WIDTH, HEIGHT);

        // Cosmic Nebula
        g.setPaint(new RadialGradientPaint(380, 90, 160, new float[]{0.0f, 0.5f, 1.0f},
                new Color[]{new Color(0xD0, 0x40, 0xC0, 180), new Color(0x30, 0x10, 0x80, 100), new Color(0, 0, 0, 0)}));
        g.fillOval(380 - 160, 90 - 160, 320, 320);

        // Aurora Borealis curtains
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.45f));
        for (int i = 0; i < 4; i++) {
            Path2D.Float path = new Path2D.Float();
            path.moveTo(0, 160 + i * 20);
            path.curveTo(120, 80 + i * 25, 280, 180 + i * 20, WIDTH, 100 + i * 25);
            path.lineTo(WIDTH, 0);
            path.lineTo(0, 0);
            path.closePath();
            g.setPaint(new GradientPaint(0, 60, new Color(0x00, 0xFF, 0x99), WIDTH, 160, new Color(0x99, 0x33, 0xFF, 40)));
            g.fill(path);
        }

        // 3D Moon with Maria & craters
        g.setComposite(AlphaComposite.SrcOver);
        g.setPaint(new RadialGradientPaint(140, 100, 35, new float[]{0.0f, 0.8f, 1.0f},
                new Color[]{new Color(0xFF, 0xFF, 0xFA), new Color(0xC0, 0xC8, 0xD4), new Color(0x40, 0x48, 0x54)}));
        g.fillOval(140 - 35, 100 - 35, 70, 70);
        g.setColor(new Color(0x50, 0x58, 0x64, 150));
        g.fillOval(130, 90, 16, 12);
        g.fillOval(150, 105, 14, 10);
        g.fillOval(142, 115, 10, 8);

        g.dispose();
        return img;
    }

    // 8. Post Processing & Bloom
    private BufferedImage generatePostBefore() {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = initG2D(img);
        g.setColor(new Color(0x10, 0x12, 0x18));
        g.fillRect(0, 0, WIDTH, HEIGHT);
        // Clipped SDR torch
        g.setColor(new Color(0xFF, 0xFF, 0xFF));
        g.fillRect(240, 120, 32, 48);
        g.dispose();
        return img;
    }

    private BufferedImage generatePostAfter() {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = initG2D(img);
        g.setColor(new Color(0x0B, 0x0E, 0x14));
        g.fillRect(0, 0, WIDTH, HEIGHT);

        // Multi-tier HDR Bloom pyramid
        g.setPaint(new RadialGradientPaint(256, 144, 150, new float[]{0.0f, 0.2f, 0.6f, 1.0f},
                new Color[]{new Color(0xFF, 0xFF, 0xF0), new Color(0xFF, 0xA0, 0x20, 200), new Color(0xFF, 0x40, 0x10, 80), new Color(0, 0, 0, 0)}));
        g.fillOval(256 - 150, 144 - 150, 300, 300);

        // Anamorphic flare streak
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.5f));
        g.setPaint(new GradientPaint(0, 144, new Color(0, 0, 0, 0), 256, 144, new Color(0x60, 0xC0, 0xFF, 220)));
        g.fillRect(0, 142, 256, 4);
        g.setPaint(new GradientPaint(256, 144, new Color(0x60, 0xC0, 0xFF, 220), WIDTH, 144, new Color(0, 0, 0, 0)));
        g.fillRect(256, 142, 256, 4);

        g.dispose();
        return img;
    }

    // 9. Hybrid RT
    private BufferedImage generateHybridBefore() {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = initG2D(img);
        g.setPaint(new GradientPaint(0, 0, new Color(0x60, 0x90, 0xC0), 0, HEIGHT, new Color(0x90, 0xC0, 0xE0)));
        g.fillRect(0, 0, WIDTH, HEIGHT);
        // Hard jagged shadow
        g.setColor(new Color(0x30, 0x30, 0x30));
        g.fillRect(100, 160, 180, 80);
        g.dispose();
        return img;
    }

    private BufferedImage generateHybridAfter() {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = initG2D(img);
        g.setPaint(new GradientPaint(0, 0, new Color(0x40, 0x70, 0xB0), 0, HEIGHT, new Color(0x80, 0xB0, 0xE0)));
        g.fillRect(0, 0, WIDTH, HEIGHT);

        // Soft RT Penumbra shadow
        g.setPaint(new RadialGradientPaint(190, 200, 90, new float[]{0.0f, 0.6f, 1.0f},
                new Color[]{new Color(0x10, 0x14, 0x20, 220), new Color(0x20, 0x28, 0x38, 120), new Color(0, 0, 0, 0)}));
        g.fillOval(100, 160, 180, 80);

        // RT Water reflection
        g.setPaint(new GradientPaint(0, HEIGHT - 70, new Color(0x10, 0x50, 0x80, 180), 0, HEIGHT, new Color(0x05, 0x20, 0x40)));
        g.fillRect(0, HEIGHT - 70, WIDTH, 70);

        g.dispose();
        return img;
    }

    // 10. OMM Foliage
    private BufferedImage generateOmmBefore() {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = initG2D(img);
        g.setColor(new Color(0x20, 0x38, 0x20));
        g.fillRect(0, 0, WIDTH, HEIGHT);
        g.setColor(new Color(0x40, 0x70, 0x30));
        for (int i = 0; i < 40; i++) {
            g.fillRect(30 + (i * 27) % 450, 30 + (i * 19) % 220, 28, 28);
        }
        g.dispose();
        return img;
    }

    private BufferedImage generateOmmAfter() {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = initG2D(img);
        g.setColor(new Color(0x10, 0x24, 0x14));
        g.fillRect(0, 0, WIDTH, HEIGHT);
        // Backlit foliage with micro-leaf translucency
        Random r = new Random(55);
        for (int i = 0; i < 60; i++) {
            int lx = 20 + r.nextInt(460);
            int ly = 20 + r.nextInt(240);
            g.setPaint(new RadialGradientPaint(lx + 12, ly + 12, 20, new float[]{0.0f, 0.7f, 1.0f},
                    new Color[]{new Color(0x90, 0xEE, 0x50), new Color(0x30, 0x88, 0x20), new Color(0x10, 0x40, 0x10)}));
            g.fillOval(lx, ly, 24, 20);
        }
        g.dispose();
        return img;
    }

    // 11. Engine
    private BufferedImage generateEngineBefore() {
        return generateGiBefore();
    }

    private BufferedImage generateEngineAfter() {
        return generateGiAfter();
    }

    // 12. Diagnostics
    private BufferedImage generateDiagBefore() {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = initG2D(img);
        g.setColor(new Color(0x33, 0x38, 0x42));
        g.fillRect(0, 0, WIDTH, HEIGHT);
        g.setColor(Color.WHITE);
        g.drawString("Normal Scene Image (RGB)", 30, 40);
        g.dispose();
        return img;
    }

    private BufferedImage generateDiagAfter() {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = initG2D(img);
        // False color normals (Red=X, Green=Y, Blue=Z)
        g.setPaint(new GradientPaint(0, 0, new Color(0xFF, 0x20, 0x40), WIDTH, HEIGHT, new Color(0x20, 0xFF, 0x80)));
        g.fillRect(0, 0, WIDTH, HEIGHT);
        g.setColor(new Color(0x20, 0x40, 0xFF, 180));
        g.fillOval(WIDTH / 4, HEIGHT / 4, WIDTH / 2, HEIGHT / 2);
        g.setColor(Color.WHITE);
        g.drawString("G-Buffer Normal Vector (World RGB)", 30, 40);
        g.dispose();
        return img;
    }
}
