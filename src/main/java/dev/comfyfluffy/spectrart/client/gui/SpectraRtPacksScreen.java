package dev.comfyfluffy.spectrart.client.gui;

import dev.comfyfluffy.spectrart.SpectraRtConfig;
import dev.comfyfluffy.spectrart.SpectraRtMod;
import dev.comfyfluffy.spectrart.client.SpectraRtClothConfigScreen;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.awt.Desktop;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

public class SpectraRtPacksScreen extends Screen {
    private final Screen lastScreen;
    private PackList packList;
    private EditBox searchBox;
    private Button applyButton;
    private Button blurButton;
    private final Set<PackInfo> allDiscovered = new LinkedHashSet<>();
    private String statusMessage = "";
    private long statusMessageExpiry = 0L;

    public SpectraRtPacksScreen(Screen lastScreen) {
        super(Component.literal("SpectraRT Shader Packs"));
        this.lastScreen = lastScreen;
    }

    @Override
    protected void init() {
        // Extract internal shaders on load so they exist in spectrart-packs/(Internal)/
        extractInternalShaders(false);

        // Search Bar at Top
        int searchWidth = Math.min(280, this.width - 40);
        int searchX = (this.width - searchWidth) / 2;
        this.searchBox = this.addRenderableWidget(new EditBox(this.font, searchX, 10, searchWidth, 18, Component.literal("Search...")));
        this.searchBox.setHint(Component.literal("Search shader packs..."));
        this.searchBox.setResponder(text -> refreshPackList());

        int listTop = 34;
        int listBottom = this.height - 64;
        int listHeight = Math.max(30, listBottom - listTop);
        this.packList = new PackList(this.minecraft, this.width, listHeight, listTop, 36);

        reloadDiscoveredPacks();
        this.addRenderableWidget(this.packList);

        // Row 1 Buttons (Middle bottom)
        int btnWidth = 98;
        int spacing = 5;
        int row1Width = btnWidth * 4 + spacing * 3;
        int row1StartX = (this.width - row1Width) / 2;
        int y1 = this.height - 52;

        Path gameDir = FabricLoader.getInstance().getGameDir();
        Path resolvedPacksDir = gameDir.resolve("spectrart-packs");
        if (!Files.exists(resolvedPacksDir) && Files.exists(gameDir.resolve("spectrart-packs"))) {
            resolvedPacksDir = gameDir.resolve("spectrart-packs");
        }
        final Path packsDir = resolvedPacksDir;

        this.applyButton = this.addRenderableWidget(Button.builder(Component.literal("Apply"), btn -> {
            applySelectedPack();
        }).bounds(row1StartX, y1, btnWidth, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("Open Folder"), btn -> {
            try {
                Files.createDirectories(packsDir);
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                    Desktop.getDesktop().open(packsDir.toFile());
                }
            } catch (Throwable t) {
                SpectraRtMod.LOGGER.error("Failed to open shader packs folder", t);
            }
        }).bounds(row1StartX + (btnWidth + spacing), y1, btnWidth, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("Export Shaders"), btn -> {
            exportInternalShaders();
        }).bounds(row1StartX + (btnWidth + spacing) * 2, y1, btnWidth, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("Reload (F3+R)"), btn -> {
            this.minecraft.reloadResourcePacks();
            setStatus("Reloaded shader assets!", 2500);
        }).bounds(row1StartX + (btnWidth + spacing) * 3, y1, btnWidth, 20).build());

        // Row 2 Buttons (Bottom)
        int row2BtnWidth = 110;
        int row2Width = row2BtnWidth * 2 + spacing;
        int row2StartX = (this.width - row2Width) / 2;
        int y2 = this.height - 26;

        this.addRenderableWidget(Button.builder(Component.literal("Shader Options..."), btn -> {
            this.minecraft.setScreenAndShow(dev.comfyfluffy.spectrart.client.SpectraRtConfigScreen.buildScreen(this));
        }).bounds(row2StartX, y2, row2BtnWidth, 20).build());

        this.addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, btn -> {
            this.minecraft.setScreenAndShow(this.lastScreen);
        }).bounds(row2StartX + row2BtnWidth + spacing, y2, row2BtnWidth, 20).build());

        // Blur toggle in bottom right
        int blurBtnWidth = 85;
        int blurBtnX = this.width - blurBtnWidth - 10;
        this.blurButton = this.addRenderableWidget(Button.builder(
                Component.literal("Blur: " + (SpectraRtConfig.Rt.Ui.BLURRY_BACKGROUND.value() ? "ON" : "OFF")),
                btn -> {
                    boolean newVal = !SpectraRtConfig.Rt.Ui.BLURRY_BACKGROUND.value();
                    SpectraRtConfig.Rt.Ui.BLURRY_BACKGROUND.set(newVal);
                    SpectraRtConfig.save();
                    btn.setMessage(Component.literal("Blur: " + (newVal ? "ON" : "OFF")));
                }
        ).bounds(blurBtnX, y2, blurBtnWidth, 20).build());
    }

    private void reloadDiscoveredPacks() {
        allDiscovered.clear();
        allDiscovered.add(new PackInfo("(Internal)", "Built-in Vulkan Ray Tracing Engine (Full RT & Path Tracing)", true, "INTERNAL"));

        Path gameDir = FabricLoader.getInstance().getGameDir();
        scanPacksDirectory(gameDir.resolve("spectrart-packs"), allDiscovered);
        scanPacksDirectory(gameDir.resolve("shaderpacks"), allDiscovered);

        allDiscovered.add(new PackInfo("(Off / Vanilla)", "Vanilla Minecraft Rasterizer (Ray Tracing Disabled)", false, "OFF"));

        refreshPackList();
    }

    private void refreshPackList() {
        if (this.packList == null) return;

        String filter = this.searchBox != null ? this.searchBox.getValue().toLowerCase().trim() : "";
        String active = SpectraRtConfig.Rt.ACTIVE_PACK.get();
        PackEntry selectedEntry = null;
        List<PackEntry> entries = new ArrayList<>();

        for (PackInfo info : allDiscovered) {
            if (!filter.isEmpty() && !info.name.toLowerCase().contains(filter) && !info.description.toLowerCase().contains(filter)) {
                continue;
            }
            PackEntry entry = new PackEntry(info);
            entries.add(entry);
            if (info.name.equals(active)) {
                selectedEntry = entry;
            }
        }

        this.packList.setPacks(entries);

        if (selectedEntry != null) {
            this.packList.setSelected(selectedEntry);
        }
    }

    private void scanPacksDirectory(Path dir, Set<PackInfo> out) {
        try {
            if (!Files.exists(dir)) {
                Files.createDirectories(dir);
            }
            try (Stream<Path> stream = Files.list(dir)) {
                stream.forEach(p -> {
                    String fileName = p.getFileName().toString();
                    if (fileName.equals("(Internal)")) return;
                    if (Files.isDirectory(p)) {
                        out.add(new PackInfo(fileName, "Folder: " + dir.getFileName() + "/" + fileName, false, "FOLDER"));
                    } else if (fileName.toLowerCase().endsWith(".zip")) {
                        out.add(new PackInfo(fileName, "ZIP Archive: " + dir.getFileName() + "/" + fileName, false, "ZIP"));
                    }
                });
            }
        } catch (IOException e) {
            SpectraRtMod.LOGGER.debug("Could not scan directory {}", dir, e);
        }
    }

    private void applySelectedPack() {
        PackEntry selected = this.packList.getSelected();
        if (selected != null) {
            SpectraRtConfig.Rt.ACTIVE_PACK.set(selected.info.name);
            SpectraRtConfig.save();
            this.minecraft.reloadResourcePacks();
            setStatus("Applied pack: " + selected.info.name, 3000);
            refreshPackList();
        }
    }

    private void setStatus(String message, long durationMs) {
        this.statusMessage = message;
        this.statusMessageExpiry = System.currentTimeMillis() + durationMs;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor guiGraphicsExtractor, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(guiGraphicsExtractor, mouseX, mouseY, partialTick);

        // Status Toast Message
        if (System.currentTimeMillis() < statusMessageExpiry && !statusMessage.isEmpty()) {
            int msgWidth = this.font.width(statusMessage);
            int msgX = (this.width - msgWidth) / 2;
            int msgY = this.height - 76;
            guiGraphicsExtractor.fill(msgX - 8, msgY - 4, msgX + msgWidth + 8, msgY + 14, 0xCC112233);
            guiGraphicsExtractor.outline(msgX - 8, msgY - 4, msgWidth + 16, 18, 0xFF44AAFF);
            guiGraphicsExtractor.text(this.font, statusMessage, msgX, msgY, 0xFFFFFFFF);
        }
    }

    // ------------------------------------------------------------------
    // Internal shader extraction & export
    // ------------------------------------------------------------------
    private void exportInternalShaders() {
        Path destRoot = FabricLoader.getInstance().getGameDir()
                .resolve("spectrart-packs").resolve("SpectraRT-Internal-RT");
        try {
            extractInternalShadersTo(destRoot);
            setStatus("Exported shaders to spectrart-packs/SpectraRT-Internal-RT!", 4000);
            reloadDiscoveredPacks();
        } catch (Throwable t) {
            SpectraRtMod.LOGGER.error("Failed to export shaders", t);
            setStatus("Export failed: " + t.getMessage(), 4000);
        }
    }

    private static void extractInternalShaders() {
        Path destRoot = FabricLoader.getInstance().getGameDir()
                .resolve("spectrart-packs").resolve("(Internal)");
        extractInternalShadersTo(destRoot);
    }

    private static void extractInternalShaders(boolean force) {
        Path destRoot = FabricLoader.getInstance().getGameDir()
                .resolve("spectrart-packs").resolve("(Internal)");
        extractInternalShadersTo(destRoot);
    }

    private static void extractInternalShadersTo(Path destRoot) {
        try {
            Files.createDirectories(destRoot);
        } catch (IOException e) {
            SpectraRtMod.LOGGER.warn("Could not create shader pack directory {}", destRoot, e);
            return;
        }

        FabricLoader.getInstance().getModContainer("spectrart").ifPresent(container -> {
            for (Path root : container.getRootPaths()) {
                Path shadersDir = root.resolve("spectrart/shaders");
                if (!Files.isDirectory(shadersDir)) continue;
                try {
                    Files.walkFileTree(shadersDir, new SimpleFileVisitor<>() {
                        @Override
                        public FileVisitResult visitFile(Path src, BasicFileAttributes attrs) {
                            try {
                                String relative = shadersDir.relativize(src).toString();
                                Path dest = destRoot.resolve(relative);
                                long srcSize = attrs.size();
                                if (Files.exists(dest) && Files.size(dest) == srcSize) {
                                    return FileVisitResult.CONTINUE;
                                }
                                Files.createDirectories(dest.getParent());
                                Files.copy(src, dest, StandardCopyOption.REPLACE_EXISTING);
                            } catch (IOException e) {
                                SpectraRtMod.LOGGER.warn("Failed to extract shader: {}", src, e);
                            }
                            return FileVisitResult.CONTINUE;
                        }
                    });
                } catch (IOException e) {
                    SpectraRtMod.LOGGER.warn("Failed to walk internal shaders in {}", shadersDir, e);
                }
            }
        });
    }

    // ------------------------------------------------------------------
    // Pack list & entries
    // ------------------------------------------------------------------
    public record PackInfo(String name, String description, boolean internal, String type) {}

    public class PackList extends ObjectSelectionList<PackEntry> {
        public PackList(Minecraft minecraft, int width, int height, int y0, int itemHeight) {
            super(minecraft, width, height, y0, itemHeight);
        }

        public void setPacks(List<PackEntry> entries) {
            this.replaceEntries(entries);
        }

        @Override
        public int getRowWidth() {
            return Math.min(360, this.width - 40);
        }
    }

    public class PackEntry extends ObjectSelectionList.Entry<PackEntry> {
        public final PackInfo info;
        private long lastClickTime = 0L;

        public PackEntry(PackInfo info) {
            this.info = info;
            this.setHeight(36);
            this.setWidth(Math.min(360, SpectraRtPacksScreen.this.width - 40));
        }

        @Override
        public Component getNarration() {
            return Component.literal(info.name);
        }

        @Override
        public void extractContent(GuiGraphicsExtractor guiGraphicsExtractor, int mouseX, int mouseY, boolean isHovered, float partialTick) {
            boolean isSelected = SpectraRtPacksScreen.this.packList.getSelected() == this;
            boolean isActive = info.name.equals(SpectraRtConfig.Rt.ACTIVE_PACK.get());
            int left = this.getX();
            int top = this.getY();
            int rowWidth = this.getWidth();
            int cardHeight = Math.max(28, this.getHeight() - 4);

            // Background card highlighting
            if (isSelected) {
                guiGraphicsExtractor.fill(left, top, left + rowWidth, top + cardHeight, 0x661E3A5F);
                guiGraphicsExtractor.outline(left, top, rowWidth, cardHeight, 0xFF5B9BF8);
            } else if (isHovered) {
                guiGraphicsExtractor.fill(left, top, left + rowWidth, top + cardHeight, 0x33FFFFFF);
                guiGraphicsExtractor.outline(left, top, rowWidth, cardHeight, 0x66FFFFFF);
            } else {
                guiGraphicsExtractor.fill(left, top, left + rowWidth, top + cardHeight, 0x22000000);
                guiGraphicsExtractor.outline(left, top, rowWidth, cardHeight, 0x33FFFFFF);
            }

            int nameColor = isSelected ? 0xFFFFFFA0 : (isHovered ? 0xFFFFFFFF : 0xFFE0E0E0);
            int descColor = 0xFFAAAAAA;

            // Draw title
            guiGraphicsExtractor.text(SpectraRtPacksScreen.this.font, info.name, left + 8, top + 5, nameColor);

            // Draw subtitle
            guiGraphicsExtractor.text(SpectraRtPacksScreen.this.font, info.description, left + 8, top + 18, descColor);

            // Badges
            int rightOffset = left + rowWidth - 8;
            if (isActive) {
                String badge = "[ACTIVE]";
                int badgeWidth = SpectraRtPacksScreen.this.font.width(badge);
                guiGraphicsExtractor.text(SpectraRtPacksScreen.this.font, badge, rightOffset - badgeWidth, top + 5, 0xFF55FF55);
            } else if (info.internal) {
                String badge = "[BUILT-IN]";
                int badgeWidth = SpectraRtPacksScreen.this.font.width(badge);
                guiGraphicsExtractor.text(SpectraRtPacksScreen.this.font, badge, rightOffset - badgeWidth, top + 5, 0xFF55FFFF);
            }
        }

        @Override
        public boolean mouseClicked(MouseButtonEvent mouseButtonEvent, boolean onPress) {
            SpectraRtPacksScreen.this.packList.setSelected(this);
            long now = System.currentTimeMillis();
            if (now - lastClickTime < 300L) {
                applySelectedPack();
            }
            lastClickTime = now;
            return true;
        }
    }
}
