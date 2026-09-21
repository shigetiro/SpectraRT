package dev.comfyfluffy.spectrart.client.gui;

import dev.comfyfluffy.spectrart.SpectraRtConfig;
import dev.comfyfluffy.spectrart.SpectraRtMod;
import dev.comfyfluffy.spectrart.client.gui.components.*;
import dev.comfyfluffy.spectrart.client.gui.preset.SpectraRtPresets;
import dev.comfyfluffy.spectrart.client.gui.preview.VisualPreviewCard;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

public class SpectraRtCustomSettingsScreen extends Screen {

    public record SubCategoryTab(String id, String label) {}

    private final Screen lastScreen;
    private final List<SettingRow> allRows = new ArrayList<>();
    private final List<SettingRow> visibleRows = new ArrayList<>();
    private final VisualPreviewCard previewCard = new VisualPreviewCard();

    private static SettingCategory activeCategory = SettingCategory.ENGINE;
    private static SpectraRtPresets activePreset = SpectraRtPresets.BALANCED;
    private static String activeSubGroup = "ALL";
    private boolean isPresetDropdownOpen = false;

    // Moveable & Resizable Dialog Geometry (Persistent across screen re-opens)
    private static int dialogCustomW = 540;
    private static int dialogCustomH = 400;
    private static int dialogOffsetX = 0;
    private static int dialogOffsetY = 0;
    private boolean isDraggingDialog = false;
    private boolean isResizingDialog = false;
    private double dragStartMouseX = 0;
    private double dragStartMouseY = 0;
    private int dragStartOffsetX = 0;
    private int dragStartOffsetY = 0;
    private int resizeStartW = 540;
    private int resizeStartH = 400;

    private EditBox searchBox;
    private int scrollOffset = 0;
    private int maxScroll = 0;
    private boolean isDraggingScrollbar = false;
    private int scrollbarDragStartY = 0;
    private boolean isDraggingHeaderOpacity = false;

    // Toast feedback
    private String toastMessage = "";
    private long toastExpiry = 0L;
    private int toastColor = SpectraRtTheme.CYAN_PRIMARY;

    public SpectraRtCustomSettingsScreen(Screen lastScreen) {
        super(Component.literal("SpectraRT Shader Options"));
        this.lastScreen = lastScreen;
    }

    @Override
    protected void init() {
        allRows.clear();
        buildSettingsHierarchy();

        // Safety clamp dialog dimensions and offset against current screen size
        dialogCustomW = Math.max(360, Math.min(this.width - 20, dialogCustomW));
        dialogCustomH = Math.max(260, Math.min(this.height - 20, dialogCustomH));
        int maxOffsetX = Math.max(0, (this.width - dialogCustomW) / 2);
        int maxOffsetY = Math.max(0, (this.height - dialogCustomH) / 2);
        dialogOffsetX = Math.clamp(dialogOffsetX, -maxOffsetX, maxOffsetX);
        dialogOffsetY = Math.clamp(dialogOffsetY, -maxOffsetY, maxOffsetY);

        int searchWidth = Math.min(160, Math.max(90, this.width / 5));
        int searchX = 140;
        this.searchBox = new EditBox(this.font, searchX, 9, searchWidth, 20, Component.literal("Search..."));
        this.searchBox.setHint(Component.literal("Search settings..."));
        this.searchBox.setResponder(text -> filterRows());
        this.addRenderableWidget(this.searchBox);

        filterRows();

        if (!visibleRows.isEmpty()) {
            previewCard.setSetting(visibleRows.get(0));
        }
    }

    public void showToast(String message, int color, long durationMs) {
        this.toastMessage = message;
        this.toastColor = color;
        this.toastExpiry = System.currentTimeMillis() + durationMs;
    }

    public void buildSettingsHierarchy() {
        allRows.clear();

        // ── 1. CORE & ENGINE ───────────────────────────────────────────────
        addToggle("rt_enabled", SettingCategory.ENGINE, "Enable Ray Tracing",
                "Master switch for real-time Vulkan hardware ray tracing & path tracing pipeline.",
                FpsImpact.HIGH, "~250 MB", "Hardware BVH Raygen", "general_engine", "master rt enable raytracing",
                SpectraRtConfig.Rt.ENABLED.value(), SpectraRtConfig.Rt.ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.ENABLED.set(val));

        addToggle("hdr_enabled", SettingCategory.ENGINE, "HDR 10-Bit Color Pipeline (PQ/HDR10)",
                "Enables direct 10-bit Rec.2020 HDR display swapchain output with dynamic luminance.",
                FpsImpact.VERY_LOW, "0 MB", "HDR10 Pipeline", "general_engine", "hdr 10bit rec2020 luminance pq display engine",
                SpectraRtConfig.Rt.Hdr.ENABLED.value(), SpectraRtConfig.Rt.Hdr.ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.Hdr.ENABLED.set(val));


        addEnumRadio("render_tier", SettingCategory.ENGINE, "Render Mode",
                "Select rendering pipeline: Vanilla Raster, Software RT (Iris-style SSGI & GTAO), Hardware RT (Hybrid), or Full Path Tracing.",
                FpsImpact.HIGH, "~380 MB", "Pipeline Mode", "hybrid_rt", "render tier hybrid path tracing vanilla raster software",
                List.of(SpectraRtConfig.RenderTier.VANILLA_RASTER, SpectraRtConfig.RenderTier.SOFTWARE_RT, SpectraRtConfig.RenderTier.HYBRID_RT, SpectraRtConfig.RenderTier.FULL_PATH_TRACING),
                SpectraRtConfig.Rt.RENDER_TIER.value(),
                SpectraRtConfig.Rt.RENDER_TIER.defaultValue(),
                tier -> switch (tier) {
                    case VANILLA_RASTER -> "Vanilla";
                    case SOFTWARE_RT -> "Software RT";
                    case HYBRID_RT -> "Hardware RT";
                    case FULL_PATH_TRACING -> "Path Tracing";
                },
                tier -> SpectraRtConfig.Rt.RENDER_TIER.set(tier));

        addSlider("spp", SettingCategory.ENGINE, "Samples Per Pixel (SPP)",
                "Number of Monte Carlo path tracing rays traced per pixel per frame.",
                FpsImpact.HIGH, "~80 MB", "Monte Carlo Radiance", "path_tracing_gi", "spp samples pixel quality",
                1, 8, 1, SpectraRtConfig.Rt.Composite.SPP.get(), SpectraRtConfig.Rt.Composite.SPP.defaultValue(),
                v -> (int) (double) v + " SPP",
                v -> SpectraRtConfig.Rt.Composite.SPP.set((int) (double) v));

        addSlider("max_bounces", SettingCategory.ENGINE, "Max Ray Bounces",
                "Maximum indirect light bounces through diffuse surfaces, water, glass and mirrors.",
                FpsImpact.MODERATE, "~40 MB", "Indirect Radiance", "path_tracing_gi", "max bounces indirect gi reflections",
                2, 8, 1, SpectraRtConfig.Rt.Composite.MAX_BOUNCES.get(), SpectraRtConfig.Rt.Composite.MAX_BOUNCES.defaultValue(),
                v -> (int) (double) v + " Bounces",
                v -> SpectraRtConfig.Rt.Composite.MAX_BOUNCES.set((int) (double) v));

        addSlider("worker_threads", SettingCategory.ENGINE, "BVH Worker Threads",
                "Number of background CPU worker threads for building chunk BVH acceleration structures.",
                FpsImpact.VERY_LOW, "CPU Only", "BVH Builder", "general_engine", "threads worker bvh cpu chunks",
                1, 32, 1, SpectraRtConfig.Rt.WORKER_THREADS.get(), SpectraRtConfig.Rt.WORKER_THREADS.defaultValue(),
                v -> (int) (double) v + " Threads",
                v -> SpectraRtConfig.Rt.WORKER_THREADS.set((int) (double) v));

        addSlider("gui_opacity", SettingCategory.ENGINE, "GUI Translucency Opacity",
                "Adjust menu transparency (20% - 100%) so you can view the live 3D Minecraft world in real-time.",
                FpsImpact.VERY_LOW, "0 MB", "Alpha Blending", "general_engine", "gui opacity transparency translucency glass background",
                0.20, 1.00, 0.05, SpectraRtConfig.Rt.Ui.GUI_OPACITY.get(), SpectraRtConfig.Rt.Ui.GUI_OPACITY.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Ui.GUI_OPACITY.set((float) (double) v));

        addToggle("blurry_background", SettingCategory.ENGINE, "Acrylic Frosted UI Blur",
                "Applies an acrylic Gaussian blur behind in-game menus, chat, and inventory screens.",
                FpsImpact.VERY_LOW, "< 10 MB", "Post-Process", "general_engine", "blur ui acrylic background glass",
                SpectraRtConfig.Rt.Ui.BLURRY_BACKGROUND.value(), SpectraRtConfig.Rt.Ui.BLURRY_BACKGROUND.defaultValue(),
                val -> SpectraRtConfig.Rt.Ui.BLURRY_BACKGROUND.set(val));

        addToggle("omm_enabled", SettingCategory.ENGINE, "Opacity Micro-Maps (OMM)",
                "Hardware accelerated micro-triangles for leaves and foliage using VK_EXT_opacity_micromap (RTX 40/50).",
                FpsImpact.LOW, "~60 MB", "Hardware Micro-Meshes", "omm_foliage", "omm opacity micromaps foliage leaves rtx",
                SpectraRtConfig.Rt.Omm.ENABLED.value(), SpectraRtConfig.Rt.Omm.ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.Omm.ENABLED.set(val));

        addSlider("omm_subdivision", SettingCategory.ENGINE, "OMM Subdivision Level",
                "Subdivision depth for opacity micro-grids per foliage triangle (1 = 4 micro-tris, 2 = 16 micro-tris).",
                FpsImpact.VERY_LOW, "0 MB", "OMM Micro-Grid", "omm_foliage", "omm subdivision level foliage micro triangles",
                0, 4, 1, SpectraRtConfig.Rt.Omm.SUBDIVISION.get(), SpectraRtConfig.Rt.Omm.SUBDIVISION.defaultValue(),
                v -> "Level " + (int) (double) v,
                v -> SpectraRtConfig.Rt.Omm.SUBDIVISION.set((int) (double) v));

        addToggle("hybrid_shadows", SettingCategory.ENGINE, "Hybrid RT Contact Shadows",
                "Traces physically correct, crisp contact shadow rays towards the sun and light sources.",
                FpsImpact.LOW, "~30 MB", "Shadow Raygen", "hybrid_rt", "shadows sun contact hybrid rt",
                SpectraRtConfig.Rt.HybridRt.RT_SHADOWS.value(), SpectraRtConfig.Rt.HybridRt.RT_SHADOWS.defaultValue(),
                val -> SpectraRtConfig.Rt.HybridRt.RT_SHADOWS.set(val));

        addToggle("hybrid_reflections", SettingCategory.ENGINE, "Hybrid RT Specular Reflections",
                "Traces real-time reflection rays on water, glass panes, ice, and smooth metallic surfaces.",
                FpsImpact.MODERATE, "~50 MB", "Specular Raygen", "hybrid_rt", "reflections water glass specular hybrid rt",
                SpectraRtConfig.Rt.HybridRt.RT_REFLECTIONS.value(), SpectraRtConfig.Rt.HybridRt.RT_REFLECTIONS.defaultValue(),
                val -> SpectraRtConfig.Rt.HybridRt.RT_REFLECTIONS.set(val));

        addToggle("hybrid_ao", SettingCategory.ENGINE, "Hybrid RT Contact AO",
                "Applies fast ray-traced ambient contact shadows in crevices and corners in Hybrid RT mode.",
                FpsImpact.LOW, "~20 MB", "RTAO Raygen", "hybrid_rt", "ao ambient occlusion hybrid contact",
                SpectraRtConfig.Rt.HybridRt.RT_AO.value(), SpectraRtConfig.Rt.HybridRt.RT_AO.defaultValue(),
                val -> SpectraRtConfig.Rt.HybridRt.RT_AO.set(val));

        addToggle("hybrid_refractions", SettingCategory.ENGINE, "Hybrid RT Water Refractions",
                "Enables physical ray-traced water surface refractions and underwater caustics in Hybrid RT mode.",
                FpsImpact.LOW, "~30 MB", "Snell Refraction", "water_caustics", "refraction water caustics hybrid rt",
                SpectraRtConfig.Rt.HybridRt.REFRACTIONS.value(), SpectraRtConfig.Rt.HybridRt.REFRACTIONS.defaultValue(),
                val -> SpectraRtConfig.Rt.HybridRt.REFRACTIONS.set(val));

        // ── 2. LIGHTING & GI ──────────────────────────────────────────────
        addEnumRadio("gi_resolution", SettingCategory.LIGHTING, "Indirect GI Resolution",
                "Scales ray count and fidelity for Global Illumination. Half traces 75% fewer rays reconstructed via DLSS-RR; Quarter provides maximum FPS boost.",
                FpsImpact.HIGH, "Saves ~150 MB", "Raygen Resolution Scaler", "path_tracing_gi", "gi resolution scaler half quarter full performance fps",
                List.of(SpectraRtConfig.ScaleResolution.values()),
                SpectraRtConfig.Rt.Gi.RESOLUTION.value(),
                SpectraRtConfig.Rt.Gi.RESOLUTION.defaultValue(),
                res -> res.label,
                res -> SpectraRtConfig.Rt.Gi.RESOLUTION.set(res));

        addEnumRadio("reflection_resolution", SettingCategory.LIGHTING, "Reflections Resolution",
                "Resolution scaling for ray-traced water, mirror, and specular reflections.",
                FpsImpact.MODERATE, "Saves ~80 MB", "Reflection Scaler", "path_tracing_gi", "reflections resolution scaler half quarter full",
                List.of(SpectraRtConfig.ScaleResolution.values()),
                SpectraRtConfig.Rt.Reflections.RESOLUTION.value(),
                SpectraRtConfig.Rt.Reflections.RESOLUTION.defaultValue(),
                res -> res.label,
                res -> SpectraRtConfig.Rt.Reflections.RESOLUTION.set(res));

        addEnumStepper("shadow_resolution", SettingCategory.LIGHTING, "Shadow Resolution",
                "Resolution of shadow evaluation (512, 1024, 2048, 4096, 8192). 512 boosts FPS; 8K produces razor-sharp shadows.",
                FpsImpact.MODERATE, "30-200 MB", "Shadow Buffer Size", "path_tracing_gi", "shadow resolution 512 1024 2048 4096 8192 8k",
                List.of(SpectraRtConfig.TextureResolution.values()),
                SpectraRtConfig.Rt.HybridRt.SHADOW_RESOLUTION.value(),
                SpectraRtConfig.Rt.HybridRt.SHADOW_RESOLUTION.defaultValue(),
                res -> res.label,
                res -> SpectraRtConfig.Rt.HybridRt.SHADOW_RESOLUTION.set(res));

        addEnumStepper("gi_method", SettingCategory.LIGHTING, "GI Method",
                "Select Global Illumination pipeline: ReSTIR Hardware Path Tracing, VOGI (Voxel Octree GI), SSGI, or Voxel GI.",
                FpsImpact.HIGH, "~280 MB", "ReSTIR Path Tracing", "path_tracing_gi", "gi global illumination restir vogi ssgi voxel light",
                List.of(SpectraRtConfig.GiMethod.RESTIR_HARDWARE, SpectraRtConfig.GiMethod.VOGI, SpectraRtConfig.GiMethod.SSGI, SpectraRtConfig.GiMethod.VOXEL_GI, SpectraRtConfig.GiMethod.LIGHT_PROBES, SpectraRtConfig.GiMethod.OFF),
                SpectraRtConfig.Rt.Gi.METHOD.value(),
                SpectraRtConfig.Rt.Gi.METHOD.defaultValue(),
                method -> switch (method) {
                    case RESTIR_HARDWARE -> "ReSTIR GI (Path Tracing)";
                    case VOGI -> "VOGI (Voxel Octree GI)";
                    case SSGI -> "SSGI (Screen-Space)";
                    case VOXEL_GI -> "Voxel GI (3D Clipmap)";
                    case LIGHT_PROBES -> "Light Probes";
                    case OFF -> "Off (Direct Only)";
                },
                method -> SpectraRtConfig.Rt.Gi.METHOD.set(method));

        addEnumStepper("ao_method", SettingCategory.LIGHTING, "Ambient Occlusion (AO)",
                "Select contact shadow algorithm: Vanilla AO, SSAO, HQ SSAO, GTAO, SSRT, RTAO, or Hybrid.",
                FpsImpact.LOW, "~20 MB", "Contact Occlusion", "path_tracing_gi", "ao ambient occlusion vanilla ssao hq ssao gtao ssrt rtao hybrid",
                List.of(SpectraRtConfig.AoMethod.VANILLA_AO, SpectraRtConfig.AoMethod.SSAO, SpectraRtConfig.AoMethod.HQ_SSAO, SpectraRtConfig.AoMethod.GTAO, SpectraRtConfig.AoMethod.SSRT, SpectraRtConfig.AoMethod.RTAO, SpectraRtConfig.AoMethod.HYBRID, SpectraRtConfig.AoMethod.MATERIAL_ONLY, SpectraRtConfig.AoMethod.OFF),
                SpectraRtConfig.Rt.Ao.METHOD.value(),
                SpectraRtConfig.Rt.Ao.METHOD.defaultValue(),
                ao -> switch (ao) {
                    case VANILLA_AO -> "Vanilla AO";
                    case SSAO -> "SSAO (Screen-Space)";
                    case HQ_SSAO -> "HQ SSAO";
                    case GTAO -> "GTAO (Ground Truth)";
                    case SSRT -> "SSRT (Ray-Traced)";
                    case RTAO -> "RTAO (Hardware Contact)";
                    case GTAO_SSAO -> "GTAO / SSAO";
                    case VXAO -> "VXAO (Voxel Cone)";
                    case HYBRID -> "Hybrid (RTAO + LabPBR)";
                    case MATERIAL_ONLY -> "Material Only (LabPBR)";
                    case OFF -> "Off";
                },
                ao -> SpectraRtConfig.Rt.Ao.METHOD.set(ao));

        addSlider("ao_radius", SettingCategory.LIGHTING, "AO Radius",
                "Distance in meters over which ambient contact occlusion is calculated.",
                FpsImpact.VERY_LOW, "0 MB", "Occlusion Radius", "path_tracing_gi", "ao radius distance meters",
                0.2, 5.0, 0.1, SpectraRtConfig.Rt.Ao.RADIUS.get(), SpectraRtConfig.Rt.Ao.RADIUS.defaultValue(),
                v -> String.format("%.1f m", v),
                v -> SpectraRtConfig.Rt.Ao.RADIUS.set((float) (double) v));

        addSlider("ris_candidates", SettingCategory.LIGHTING, "RIS Emitter Candidates",
                "Number of candidate block lights (torches, lanterns, lava) tested per pixel with Resampled Importance Sampling.",
                FpsImpact.LOW, "~15 MB", "RIS Candidate Selection", "path_tracing_gi", "ris candidates emitters light torches",
                0, 32, 2, SpectraRtConfig.Rt.Lights.RIS_CANDIDATES.get(), SpectraRtConfig.Rt.Lights.RIS_CANDIDATES.defaultValue(),
                v -> (int) (double) v + " Candidates",
                v -> SpectraRtConfig.Rt.Lights.RIS_CANDIDATES.set((int) (double) v));

        addSlider("ris_debug_mode", SettingCategory.LIGHTING, "RIS Emitter Debug Visualizer",
                "Inspects real-time hardware RIS reservoir stages in isolation: 0:Off, 1:Le (Radiance), 2:Proposal PDF, 3:P-Hat, 4:W (Reservoir Weight), 5:Unshadowed Contrib, 6:Shadow Visibility, 7:Final Shaded, 8:Diagnostics Status, 9:RIS Total (frameRisContrib/spp), 10:No-RIS Base, 11:Call Diagnostics, 12:Total Heatmap (0..5cd), 13:Primary Contrib, 14:Secondary Contrib, 15:Max Contrib Heatmap, 16:Average Contrib, 17:Positive Count Heatmap.",
                FpsImpact.VERY_LOW, "0 MB", "RIS Visualizer", "diagnostics", "ris debug reservoir candidates emitter",
                0, 17, 1, SpectraRtConfig.Rt.Lights.DEBUG_MODE.get(), SpectraRtConfig.Rt.Lights.DEBUG_MODE.defaultValue(),
                v -> switch ((int) (double) v) {
                    case 0 -> "0: Off (Normal)";
                    case 1 -> "1: Le (Emitter Radiance)";
                    case 2 -> "2: Proposal PDF";
                    case 3 -> "3: P-Hat (Luminance)";
                    case 4 -> "4: W (Reservoir Weight)";
                    case 5 -> "5: Unshadowed Contrib";
                    case 6 -> "6: Shadow Visibility";
                    case 7 -> "7: Final Shaded Radiance";
                    case 8 -> "8: Diagnostics Status";
                    case 9 -> "9: RIS Total (frameRisContrib/spp)";
                    case 10 -> "10: No RIS Base (at outImage)";
                    case 11 -> "11: RIS Call Diagnostics";
                    case 12 -> "12: RIS Total Heatmap (0..5 cd)";
                    case 13 -> "13: RIS Primary Contrib";
                    case 14 -> "14: RIS Secondary Contrib";
                    case 15 -> "15: RIS Max Contrib (0..5 cd)";
                    case 16 -> "16: RIS Average Contrib";
                    case 17 -> "17: RIS Positive Count Heatmap";
                    default -> "Mode " + (int) (double) v;
                },
                v -> SpectraRtConfig.Rt.Lights.DEBUG_MODE.set((int) (double) v));

        addToggle("dynamic_handheld_lights", SettingCategory.LIGHTING, "Dynamic Handheld Lights",
                "Held torches, lanterns, glowstone, and light items illuminate the world in real time.",
                FpsImpact.VERY_LOW, "0 MB", "Dynamic Handheld Emitter", "path_tracing_gi", "dynamic handheld lights held torches lanterns",
                SpectraRtConfig.Rt.Gi.DYNAMIC_HANDHELD_LIGHTS.value(), SpectraRtConfig.Rt.Gi.DYNAMIC_HANDHELD_LIGHTS.defaultValue(),
                val -> SpectraRtConfig.Rt.Gi.DYNAMIC_HANDHELD_LIGHTS.set(val));

        addToggle("colored_emissive_lights", SettingCategory.LIGHTING, "Colored Emissive Lights",
                "Emissive blocks and items cast true colored lighting matching their RGB texture hue.",
                FpsImpact.LOW, "~20 MB", "Emissive Photons", "path_tracing_gi", "colored emissive lights textures glow",
                SpectraRtConfig.Rt.Gi.COLORED_EMISSIVE_LIGHTS.value(), SpectraRtConfig.Rt.Gi.COLORED_EMISSIVE_LIGHTS.defaultValue(),
                val -> SpectraRtConfig.Rt.Gi.COLORED_EMISSIVE_LIGHTS.set(val));

        addToggle("colored_lights", SettingCategory.LIGHTING, "Colored Dynamic Lights",
                "Enables chromatic light emission from Redstone, Lapis, Amethyst, and Soul Fire.",
                FpsImpact.LOW, "~40 MB", "RIS Emitters", "path_tracing_gi", "colored lights redstone lapis amethyst soul",
                SpectraRtConfig.Rt.Gi.COLORED_LIGHTS_ENABLED.value(), SpectraRtConfig.Rt.Gi.COLORED_LIGHTS_ENABLED.defaultValue(),
                val -> {
                    SpectraRtConfig.Rt.Gi.COLORED_LIGHTS_ENABLED.set(val);
                    if (Minecraft.getInstance().levelRenderer != null) {
                        dev.comfyfluffy.spectrart.rt.terrain.RtTerrain.requestFullClear();
                    }
                });

        addToggle("multi_bounce_colored", SettingCategory.LIGHTING, "Multi-Bounce Colored Photons",
                "True chromatic photon propagation (e.g. Redstone + Lapis = Purple bounce on walls).",
                FpsImpact.VERY_LOW, "0 MB", "Path Tracing", "path_tracing_gi", "colored bounce photon rgb mixing",
                SpectraRtConfig.Rt.Gi.MULTI_BOUNCE_COLORED.value(), SpectraRtConfig.Rt.Gi.MULTI_BOUNCE_COLORED.defaultValue(),
                val -> SpectraRtConfig.Rt.Gi.MULTI_BOUNCE_COLORED.set(val));

        addToggle("stained_glass_transmission", SettingCategory.LIGHTING, "Colored Stained Glass Transmission",
                "Physically casts colored shadow rays through stained glass and stained glass panes.",
                FpsImpact.LOW, "~20 MB", "Chromatic Shadow Ray", "path_tracing_gi", "stained glass transmission colored shadow",
                SpectraRtConfig.Rt.Gi.STAINED_GLASS_TRANSMISSION.value(), SpectraRtConfig.Rt.Gi.STAINED_GLASS_TRANSMISSION.defaultValue(),
                val -> SpectraRtConfig.Rt.Gi.STAINED_GLASS_TRANSMISSION.set(val));

        addSlider("stained_glass_intensity", SettingCategory.LIGHTING, "Stained Glass Light Intensity",
                "Brightness of colored light filtering through stained glass.",
                FpsImpact.VERY_LOW, "0 MB", "Transmission Scale", "path_tracing_gi", "stained glass intensity light brightness",
                0.0, 3.0, 0.1, SpectraRtConfig.Rt.Gi.STAINED_GLASS_INTENSITY.get(), SpectraRtConfig.Rt.Gi.STAINED_GLASS_INTENSITY.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Gi.STAINED_GLASS_INTENSITY.set((float) (double) v));

        addToggle("sss_foliage", SettingCategory.LIGHTING, "Subsurface Scattering (Foliage)",
                "Simulates translucent sunlight backlighting through leaves, grass, and plants.",
                FpsImpact.LOW, "~20 MB", "Translucent BSSRDF", "omm_foliage", "sss foliage subsurface scattering leaves grass",
                SpectraRtConfig.Rt.Gi.SSS_ENABLED.value(), SpectraRtConfig.Rt.Gi.SSS_ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.Gi.SSS_ENABLED.set(val));

        addSlider("foliage_translucency", SettingCategory.LIGHTING, "Foliage Translucency",
                "Forward light transmission factor through leaves and vegetation.",
                FpsImpact.VERY_LOW, "0 MB", "Transmission", "omm_foliage", "foliage translucency leaves",
                0.0, 1.0, 0.05, SpectraRtConfig.Rt.Gi.FOLIAGE_TRANSLUCENCY.get(), SpectraRtConfig.Rt.Gi.FOLIAGE_TRANSLUCENCY.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Gi.FOLIAGE_TRANSLUCENCY.set((float) (double) v));

        addToggle("nrc_enabled", SettingCategory.LIGHTING, "Neural Radiance Cache (NRC)",
                "Real-time neural network inference predicting high-order indirect radiance.",
                FpsImpact.LOW, "~50 MB", "Neural Radiance Tensor", "path_tracing_gi", "nrc neural radiance cache ai gi",
                SpectraRtConfig.Rt.Gi.NRC_ENABLED.value(), SpectraRtConfig.Rt.Gi.NRC_ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.Gi.NRC_ENABLED.set(val));

        // ── 3. WATER & OCEANS ─────────────────────────────────────────────
        addToggle("water_waves", SettingCategory.WATER, "Animated Water Waves",
                "Dynamic Gerstner wave spectrum with physical surface normal displacement.",
                FpsImpact.LOW, "~25 MB", "Gerstner Waves", "water_caustics", "water waves animated gerstner",
                SpectraRtConfig.Rt.Water.WAVES_ENABLED.value(), SpectraRtConfig.Rt.Water.WAVES_ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.Water.WAVES_ENABLED.set(val));

        addSlider("wave_height", SettingCategory.WATER, "Wave Amplitude",
                "Vertical displacement height of water surface waves.",
                FpsImpact.VERY_LOW, "0 MB", "Vertex Displacement", "water_caustics", "wave height amplitude water",
                0.1, 3.0, 0.1, SpectraRtConfig.Rt.Water.WAVE_HEIGHT.get(), SpectraRtConfig.Rt.Water.WAVE_HEIGHT.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Water.WAVE_HEIGHT.set((float) (double) v));

        addSlider("wave_speed", SettingCategory.WATER, "Wave Speed",
                "Speed of water surface wave motion.",
                FpsImpact.VERY_LOW, "0 MB", "Wave Dynamics", "water_caustics", "wave speed animation water",
                0.1, 3.0, 0.1, SpectraRtConfig.Rt.Water.WAVE_SPEED.get(), SpectraRtConfig.Rt.Water.WAVE_SPEED.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Water.WAVE_SPEED.set((float) (double) v));

        addSlider("water_clarity", SettingCategory.WATER, "Water Clarity",
                "Controls physical Beer-Lambert light penetration depth and underwater visibility.",
                FpsImpact.VERY_LOW, "0 MB", "Beer-Lambert Absorption", "water_caustics", "water clarity transparency underwater",
                0.1, 1.0, 0.05, SpectraRtConfig.Rt.Water.CLARITY.get(), SpectraRtConfig.Rt.Water.CLARITY.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Water.CLARITY.set((float) (double) v));

        addToggle("water_caustics", SettingCategory.WATER, "Underwater Caustics",
                "Dynamic Voronoi caustic light network projected onto the seabed and coral.",
                FpsImpact.LOW, "~30 MB", "Voronoi Caustics", "water_caustics", "water caustics underwater voronoi light",
                SpectraRtConfig.Rt.Water.CAUSTICS_ENABLED.value(), SpectraRtConfig.Rt.Water.CAUSTICS_ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.Water.CAUSTICS_ENABLED.set(val));

        addSlider("caustics_brightness", SettingCategory.WATER, "Caustics Brightness",
                "Intensity and luminance of underwater sunlight caustics.",
                FpsImpact.VERY_LOW, "0 MB", "Luminance Scale", "water_caustics", "caustics brightness intensity water",
                0.1, 3.0, 0.1, SpectraRtConfig.Rt.Water.CAUSTICS_BRIGHTNESS.get(), SpectraRtConfig.Rt.Water.CAUSTICS_BRIGHTNESS.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Water.CAUSTICS_BRIGHTNESS.set((float) (double) v));

        addToggle("underwater_light_shafts", SettingCategory.WATER, "Underwater Caustic Light Shafts",
                "Dedicated volumetric light shafts and sunbeams penetrating through the ocean surface.",
                FpsImpact.MODERATE, "~35 MB", "Underwater Caustic Raymarch", "water_caustics", "underwater light shafts caustic sunbeams rays",
                SpectraRtConfig.Rt.Water.UNDERWATER_LIGHT_SHAFTS.value(), SpectraRtConfig.Rt.Water.UNDERWATER_LIGHT_SHAFTS.defaultValue(),
                val -> SpectraRtConfig.Rt.Water.UNDERWATER_LIGHT_SHAFTS.set(val));

        addSlider("underwater_shafts_intensity", SettingCategory.WATER, "Underwater Shafts Intensity",
                "Luminance and brightness of underwater caustic god rays.",
                FpsImpact.VERY_LOW, "0 MB", "Caustic Luminance", "water_caustics", "underwater light shafts intensity caustic brightness",
                0.1, 3.0, 0.1, SpectraRtConfig.Rt.Water.UNDERWATER_SHAFTS_INTENSITY.get(), SpectraRtConfig.Rt.Water.UNDERWATER_SHAFTS_INTENSITY.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Water.UNDERWATER_SHAFTS_INTENSITY.set((float) (double) v));

        addToggle("water_refraction", SettingCategory.WATER, "Water Surface Refraction",
                "Physically-based Snell's law ray refraction through the water surface (IOR = 1.333).",
                FpsImpact.MODERATE, "~40 MB", "Snell's Law Refraction", "water_caustics", "water refraction snell ior",
                SpectraRtConfig.Rt.Water.REFRACTION_ENABLED.value(), SpectraRtConfig.Rt.Water.REFRACTION_ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.Water.REFRACTION_ENABLED.set(val));

        addSlider("underwater_fog", SettingCategory.WATER, "Underwater Fog Density",
                "Extinction coefficient for underwater turbidity and deep ocean fog.",
                FpsImpact.VERY_LOW, "0 MB", "Water Fog Extinction", "water_caustics", "underwater fog density turbidity ocean",
                0.0, 0.5, 0.02, SpectraRtConfig.Rt.Water.UNDERWATER_FOG_DENSITY.get(), SpectraRtConfig.Rt.Water.UNDERWATER_FOG_DENSITY.defaultValue(),
                v -> String.format("%.2f", v),
                v -> SpectraRtConfig.Rt.Water.UNDERWATER_FOG_DENSITY.set((float) (double) v));

        addSlider("caustic_intensity", SettingCategory.WATER, "Caustic Sharpness & Intensity",
                "Overall contrast and peak brilliance of the focused underwater caustic filaments.",
                FpsImpact.VERY_LOW, "0 MB", "Caustic Contrast", "water_caustics", "caustic intensity sharpness contrast",
                0.0, 3.0, 0.1, SpectraRtConfig.Rt.Water.CAUSTIC_INTENSITY.get(), SpectraRtConfig.Rt.Water.CAUSTIC_INTENSITY.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Water.CAUSTIC_INTENSITY.set((float) (double) v));

        addSlider("large_scale_freq", SettingCategory.WATER, "Large Wave Frequency",
                "Spatial frequency of deep ocean swell bands modulating the caustic network.",
                FpsImpact.VERY_LOW, "0 MB", "Swell Harmonics", "water_caustics", "large scale frequency wave swell caustic",
                0.05, 1.0, 0.05, SpectraRtConfig.Rt.Water.LARGE_SCALE_FREQ.get(), SpectraRtConfig.Rt.Water.LARGE_SCALE_FREQ.defaultValue(),
                v -> String.format("%.2fx", v),
                v -> SpectraRtConfig.Rt.Water.LARGE_SCALE_FREQ.set((float) (double) v));

        addSlider("medium_scale_freq", SettingCategory.WATER, "Medium Wave Frequency",
                "Spatial frequency of primary Gerstner wave crests and caustic ribbons.",
                FpsImpact.VERY_LOW, "0 MB", "Gerstner Ribbons", "water_caustics", "medium scale frequency wave caustic ribbon",
                0.2, 3.0, 0.1, SpectraRtConfig.Rt.Water.MEDIUM_SCALE_FREQ.get(), SpectraRtConfig.Rt.Water.MEDIUM_SCALE_FREQ.defaultValue(),
                v -> String.format("%.2fx", v),
                v -> SpectraRtConfig.Rt.Water.MEDIUM_SCALE_FREQ.set((float) (double) v));

        addSlider("small_scale_freq", SettingCategory.WATER, "Small Ripple Frequency",
                "Spatial frequency of fine capillary ripple networks and diamond cusp highlights.",
                FpsImpact.VERY_LOW, "0 MB", "Capillary Grid", "water_caustics", "small scale frequency ripple capillary caustic",
                0.5, 6.0, 0.25, SpectraRtConfig.Rt.Water.SMALL_SCALE_FREQ.get(), SpectraRtConfig.Rt.Water.SMALL_SCALE_FREQ.defaultValue(),
                v -> String.format("%.2fx", v),
                v -> SpectraRtConfig.Rt.Water.SMALL_SCALE_FREQ.set((float) (double) v));

        addSlider("wave_influence", SettingCategory.WATER, "Wave Normal Influence",
                "Strength of surface wave slope curvature coupling into caustic displacement.",
                FpsImpact.VERY_LOW, "0 MB", "Curvature Coupling", "water_caustics", "wave influence normal coupling slope caustic",
                0.0, 3.0, 0.1, SpectraRtConfig.Rt.Water.WAVE_INFLUENCE.get(), SpectraRtConfig.Rt.Water.WAVE_INFLUENCE.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Water.WAVE_INFLUENCE.set((float) (double) v));

        addSlider("distortion_strength", SettingCategory.WATER, "Caustic Domain Distortion",
                "Non-linear chromatic domain warping simulating organic turbulent water flow.",
                FpsImpact.VERY_LOW, "0 MB", "Domain Warping", "water_caustics", "distortion strength warping turbulent flow caustic",
                0.0, 2.0, 0.05, SpectraRtConfig.Rt.Water.DISTORTION_STRENGTH.get(), SpectraRtConfig.Rt.Water.DISTORTION_STRENGTH.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Water.DISTORTION_STRENGTH.set((float) (double) v));

        addSlider("depth_attenuation", SettingCategory.WATER, "Depth Attenuation",
                "Rate at which caustic intensity dissolves and diffuses into deep water.",
                FpsImpact.VERY_LOW, "0 MB", "Beer-Lambert Decay", "water_caustics", "depth attenuation decay caustic water",
                0.001, 0.1, 0.005, SpectraRtConfig.Rt.Water.DEPTH_ATTENUATION.get(), SpectraRtConfig.Rt.Water.DEPTH_ATTENUATION.defaultValue(),
                v -> String.format("%.3f", v),
                v -> SpectraRtConfig.Rt.Water.DEPTH_ATTENUATION.set((float) (double) v));

        addSlider("concentration_sharpness", SettingCategory.WATER, "Focal Sharpness",
                "Curvature concentration power focusing caustics into crisp sunlight filaments.",
                FpsImpact.VERY_LOW, "0 MB", "Flux Convergence", "water_caustics", "concentration sharpness focus filaments caustic",
                1.0, 6.0, 0.5, SpectraRtConfig.Rt.Water.CONCENTRATION_SHARPNESS.get(), SpectraRtConfig.Rt.Water.CONCENTRATION_SHARPNESS.defaultValue(),
                v -> String.format("%.1fx", v),
                v -> SpectraRtConfig.Rt.Water.CONCENTRATION_SHARPNESS.set((float) (double) v));

        addSlider("brightness_threshold", SettingCategory.WATER, "Brightness Threshold",
                "Minimum light angle gate before caustics fade out at dusk and dawn.",
                FpsImpact.VERY_LOW, "0 MB", "Elevation Gate", "water_caustics", "brightness threshold elevation gate caustic",
                0.0, 1.0, 0.05, SpectraRtConfig.Rt.Water.BRIGHTNESS_THRESHOLD.get(), SpectraRtConfig.Rt.Water.BRIGHTNESS_THRESHOLD.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Water.BRIGHTNESS_THRESHOLD.set((float) (double) v));

        // ── 4. ATMOSPHERE & CLOUDS ────────────────────────────────────────
        addToggle("clouds_enabled", SettingCategory.ATMOSPHERE, "Volumetric 3D Clouds",
                "Master switch for raymarched 3D volumetric clouds with dynamic solar scattering.",
                FpsImpact.MODERATE, "~120 MB", "Raymarched Volumetrics", "clouds", "volumetric clouds 3d sky cumulus",
                SpectraRtConfig.Rt.Clouds.ENABLED.value(), SpectraRtConfig.Rt.Clouds.ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.Clouds.ENABLED.set(val));

        addEnumRadio("cloud_style", SettingCategory.ATMOSPHERE, "Cloud Style",
                "Realistic: Organic multi-layer clouds (Cumulus, Altocumulus, Congestus, Cirrus, Noctilucent) with mist. Blocky: SEUS PTGI-style volumetric clouds in stepped block formations with silver rims.",
                FpsImpact.MODERATE, "~120 MB", "Cloud Geometry", "clouds", "cloud style realistic blocky seus formations",
                List.of(SpectraRtConfig.CloudStyle.REALISTIC, SpectraRtConfig.CloudStyle.BLOCKY),
                SpectraRtConfig.Rt.Clouds.STYLE.value(),
                SpectraRtConfig.Rt.Clouds.STYLE.defaultValue(),
                style -> switch (style) {
                    case REALISTIC -> "Realistic Multi-Layer";
                    case BLOCKY -> "SEUS PTGI Blocky";
                },
                style -> SpectraRtConfig.Rt.Clouds.STYLE.set(style));

        addSlider("cloud_quality", SettingCategory.ATMOSPHERE, "Cloud Raymarch Quality",
                "Raymarch step fidelity (0 = Performance, 1 = Balanced, 2 = High Ultra).",
                FpsImpact.MODERATE, "~60 MB", "Volumetric Steps", "clouds", "cloud quality raymarch steps",
                0, 2, 1, SpectraRtConfig.Rt.Clouds.QUALITY.get(), SpectraRtConfig.Rt.Clouds.QUALITY.defaultValue(),
                v -> switch ((int) (double) v) {
                    case 0 -> "Low (Fast)";
                    case 1 -> "Medium";
                    default -> "High (Ultra)";
                },
                v -> SpectraRtConfig.Rt.Clouds.QUALITY.set((int) (double) v));

        addEnumStepper("cloud_resolution", SettingCategory.ATMOSPHERE, "Volumetric Cloud Resolution",
                "Resolution scaling for 3D volumetric clouds and cloud shadows (512 to 8K). Lower values yield huge FPS gains; 4K/8K yields ultra fine cloud shadow detail.",
                FpsImpact.HIGH, "40-350 MB", "Volumetric Buffer", "clouds", "cloud resolution volumetric 512 1024 2048 4096 8192 8k",
                List.of(SpectraRtConfig.TextureResolution.values()),
                SpectraRtConfig.Rt.Clouds.RESOLUTION.value(),
                SpectraRtConfig.Rt.Clouds.RESOLUTION.defaultValue(),
                res -> res.label,
                res -> SpectraRtConfig.Rt.Clouds.RESOLUTION.set(res));

        addToggle("cloud_mist_enabled", SettingCategory.ATMOSPHERE, "Atmospheric Mountain Mist & Valley Fog",
                "Universal volumetric drifting mist and low-altitude fog rolling through valleys and peaks across all cloud styles.",
                FpsImpact.LOW, "~10 MB", "Volumetric Fog", "clouds", "cloud mist mountain fog valley vapor",
                SpectraRtConfig.Rt.Clouds.MIST_ENABLED.value(), SpectraRtConfig.Rt.Clouds.MIST_ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.Clouds.MIST_ENABLED.set(val));

        addSlider("cloud_mist_intensity", SettingCategory.ATMOSPHERE, "Mist & Valley Fog Density",
                "Global density and opacity of atmospheric mountain mist and valley vapor.",
                FpsImpact.VERY_LOW, "0 MB", "Fog Volume", "clouds", "mist intensity mountain fog density vapor",
                0.0, 3.0, 0.1, SpectraRtConfig.Rt.Clouds.MIST_INTENSITY.get(), SpectraRtConfig.Rt.Clouds.MIST_INTENSITY.defaultValue(),
                v -> String.format("%.1fx", v),
                v -> SpectraRtConfig.Rt.Clouds.MIST_INTENSITY.set((float) (double) v));


        addSlider("cloud_coverage", SettingCategory.ATMOSPHERE, "Cloud Coverage",
                "Percentage of the sky covered by cloud density formations.",
                FpsImpact.VERY_LOW, "0 MB", "Coverage Factor", "clouds", "cloud coverage sky percentage",
                0.0, 1.0, 0.02, SpectraRtConfig.Rt.Clouds.COVERAGE.get(), SpectraRtConfig.Rt.Clouds.COVERAGE.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Clouds.COVERAGE.set((float) (double) v));

        addSlider("cloud_density", SettingCategory.ATMOSPHERE, "Cloud Density",
                "Optical extinction thickness and opacity of the 3D cloud volume.",
                FpsImpact.VERY_LOW, "0 MB", "Extinction Optical Depth", "clouds", "cloud density optical thickness",
                0.1, 3.0, 0.1, SpectraRtConfig.Rt.Clouds.DENSITY.get(), SpectraRtConfig.Rt.Clouds.DENSITY.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Clouds.DENSITY.set((float) (double) v));

        addSlider("cloud_height", SettingCategory.ATMOSPHERE, "Cloud Base Altitude",
                "World Y-level where the cloud base layer begins.",
                FpsImpact.VERY_LOW, "0 MB", "Altitude", "clouds", "cloud height altitude base y level",
                64, 512, 16, SpectraRtConfig.Rt.Clouds.HEIGHT.get(), SpectraRtConfig.Rt.Clouds.HEIGHT.defaultValue(),
                v -> "Y = " + (int) (double) v,
                v -> SpectraRtConfig.Rt.Clouds.HEIGHT.set((int) (double) v));

        addSlider("cloud_thickness", SettingCategory.ATMOSPHERE, "Cloud Layer Thickness",
                "Vertical depth of the cloud volume in blocks.",
                FpsImpact.VERY_LOW, "0 MB", "Volume Depth", "clouds", "cloud thickness depth blocks",
                16, 384, 16, SpectraRtConfig.Rt.Clouds.THICKNESS.get(), SpectraRtConfig.Rt.Clouds.THICKNESS.defaultValue(),
                v -> (int) (double) v + " blocks",
                v -> SpectraRtConfig.Rt.Clouds.THICKNESS.set((int) (double) v));

        addSlider("cloud_fluffiness", SettingCategory.ATMOSPHERE, "Cloud Fluffiness",
                "Micro-puff organic turbulence detail on cloud boundaries.",
                FpsImpact.VERY_LOW, "0 MB", "Noise Turbulence", "clouds", "cloud fluffiness turbulence noise puff",
                0.0, 6.0, 0.1, SpectraRtConfig.Rt.Clouds.FLUFFINESS.get(), SpectraRtConfig.Rt.Clouds.FLUFFINESS.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Clouds.FLUFFINESS.set((float) (double) v));

        addToggle("sunset_coloring", SettingCategory.ATMOSPHERE, "Sunset / Sunrise Cloud Scattering",
                "Golden and crimson multi-scattering sunlight on cloud bottoms at sunset.",
                FpsImpact.VERY_LOW, "0 MB", "Solar Scatter", "clouds", "sunset sunrise cloud coloring golden hour",
                SpectraRtConfig.Rt.Clouds.SUNSET_COLORING.value(), SpectraRtConfig.Rt.Clouds.SUNSET_COLORING.defaultValue(),
                val -> SpectraRtConfig.Rt.Clouds.SUNSET_COLORING.set(val));

        addToggle("storm_darkening", SettingCategory.ATMOSPHERE, "Storm Cloud Darkening",
                "Automatically darkens cloud density and lighting during rainfall and thunderstorms.",
                FpsImpact.VERY_LOW, "0 MB", "Weather Darkening", "clouds", "storm darkening rain thunder weather",
                SpectraRtConfig.Rt.Clouds.STORM_DARKENING.value(), SpectraRtConfig.Rt.Clouds.STORM_DARKENING.defaultValue(),
                val -> SpectraRtConfig.Rt.Clouds.STORM_DARKENING.set(val));

        addToggle("terrain_shadows", SettingCategory.ATMOSPHERE, "Cloud Terrain Shadows",
                "Projects realistic volumetric cloud shadows moving across the ground terrain.",
                FpsImpact.LOW, "~25 MB", "Cloud Shadow Map", "clouds", "cloud terrain shadows ground sun",
                SpectraRtConfig.Rt.Clouds.TERRAIN_SHADOWS.value(), SpectraRtConfig.Rt.Clouds.TERRAIN_SHADOWS.defaultValue(),
                val -> SpectraRtConfig.Rt.Clouds.TERRAIN_SHADOWS.set(val));

        // ── Blocky Clouds (3D Block Formations) Fine Tuning ──────────────
        addSlider("blocky_voxel_size", SettingCategory.ATMOSPHERE, "Block Formation Grid Size",
                "Grid size of individual 3D cubic cloud blocks in meters/blocks (8 = fine voxels, 16 = standard Minecraft, 32+ = massive blocks).",
                FpsImpact.VERY_LOW, "0 MB", "Voxel Grid", "clouds", "blocky voxel size grid blocks minecraft",
                6, 64, 2, SpectraRtConfig.Rt.Clouds.BLOCKY_VOXEL_SIZE.get(), SpectraRtConfig.Rt.Clouds.BLOCKY_VOXEL_SIZE.defaultValue(),
                v -> (int) (double) v + " m (blocks)",
                v -> SpectraRtConfig.Rt.Clouds.BLOCKY_VOXEL_SIZE.set((float) (double) v));

        addSlider("blocky_powder", SettingCategory.ATMOSPHERE, "Block Edge Powder Sugar",
                "Beer-Powell multi-scattering powder effect softening and illuminating the cubic block contours.",
                FpsImpact.VERY_LOW, "0 MB", "Powder Sugar", "clouds", "blocky powder sugar effect edge scattering",
                0.0, 3.0, 0.1, SpectraRtConfig.Rt.Clouds.BLOCKY_POWDER.get(), SpectraRtConfig.Rt.Clouds.BLOCKY_POWDER.defaultValue(),
                v -> String.format("%.1fx", v),
                v -> SpectraRtConfig.Rt.Clouds.BLOCKY_POWDER.set((float) (double) v));

        addSlider("blocky_edge_softness", SettingCategory.ATMOSPHERE, "Block Formation Edge Softness",
                "Softness and puffiness transition along the borders of cubic blocks in the formation (lower = sharper blocks, higher = softer vapor puffs).",
                FpsImpact.VERY_LOW, "0 MB", "Vapor Edge", "clouds", "blocky edge softness puffiness bevel",
                0.01, 0.35, 0.02, SpectraRtConfig.Rt.Clouds.BLOCKY_EDGE_SOFTNESS.get(), SpectraRtConfig.Rt.Clouds.BLOCKY_EDGE_SOFTNESS.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Clouds.BLOCKY_EDGE_SOFTNESS.set((float) (double) v));

        addSlider("rayleigh_strength", SettingCategory.ATMOSPHERE, "Rayleigh Atmosphere Scattering",
                "Molecular blue-sky Rayleigh scattering strength.",
                FpsImpact.VERY_LOW, "0 MB", "Atmosphere Model", "atmosphere", "rayleigh scattering blue sky atmosphere",
                0.0, 3.0, 0.1, SpectraRtConfig.Rt.Atmosphere.RAYLEIGH_STRENGTH.get(), SpectraRtConfig.Rt.Atmosphere.RAYLEIGH_STRENGTH.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Atmosphere.RAYLEIGH_STRENGTH.set((float) (double) v));

        addSlider("mie_strength", SettingCategory.ATMOSPHERE, "Mie Haze Scattering",
                "Aerosol forward Mie scattering around the solar disc.",
                FpsImpact.VERY_LOW, "0 MB", "Atmosphere Model", "atmosphere", "mie scattering haze sun halo",
                0.0, 3.0, 0.1, SpectraRtConfig.Rt.Atmosphere.MIE_STRENGTH.get(), SpectraRtConfig.Rt.Atmosphere.MIE_STRENGTH.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Atmosphere.MIE_STRENGTH.set((float) (double) v));

        addToggle("aurora_enabled", SettingCategory.ATMOSPHERE, "Aurora Borealis (Northern Lights)",
                "Renders dynamic, waving green and magenta polar geomagnetic auroras across cold biomes.",
                FpsImpact.LOW, "~20 MB", "Raymarched Ribbons", "atmosphere", "aurora borealis northern lights polarlicht",
                SpectraRtConfig.Rt.Atmosphere.AURORA_ENABLED.value(), SpectraRtConfig.Rt.Atmosphere.AURORA_ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.Atmosphere.AURORA_ENABLED.set(val));

        addSlider("aurora_intensity", SettingCategory.ATMOSPHERE, "Aurora Intensity",
                "Brightness and opacity of the dynamic polar Aurora Borealis curtains.",
                FpsImpact.VERY_LOW, "0 MB", "Geomagnetic Luminance", "atmosphere", "aurora intensity brightness curtains",
                0.1, 3.0, 0.1, SpectraRtConfig.Rt.Atmosphere.AURORA_INTENSITY.get(), SpectraRtConfig.Rt.Atmosphere.AURORA_INTENSITY.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Atmosphere.AURORA_INTENSITY.set((float) (double) v));

        addSlider("aurora_speed", SettingCategory.ATMOSPHERE, "Aurora Animation Speed",
                "Speed of the waving and undulating geomagnetic curtains in cold biomes.",
                FpsImpact.VERY_LOW, "0 MB", "Animation Speed", "atmosphere", "aurora speed animation waving geomagnetic",
                0.1, 3.0, 0.1, SpectraRtConfig.Rt.Atmosphere.AURORA_SPEED.get(), SpectraRtConfig.Rt.Atmosphere.AURORA_SPEED.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Atmosphere.AURORA_SPEED.set((float) (double) v));

        addToggle("stars_enabled", SettingCategory.ATMOSPHERE, "Procedural Star System",
                "Realistic multi-spectral twinkling stars and constellations.",
                FpsImpact.VERY_LOW, "0 MB", "Star Field", "atmosphere", "stars star system constellations astronomy celestial",
                SpectraRtConfig.Rt.Atmosphere.STARS_ENABLED.value(), SpectraRtConfig.Rt.Atmosphere.STARS_ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.Atmosphere.STARS_ENABLED.set(val));

        addSlider("star_density", SettingCategory.ATMOSPHERE, "Star System Density",
                "Density and number of celestial stars visible in the night sky.",
                FpsImpact.VERY_LOW, "0 MB", "Star Density", "atmosphere", "star density celestial night sky stars",
                0.1, 3.0, 0.1, SpectraRtConfig.Rt.Atmosphere.STAR_DENSITY.get(), SpectraRtConfig.Rt.Atmosphere.STAR_DENSITY.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Atmosphere.STAR_DENSITY.set((float) (double) v));

        addSlider("star_brightness", SettingCategory.ATMOSPHERE, "Star Brightness & Twinkle",
                "Luminance and atmospheric twinkle of celestial stars.",
                FpsImpact.VERY_LOW, "0 MB", "Star Luminance", "atmosphere", "star brightness twinkle celestial",
                0.0, 3.0, 0.1, SpectraRtConfig.Rt.Atmosphere.STAR_BRIGHTNESS.get(), SpectraRtConfig.Rt.Atmosphere.STAR_BRIGHTNESS.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Atmosphere.STAR_BRIGHTNESS.set((float) (double) v));

        addToggle("milky_way_enabled", SettingCategory.ATMOSPHERE, "Galaxy / Milky Way Cosmic Dust Band",
                "Renders galactic core dust lanes across the celestial sphere.",
                FpsImpact.VERY_LOW, "~10 MB", "Cosmic Dust Band", "atmosphere", "milky way galaxy cosmic dust interstellar",
                SpectraRtConfig.Rt.Atmosphere.MILKY_WAY_ENABLED.value(), SpectraRtConfig.Rt.Atmosphere.MILKY_WAY_ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.Atmosphere.MILKY_WAY_ENABLED.set(val));

        addSlider("galaxy_intensity", SettingCategory.ATMOSPHERE, "Milky Way Brightness",
                "Luminance of the galactic core and interstellar dust lanes.",
                FpsImpact.VERY_LOW, "0 MB", "Galactic Luminance", "atmosphere", "galaxy intensity milky way brightness",
                0.0, 3.0, 0.1, SpectraRtConfig.Rt.Atmosphere.GALAXY_INTENSITY.get(), SpectraRtConfig.Rt.Atmosphere.GALAXY_INTENSITY.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Atmosphere.GALAXY_INTENSITY.set((float) (double) v));

        addToggle("rainbow_enabled", SettingCategory.ATMOSPHERE, "Post-Rain Rainbows",
                "Simulates optical water droplet rainbow arcs opposite the sun after rain.",
                FpsImpact.VERY_LOW, "0 MB", "Droplet Refraction Arc", "atmosphere", "rainbow optical post rain weather sun arc",
                SpectraRtConfig.Rt.Atmosphere.RAINBOW_ENABLED.value(), SpectraRtConfig.Rt.Atmosphere.RAINBOW_ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.Atmosphere.RAINBOW_ENABLED.set(val));

        addSlider("rainbow_intensity", SettingCategory.ATMOSPHERE, "Rainbow Color Intensity",
                "Vibrance and opacity of post-rain atmospheric rainbows.",
                FpsImpact.VERY_LOW, "0 MB", "Arc Vibrance", "atmosphere", "rainbow intensity color vibrance",
                0.0, 2.0, 0.1, SpectraRtConfig.Rt.Atmosphere.RAINBOW_INTENSITY.get(), SpectraRtConfig.Rt.Atmosphere.RAINBOW_INTENSITY.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Atmosphere.RAINBOW_INTENSITY.set((float) (double) v));

        addToggle("sun_limb_darkening", SettingCategory.ATMOSPHERE, "Sun Limb Darkening & Corona",
                "Simulates physical solar photosphere limb darkening with glowing corona.",
                FpsImpact.VERY_LOW, "0 MB", "Solar Photosphere", "atmosphere", "sun solar limb darkening corona",
                SpectraRtConfig.Rt.Atmosphere.SUN_LIMB_DARKENING.value(), SpectraRtConfig.Rt.Atmosphere.SUN_LIMB_DARKENING.defaultValue(),
                val -> SpectraRtConfig.Rt.Atmosphere.SUN_LIMB_DARKENING.set(val));

        addToggle("moon_phase_3d", SettingCategory.ATMOSPHERE, "3D Phase-Lit Moon & Maria",
                "Renders physically shaded spherical lunar topography with volcanic basalt maria seas and impact craters.",
                FpsImpact.VERY_LOW, "~10 MB", "Sphere Topography", "atmosphere", "moon phase 3d maria craters celestial",
                SpectraRtConfig.Rt.Atmosphere.MOON_PHASE_3D.value(), SpectraRtConfig.Rt.Atmosphere.MOON_PHASE_3D.defaultValue(),
                val -> SpectraRtConfig.Rt.Atmosphere.MOON_PHASE_3D.set(val));

        addToggle("nebula_enabled", SettingCategory.ATMOSPHERE, "Deep-Space Nebula",
                "Renders procedural deep-space interstellar nebulae with H-alpha and oxygen-III emission lines at night.",
                FpsImpact.VERY_LOW, "~15 MB", "Procedural Nebula", "atmosphere", "nebula space interstellar cosmic stars",
                SpectraRtConfig.Rt.Atmosphere.NEBULA_ENABLED.value(), SpectraRtConfig.Rt.Atmosphere.NEBULA_ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.Atmosphere.NEBULA_ENABLED.set(val));

        addSlider("nebula_intensity", SettingCategory.ATMOSPHERE, "Nebula Brightness",
                "Luminance scaling and color brightness of the night-sky nebulae.",
                FpsImpact.VERY_LOW, "0 MB", "Interstellar Luminance", "atmosphere", "nebula brightness intensity space stars",
                0.1, 3.0, 0.1, SpectraRtConfig.Rt.Atmosphere.NEBULA_INTENSITY.get(), SpectraRtConfig.Rt.Atmosphere.NEBULA_INTENSITY.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Atmosphere.NEBULA_INTENSITY.set((float) (double) v));

        // ── 5. FOG & GOD RAYS ─────────────────────────────────────────────
        addToggle("fog_enabled", SettingCategory.FOG, "Atmospheric Height Fog",
                "Exponential height fog that provides soft atmospheric distance perspective.",
                FpsImpact.LOW, "~15 MB", "Volumetric Height Fog", "god_rays", "fog atmospheric height haze distance",
                SpectraRtConfig.Rt.Fog.ENABLED.value(), SpectraRtConfig.Rt.Fog.ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.Fog.ENABLED.set(val));

        addSlider("fog_density", SettingCategory.FOG, "Fog Density",
                "Atmospheric extinction coefficient per block. Lower values keep close-range terrain crystal-clear.",
                FpsImpact.VERY_LOW, "0 MB", "Extinction Coefficient", "god_rays", "fog density extinction thickness",
                0.0001, 0.005, 0.0001, SpectraRtConfig.Rt.Fog.DENSITY.get(), SpectraRtConfig.Rt.Fog.DENSITY.defaultValue(),
                v -> String.format("%.4f", v),
                v -> SpectraRtConfig.Rt.Fog.DENSITY.set((float) (double) v));

        addSlider("fog_height_falloff", SettingCategory.FOG, "Fog Height Falloff",
                "Rate at which atmospheric fog thins as altitude increases.",
                FpsImpact.VERY_LOW, "0 MB", "Height Gradient", "god_rays", "fog height falloff altitude gradient",
                0.0, 0.1, 0.005, SpectraRtConfig.Rt.Fog.HEIGHT_FALLOFF.get(), SpectraRtConfig.Rt.Fog.HEIGHT_FALLOFF.defaultValue(),
                v -> String.format("%.3f", v),
                v -> SpectraRtConfig.Rt.Fog.HEIGHT_FALLOFF.set((float) (double) v));

        addSlider("fog_base_height", SettingCategory.FOG, "Fog Base Y-Level",
                "Base altitude Y where maximum fog density is centered.",
                FpsImpact.VERY_LOW, "0 MB", "Base Altitude", "god_rays", "fog base height y level altitude",
                -64, 320, 16, SpectraRtConfig.Rt.Fog.BASE_HEIGHT.get(), SpectraRtConfig.Rt.Fog.BASE_HEIGHT.defaultValue(),
                v -> "Y = " + (int) (double) v,
                v -> SpectraRtConfig.Rt.Fog.BASE_HEIGHT.set((int) (double) v));

        addToggle("atmospheric_god_rays_enabled", SettingCategory.FOG, "Atmospheric Sun God Rays",
                "Dedicated volumetric sunbeams streaming through leaves, peaks, and atmospheric haze.",
                FpsImpact.MODERATE, "~35 MB", "Crepuscular Raymarch", "god_rays", "atmospheric god rays sunbeams crepuscular haze",
                SpectraRtConfig.Rt.Fog.ATMOSPHERIC_GOD_RAYS_ENABLED.value(), SpectraRtConfig.Rt.Fog.ATMOSPHERIC_GOD_RAYS_ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.Fog.ATMOSPHERIC_GOD_RAYS_ENABLED.set(val));

        addSlider("atmospheric_god_rays_intensity", SettingCategory.FOG, "Atmospheric God Rays Intensity",
                "Brightness of sunbeam shafts in atmospheric haze.",
                FpsImpact.VERY_LOW, "0 MB", "Sunbeam Luminance", "god_rays", "atmospheric god rays intensity brightness shafts",
                0.0, 3.0, 0.1, SpectraRtConfig.Rt.Fog.ATMOSPHERIC_GOD_RAYS_INTENSITY.get(), SpectraRtConfig.Rt.Fog.ATMOSPHERIC_GOD_RAYS_INTENSITY.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Fog.ATMOSPHERIC_GOD_RAYS_INTENSITY.set((float) (double) v));

        addToggle("god_rays_enabled", SettingCategory.FOG, "Volumetric God Rays (Post)",
                "Sharp volumetric sunbeams streaming through gaps in trees and buildings.",
                FpsImpact.MODERATE, "~40 MB", "Crepuscular Raymarch", "god_rays", "god rays volumetric sunbeams crepuscular",
                SpectraRtConfig.Rt.PostProcess.GOD_RAYS_ENABLED.value(), SpectraRtConfig.Rt.PostProcess.GOD_RAYS_ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.PostProcess.GOD_RAYS_ENABLED.set(val));

        addSlider("god_rays_intensity", SettingCategory.FOG, "God Rays Intensity",
                "Brightness and luminance of volumetric light shafts.",
                FpsImpact.VERY_LOW, "0 MB", "Luminance Scale", "god_rays", "god rays intensity brightness shafts",
                0.1, 3.0, 0.1, SpectraRtConfig.Rt.PostProcess.GOD_RAYS_INTENSITY.get(), SpectraRtConfig.Rt.PostProcess.GOD_RAYS_INTENSITY.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.PostProcess.GOD_RAYS_INTENSITY.set((float) (double) v));

        addToggle("waving_plants", SettingCategory.FOG, "Waving Foliage & Crops",
                "Dynamic wind simulation that causes grass, crops, and flowers to wave realistically.",
                FpsImpact.VERY_LOW, "0 MB", "Vertex Wave Shader", "omm_foliage", "wind waving foliage plants grass crops",
                SpectraRtConfig.Rt.Weather.WAVING_PLANTS_ENABLED.value(), SpectraRtConfig.Rt.Weather.WAVING_PLANTS_ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.Weather.WAVING_PLANTS_ENABLED.set(val));

        addToggle("waving_leaves", SettingCategory.FOG, "Waving Tree Leaves",
                "Simulates realistic wind swaying on tree leaf canopies.",
                FpsImpact.VERY_LOW, "0 MB", "Vertex Wave Shader", "omm_foliage", "wind waving leaves trees foliage",
                SpectraRtConfig.Rt.Weather.WAVING_LEAVES.value(), SpectraRtConfig.Rt.Weather.WAVING_LEAVES.defaultValue(),
                val -> SpectraRtConfig.Rt.Weather.WAVING_LEAVES.set(val));

        addSlider("wind_speed", SettingCategory.FOG, "Wind Simulation Speed",
                "Speed of the dynamic environmental wind on foliage and clouds.",
                FpsImpact.VERY_LOW, "0 MB", "Wind Simulation", "omm_foliage", "wind speed simulation weather",
                0.1, 3.0, 0.1, SpectraRtConfig.Rt.Weather.WIND_SPEED.get(), SpectraRtConfig.Rt.Weather.WIND_SPEED.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Weather.WIND_SPEED.set((float) (double) v));

        addToggle("camera_droplets", SettingCategory.FOG, "Screen Rain Droplets",
                "Refractive water droplets running down the screen during rainfall.",
                FpsImpact.VERY_LOW, "~10 MB", "Screen-Space Droplets", "god_rays", "rain droplets screen camera weather",
                SpectraRtConfig.Rt.Weather.CAMERA_DROPLETS_ENABLED.value(), SpectraRtConfig.Rt.Weather.CAMERA_DROPLETS_ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.Weather.CAMERA_DROPLETS_ENABLED.set(val));

        addSlider("droplets_intensity", SettingCategory.FOG, "Rain Droplet Intensity",
                "Density and visibility of screen rain droplets.",
                FpsImpact.VERY_LOW, "0 MB", "Droplet Density", "god_rays", "rain droplets intensity screen density",
                0.0, 2.0, 0.1, SpectraRtConfig.Rt.Weather.DROPLETS_INTENSITY.get(), SpectraRtConfig.Rt.Weather.DROPLETS_INTENSITY.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Weather.DROPLETS_INTENSITY.set((float) (double) v));

        addEnumRadio("puddle_mode", SettingCategory.FOG, "Rain Puddles Mode",
                "Dynamic Puddles accumulates localized puddles in terrain cavities; Full Wetness covers all exposed blocks.",
                FpsImpact.LOW, "~20 MB", "Wetness Accumulation", "god_rays", "puddles wetness rain puddle mode",
                List.of(SpectraRtConfig.PuddleMode.PUDDLES, SpectraRtConfig.PuddleMode.FULL_WETNESS, SpectraRtConfig.PuddleMode.OFF),
                SpectraRtConfig.Rt.Weather.PUDDLE_MODE.value(),
                SpectraRtConfig.Rt.Weather.PUDDLE_MODE.defaultValue(),
                mode -> switch (mode) {
                    case PUDDLES -> "Dynamic Puddles";
                    case FULL_WETNESS -> "Full Wetness";
                    case OFF -> "Off";
                },
                mode -> {
                    SpectraRtConfig.Rt.Weather.PUDDLE_MODE.set(mode);
                    SpectraRtConfig.Rt.Weather.PUDDLES_ENABLED.set(mode != SpectraRtConfig.PuddleMode.OFF);
                });

        addSlider("puddle_coverage", SettingCategory.FOG, "Puddle Coverage",
                "Maximum percentage of ground surfaces covered by rain puddles.",
                FpsImpact.VERY_LOW, "0 MB", "Coverage Factor", "god_rays", "puddle coverage ground rain wetness",
                0.0, 1.0, 0.05, SpectraRtConfig.Rt.Weather.PUDDLE_COVERAGE.get(), SpectraRtConfig.Rt.Weather.PUDDLE_COVERAGE.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Weather.PUDDLE_COVERAGE.set((float) (double) v));

        // ── 6. UPSCALING & FRAME GEN ──────────────────────────────────────
        addEnumStepper("upscaler_mode", SettingCategory.UPSCALING, "Upscaler Mode",
                "NVIDIA DLSS uses Tensor Core Ray Reconstruction (RTX GPUs). TAAU provides high-quality GPU temporal reconstruction.",
                FpsImpact.VERY_LOW, "~100 MB", "AI / Temporal Upscaling", "dlss_upscaling", "dlss upscaling taau fsr super resolution",
                List.of(SpectraRtConfig.UpscalerMode.AUTO, SpectraRtConfig.UpscalerMode.DLSS_SR, SpectraRtConfig.UpscalerMode.TAAU, SpectraRtConfig.UpscalerMode.FSR2, SpectraRtConfig.UpscalerMode.FSR1, SpectraRtConfig.UpscalerMode.OFF),
                SpectraRtConfig.Rt.Upscale.MODE.value(),
                SpectraRtConfig.Rt.Upscale.MODE.defaultValue(),
                mode -> switch (mode) {
                    case AUTO -> "Auto (Best GPU Match)";
                    case DLSS_SR -> "NVIDIA DLSS Super Resolution";
                    case TAAU -> "TAAU (Temporal Anti-Aliasing)";
                    case FSR2 -> "AMD FSR 2";
                    case FSR1 -> "AMD FSR 1 (Spatial)";
                    case OFF -> "Off (Native 1:1)";
                },
                mode -> {
                    SpectraRtConfig.Rt.Upscale.MODE.set(mode);
                    if (mode == SpectraRtConfig.UpscalerMode.DLSS_SR || mode == SpectraRtConfig.UpscalerMode.AUTO) {
                        SpectraRtConfig.Rt.DlssRr.MODE.set(SpectraRtConfig.Upscaler.DLSS);
                    } else {
                        SpectraRtConfig.Rt.DlssRr.MODE.set(SpectraRtConfig.Upscaler.OFF);
                    }
                });

        addEnumRadio("upscale_quality", SettingCategory.UPSCALING, "Upscaler Quality Scale",
                "Sets internal render resolution factor relative to display resolution.",
                FpsImpact.VERY_LOW, "0 MB", "Resolution Scale", "dlss_upscaling", "quality scale resolution native performance dlss",
                List.of(0, 1, 2, 3, 4),
                SpectraRtConfig.Rt.Upscale.QUALITY.get(),
                SpectraRtConfig.Rt.Upscale.QUALITY.defaultValue(),
                idx -> switch (idx) {
                    case 0 -> "Native / DLAA (1.0x)";
                    case 1 -> "Quality (1.5x)";
                    case 2 -> "Balanced (1.7x)";
                    case 3 -> "Performance (2.0x)";
                    case 4 -> "Ultra Performance (3.0x)";
                    default -> "Quality " + idx;
                },
                idx -> {
                    SpectraRtConfig.Rt.Upscale.QUALITY.set(idx);
                    SpectraRtConfig.Rt.DlssRr.QUALITY.set(SpectraRtConfig.Rt.Upscale.toNgxQuality(idx));
                });

        addToggle("sharpen_enabled", SettingCategory.UPSCALING, "Sharpening (AMD CAS / RCAS)",
                "Applies Contrast-Adaptive Sharpening to eliminate temporal blur.",
                FpsImpact.VERY_LOW, "0 MB", "CAS Sharpening", "dlss_upscaling", "sharpening cas rcas amd filter",
                SpectraRtConfig.Rt.Upscale.SHARPEN.value(), SpectraRtConfig.Rt.Upscale.SHARPEN.defaultValue(),
                val -> SpectraRtConfig.Rt.Upscale.SHARPEN.set(val));

        addSlider("sharpness_intensity", SettingCategory.UPSCALING, "Sharpness",
                "Intensity of the Contrast-Adaptive Sharpening filter.",
                FpsImpact.VERY_LOW, "0 MB", "CAS Strength", "dlss_upscaling", "sharpness intensity cas",
                0.0, 1.0, 0.05, SpectraRtConfig.Rt.Upscale.SHARPNESS.get(), SpectraRtConfig.Rt.Upscale.SHARPNESS.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Upscale.SHARPNESS.set((float) (double) v));

        addEnumRadio("frame_gen_mode", SettingCategory.UPSCALING, "Frame Generation",
                "NVIDIA DLSS Frame Generation inserts AI optical flow frames into the Vulkan swapchain (RTX 40/50).",
                FpsImpact.VERY_LOW, "~150 MB", "Optical Flow AI", "dlss_upscaling", "frame generation dlssg fsr3 fg reflex",
                List.of(SpectraRtConfig.FrameGenerator.OFF, SpectraRtConfig.FrameGenerator.NVIDIA_DLSSG, SpectraRtConfig.FrameGenerator.AMD_FSR3),
                SpectraRtConfig.Rt.Fg.MODE.value(),
                SpectraRtConfig.Rt.Fg.MODE.defaultValue(),
                fg -> switch (fg) {
                    case OFF -> "Off";
                    case NVIDIA_DLSSG -> "NVIDIA DLSS Frame Gen";
                    case AMD_FSR3 -> "AMD FSR 3";
                },
                fg -> {
                    if (SpectraRtConfig.Rt.Fg.MODE.value() != fg) {
                        SpectraRtConfig.Rt.Fg.MODE.set(fg);
                        SpectraRtConfig.Rt.Fg.ENABLED.set(fg != SpectraRtConfig.FrameGenerator.OFF);
                        try {
                            Minecraft.getInstance().invalidateSurfaceConfiguration();
                        } catch (Throwable ignored) {
                        }
                    }
                });

        addSlider("multi_frame_count", SettingCategory.UPSCALING, "Multi-Frame Count",
                "Number of AI-generated frames inserted between each rendered frame (1 = 2x FPS, up to 5 = 6x FPS).",
                FpsImpact.VERY_LOW, "~50 MB", "AI Multi-Frame", "dlss_upscaling", "multi frame count fps multiplier",
                1, 5, 1, SpectraRtConfig.Rt.Fg.MULTI_FRAME_COUNT.get(), SpectraRtConfig.Rt.Fg.MULTI_FRAME_COUNT.defaultValue(),
                v -> (int) (double) v + "x (" + ((int) (double) v + 1) + "x FPS)",
                v -> {
                    int count = (int) (double) v;
                    if (SpectraRtConfig.Rt.Fg.MULTI_FRAME_COUNT.value() != count) {
                        SpectraRtConfig.Rt.Fg.MULTI_FRAME_COUNT.set(count);
                        try {
                            Minecraft.getInstance().invalidateSurfaceConfiguration();
                        } catch (Throwable ignored) {
                        }
                    }
                });

        // ── 7. MATERIALS & PBR ────────────────────────────────────────────
        addEnumRadio("pbr_mode", SettingCategory.PBR, "PBR Mode",
                "Integrated PBR automatically adds physical reflections and metallic surfaces. Resource Pack loads LabPBR textures.",
                FpsImpact.LOW, "~80 MB", "Material Evaluation", "pbr_materials", "pbr mode integrated resource pack labpbr",
                List.of(SpectraRtConfig.PbrMode.INTEGRATED_AUTO, SpectraRtConfig.PbrMode.RESOURCE_PACK, SpectraRtConfig.PbrMode.DISABLED),
                SpectraRtConfig.Rt.Pbr.MODE.value(),
                SpectraRtConfig.Rt.Pbr.MODE.defaultValue(),
                pbr -> switch (pbr) {
                    case INTEGRATED_AUTO -> "Integrated PBR (Auto)";
                    case RESOURCE_PACK -> "Resource Pack (LabPBR)";
                    case DISABLED -> "Off (Flat Diffuse)";
                },
                pbr -> SpectraRtConfig.Rt.Pbr.MODE.set(pbr));

        addEnumRadio("pbr_format", SettingCategory.PBR, "PBR Texture Format",
                "Texture encoding format for external PBR resource packs (LabPBR 1.3 or OldPBR / SEUS).",
                FpsImpact.VERY_LOW, "0 MB", "PBR Texture Encoder", "pbr_materials", "pbr format texture labpbr seus oldpbr",
                List.of(SpectraRtConfig.PbrFormat.AUTO_DETECT, SpectraRtConfig.PbrFormat.LAB_PBR_1_3, SpectraRtConfig.PbrFormat.OLD_PBR_SEUS),
                SpectraRtConfig.Rt.Pbr.FORMAT.value(),
                SpectraRtConfig.Rt.Pbr.FORMAT.defaultValue(),
                fmt -> switch (fmt) {
                    case AUTO_DETECT -> "Auto";
                    case LAB_PBR_1_3 -> "LabPBR 1.3";
                    case OLD_PBR_SEUS -> "OldPBR / SEUS";
                },
                fmt -> SpectraRtConfig.Rt.Pbr.FORMAT.set(fmt));

        addEnumRadio("reflection_mode", SettingCategory.PBR, "Reflections Mode",
                "World-Space RT provides true 360° raytraced reflections; SSR provides screen-space reflections; Hybrid combines both.",
                FpsImpact.MODERATE, "~50 MB", "Ray Traced Reflections", "pbr_materials", "reflections mode wsr ssr world space ray tracing",
                List.of(SpectraRtConfig.ReflectionMode.WORLD_SPACE_RT, SpectraRtConfig.ReflectionMode.SCREEN_SPACE, SpectraRtConfig.ReflectionMode.HYBRID_RT_SSR, SpectraRtConfig.ReflectionMode.OFF),
                SpectraRtConfig.Rt.Reflections.MODE.value(),
                SpectraRtConfig.Rt.Reflections.MODE.defaultValue(),
                mode -> switch (mode) {
                    case WORLD_SPACE_RT -> "World-Space RT (WSR)";
                    case SCREEN_SPACE -> "Screen-Space (SSR)";
                    case HYBRID_RT_SSR -> "Hybrid (WSR + SSR)";
                    case OFF -> "Off";
                },
                mode -> {
                    SpectraRtConfig.Rt.Reflections.MODE.set(mode);
                    SpectraRtConfig.Rt.Reflections.WSR_ENABLED.set(mode == SpectraRtConfig.ReflectionMode.WORLD_SPACE_RT || mode == SpectraRtConfig.ReflectionMode.HYBRID_RT_SSR);
                    SpectraRtConfig.Rt.Reflections.SSR_ENABLED.set(mode == SpectraRtConfig.ReflectionMode.SCREEN_SPACE || mode == SpectraRtConfig.ReflectionMode.HYBRID_RT_SSR);
                });

        addSlider("roughness_scale", SettingCategory.PBR, "Roughness Scale",
                "Global scale multiplier for surface micro-roughness. Lower values make reflections sharper and more glossy.",
                FpsImpact.VERY_LOW, "0 MB", "Micro-Roughness", "pbr_materials", "roughness scale glossy sharp reflections",
                0.0, 2.0, 0.05, SpectraRtConfig.Rt.Pbr.ROUGHNESS_SCALE.get(), SpectraRtConfig.Rt.Pbr.ROUGHNESS_SCALE.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Pbr.ROUGHNESS_SCALE.set((float) (double) v));

        addSlider("specular_strength", SettingCategory.PBR, "Specular & Reflection Strength",
                "Strength of specular reflections on non-metallic surfaces.",
                FpsImpact.VERY_LOW, "0 MB", "Specular Reflectance", "pbr_materials", "specular strength reflection shine",
                0.0, 2.0, 0.05, SpectraRtConfig.Rt.Pbr.SPECULAR_STRENGTH.get(), SpectraRtConfig.Rt.Pbr.SPECULAR_STRENGTH.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Pbr.SPECULAR_STRENGTH.set((float) (double) v));

        addSlider("metallic_boost", SettingCategory.PBR, "Metallic Reflection Boost",
                "Fresnel reflectance multiplier for metallic materials (Iron, Gold, Copper, Netherite).",
                FpsImpact.VERY_LOW, "0 MB", "Metallic Fresnel", "pbr_materials", "metallic boost iron gold copper netherite",
                0.5, 2.0, 0.05, SpectraRtConfig.Rt.Pbr.METALLIC_BOOST.get(), SpectraRtConfig.Rt.Pbr.METALLIC_BOOST.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Pbr.METALLIC_BOOST.set((float) (double) v));

        addSlider("normal_intensity", SettingCategory.PBR, "Normal Map Bump Intensity",
                "Depth intensity of surface normal map bumps and grooves.",
                FpsImpact.VERY_LOW, "0 MB", "Normal Mapping", "pbr_materials", "normal intensity bump grooves relief pbr",
                0.0, 2.0, 0.05, SpectraRtConfig.Rt.Pbr.NORMAL_MAP_INTENSITY.get(), SpectraRtConfig.Rt.Pbr.NORMAL_MAP_INTENSITY.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Pbr.NORMAL_MAP_INTENSITY.set((float) (double) v));

        addToggle("integrated_normals", SettingCategory.PBR, "Integrated Normal Relief (Sobel)",
                "Generates automatic 3D surface relief on vanilla textures without needing resource packs.",
                FpsImpact.LOW, "~30 MB", "Sobel Relief", "pbr_materials", "sobel normal relief bump vanilla",
                SpectraRtConfig.Rt.Pbr.INTEGRATED_NORMALS.value(), SpectraRtConfig.Rt.Pbr.INTEGRATED_NORMALS.defaultValue(),
                val -> SpectraRtConfig.Rt.Pbr.INTEGRATED_NORMALS.set(val));

        addToggle("pom_enabled", SettingCategory.PBR, "Parallax Occlusion Mapping (POM)",
                "Simulates 3D geometric depth and parallax displacement in textured surfaces.",
                FpsImpact.MODERATE, "~40 MB", "Raymarched POM Depth", "pbr_materials", "pom parallax occlusion mapping displacement depth",
                SpectraRtConfig.Rt.Pbr.POM_ENABLED.value(), SpectraRtConfig.Rt.Pbr.POM_ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.Pbr.POM_ENABLED.set(val));

        addSlider("pom_depth", SettingCategory.PBR, "POM Depth",
                "Maximum displacement depth of parallax relief.",
                FpsImpact.VERY_LOW, "0 MB", "Displacement Scale", "pbr_materials", "pom depth displacement",
                0.0, 1.0, 0.05, SpectraRtConfig.Rt.Pbr.POM_DEPTH.get(), SpectraRtConfig.Rt.Pbr.POM_DEPTH.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Pbr.POM_DEPTH.set((float) (double) v));

        addSlider("pom_quality", SettingCategory.PBR, "POM Quality (Ray Steps)",
                "Number of raymarching steps for Parallax Occlusion Mapping relief.",
                FpsImpact.LOW, "0 MB", "POM Raymarch Steps", "pbr_materials", "pom quality steps raymarching relief",
                8, 128, 8, SpectraRtConfig.Rt.Pbr.POM_QUALITY.get(), SpectraRtConfig.Rt.Pbr.POM_QUALITY.defaultValue(),
                v -> (int) (double) v + " Steps",
                v -> SpectraRtConfig.Rt.Pbr.POM_QUALITY.set((int) (double) v));

        addSlider("emission_strength", SettingCategory.PBR, "Emissive Light Multiplier",
                "Multiplier for emissive texture brightness on glowing blocks and minerals.",
                FpsImpact.VERY_LOW, "0 MB", "Emissive Radiance", "pbr_materials", "emission strength emissive glow multiplier",
                0.0, 5.0, 0.1, SpectraRtConfig.Rt.Pbr.EMISSION_STRENGTH.get(), SpectraRtConfig.Rt.Pbr.EMISSION_STRENGTH.defaultValue(),
                v -> String.format("%.1fx", v),
                v -> SpectraRtConfig.Rt.Pbr.EMISSION_STRENGTH.set((float) (double) v));

        addToggle("pbr_sss", SettingCategory.PBR, "Subsurface Scattering (SSS)",
                "Simulates translucent light scattering through jade, marble, leaves, and organic blocks.",
                FpsImpact.LOW, "~20 MB", "BSSRDF Material", "pbr_materials", "sss subsurface scattering materials jade marble",
                SpectraRtConfig.Rt.Pbr.SSS_ENABLED.value(), SpectraRtConfig.Rt.Pbr.SSS_ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.Pbr.SSS_ENABLED.set(val));

        addSlider("pbr_sss_strength", SettingCategory.PBR, "SSS Scattering Strength",
                "Subsurface scattering depth and radiance transmission.",
                FpsImpact.VERY_LOW, "0 MB", "BSSRDF Transmission", "pbr_materials", "sss strength subsurface scattering jade marble",
                0.0, 3.0, 0.1, SpectraRtConfig.Rt.Pbr.SSS_STRENGTH.get(), SpectraRtConfig.Rt.Pbr.SSS_STRENGTH.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.Pbr.SSS_STRENGTH.set((float) (double) v));

        addSlider("max_material_resolution", SettingCategory.PBR, "Max Material Resolution",
                "Clamps maximum PBR normal/specular texture resolution. 256 is recommended for 8GB GPUs to prevent severe VRAM PCIe thrashing with 512x packs.",
                FpsImpact.HIGH, "Saves ~4 GB VRAM", "Texture Page Packing", "pbr_materials", "max material resolution texture pack 512x vram pbr size",
                128.0, 1024.0, 128.0, (double) SpectraRtConfig.Rt.Pbr.MAX_MATERIAL_RESOLUTION.get(), (double) SpectraRtConfig.Rt.Pbr.MAX_MATERIAL_RESOLUTION.defaultValue(),
                v -> ((int) (double) v) + "px",
                v -> SpectraRtConfig.Rt.Pbr.MAX_MATERIAL_RESOLUTION.set((int) (double) v));

        // ── 8. POST-PROCESSING ────────────────────────────────────────────
        // Exposure & Adaptation Controls
        addToggle("auto_exposure", SettingCategory.POST, "Auto Exposure (Eye Adaptation)",
                "Enables dynamic camera exposure adapting to scene luminance. If disabled, uses Natural General Exposure or Manual Fixed EV below.",
                FpsImpact.VERY_LOW, "0 MB", "Luminance Metering", "post_processing", "auto exposure eye adaptation luminance camera brightness",
                SpectraRtConfig.Rt.Exposure.AUTO_ENABLED.value(), SpectraRtConfig.Rt.Exposure.AUTO_ENABLED.defaultValue(),
                val -> {
                    SpectraRtConfig.Rt.Exposure.AUTO_ENABLED.set(val);
                    if (val) {
                        SpectraRtConfig.Rt.Exposure.MODE.set("auto");
                    } else if ("auto".equalsIgnoreCase(SpectraRtConfig.Rt.Exposure.MODE.get())) {
                        SpectraRtConfig.Rt.Exposure.MODE.set("natural");
                    }
                });

        addEnumRadio("exposure_mode", SettingCategory.POST, "Exposure Profile / Mode",
                "Choose exposure behavior: Auto (dynamic eye adaptation), Natural (balanced general solution: static, no adaptation delay, automatically balances daylight, sunset, caves, and night), or Manual (fixed EV slider).",
                FpsImpact.VERY_LOW, "0 MB", "Exposure Profile", "post_processing", "exposure mode profile auto natural general manual ev fixed adaptation",
                List.of(SpectraRtConfig.ExposureMode.values()),
                SpectraRtConfig.Rt.Exposure.getExposureMode(),
                SpectraRtConfig.ExposureMode.AUTO,
                mode -> switch (mode) {
                    case AUTO -> "Auto (Dynamic)";
                    case NATURAL -> "Natural (General)";
                    case MANUAL -> "Manual (Fixed EV)";
                },
                mode -> SpectraRtConfig.Rt.Exposure.setExposureMode(mode));

        addSlider("exposure_bias", SettingCategory.POST, "Exposure Bias (EV Offset)",
                "Fine-tune scene brightness brighter (+) or darker (-) in EV stops. Works in both Auto and Natural modes.",
                FpsImpact.VERY_LOW, "0 MB", "EV Compensation", "post_processing", "exposure bias ev offset brightness stops compensation",
                -4.0, 4.0, 0.2, SpectraRtConfig.Rt.Exposure.EV_BIAS.get(), SpectraRtConfig.Rt.Exposure.EV_BIAS.defaultValue(),
                v -> String.format(java.util.Locale.ROOT, "%+.1f EV", v),
                v -> SpectraRtConfig.Rt.Exposure.EV_BIAS.set((float) (double) v));

        addSlider("exposure_adapt_speed", SettingCategory.POST, "Exposure Adaptation Speed",
                "How fast Auto Exposure adapts between bright daylight and dark areas. Higher values adapt faster.",
                FpsImpact.VERY_LOW, "0 MB", "Eye Adaptation Rate", "post_processing", "exposure adaptation speed rate temporal transition",
                0.2, 5.0, 0.1, SpectraRtConfig.Rt.Exposure.ADAPT_SPEED.get(), SpectraRtConfig.Rt.Exposure.ADAPT_SPEED.defaultValue(),
                v -> String.format(java.util.Locale.ROOT, "%.1fx", v),
                v -> SpectraRtConfig.Rt.Exposure.ADAPT_SPEED.set((float) (double) v));

        addSlider("manual_ev", SettingCategory.POST, "Fixed Manual Exposure (EV)",
                "Static exposure in EV stops when Manual mode is active. 14.0 = Direct Sun, 12.5 = Daylight, 9.0 = Golden Hour, 4.5 = Caves/Night.",
                FpsImpact.VERY_LOW, "0 MB", "Fixed Exposure Stop", "post_processing", "exposure manual fixed ev stops static",
                2.0, 18.0, 0.5, SpectraRtConfig.Rt.Exposure.MANUAL_EV.get(), SpectraRtConfig.Rt.Exposure.MANUAL_EV.defaultValue(),
                v -> String.format(java.util.Locale.ROOT, "%.1f EV", v),
                v -> SpectraRtConfig.Rt.Exposure.MANUAL_EV.set((float) (double) v));

        addEnumStepper("tonemapper", SettingCategory.POST, "Tonemapper Curve",
                "Select color grading curve: AgX Punchy, AgX Base, ACES 2.0 Full/Lite, Reinhard, Unreal, SEUS, Khronos Neutral, Filmic, or Lottes.",
                FpsImpact.VERY_LOW, "0 MB", "HDR Tonemap LUT", "post_processing", "tonemapper agx aces reinhard filmic color",
                List.of(SpectraRtConfig.Tonemapper.values()),
                SpectraRtConfig.Rt.ColorGrading.TONEMAPPER.value(),
                SpectraRtConfig.Rt.ColorGrading.TONEMAPPER.defaultValue(),
                tm -> switch (tm) {
                    case AGX_PUNCHY -> "AgX Punchy (Cinematic)";
                    case AGX_BASE -> "AgX Base";
                    case ACES_FULL -> "ACES 2.0 Full";
                    case ACES_LITE -> "ACES Lite";
                    case REINHARD -> "Reinhard";
                    case UNREAL_ENGINE -> "Unreal Engine";
                    case SEUS -> "SEUS Standard";
                    case KHRONOS_NEUTRAL -> "Khronos Neutral PBR";
                    case FILMIC_HABLE -> "Filmic Hable";
                    case LOTTES_AMD -> "Lottes (AMD)";
                },
                tm -> SpectraRtConfig.Rt.ColorGrading.TONEMAPPER.set(tm));

        addSlider("color_temperature", SettingCategory.POST, "Color Temperature (White Balance)",
                "Shift white-point temperature from warm sunset glow (3500K) to cool daylight (6500K).",
                FpsImpact.VERY_LOW, "0 MB", "White Point", "post_processing", "temperature white balance kelvin warm cool",
                2000, 12000, 250, SpectraRtConfig.Rt.ColorGrading.COLOR_TEMPERATURE.get(), SpectraRtConfig.Rt.ColorGrading.COLOR_TEMPERATURE.defaultValue(),
                v -> (int) (double) v + " K",
                v -> SpectraRtConfig.Rt.ColorGrading.COLOR_TEMPERATURE.set((float) (double) v));

        addSlider("contrast", SettingCategory.POST, "Image Contrast",
                "Tonal contrast response curve between shadows and specular highlights.",
                FpsImpact.VERY_LOW, "0 MB", "Color Grading", "post_processing", "contrast tonal shadows highlights",
                0.5, 2.0, 0.05, SpectraRtConfig.Rt.ColorGrading.CONTRAST.get(), SpectraRtConfig.Rt.ColorGrading.CONTRAST.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.ColorGrading.CONTRAST.set((float) (double) v));

        addSlider("saturation", SettingCategory.POST, "Color Saturation",
                "Color vibrance and chromatic saturation scale.",
                FpsImpact.VERY_LOW, "0 MB", "Color Grading", "post_processing", "saturation vibrance chroma color",
                0.0, 2.0, 0.05, SpectraRtConfig.Rt.ColorGrading.SATURATION.get(), SpectraRtConfig.Rt.ColorGrading.SATURATION.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.ColorGrading.SATURATION.set((float) (double) v));

        addSlider("brightness", SettingCategory.POST, "Image Brightness",
                "Overall scene exposure luminance multiplier.",
                FpsImpact.VERY_LOW, "0 MB", "Exposure Luminance", "post_processing", "brightness image exposure luminance",
                0.5, 2.0, 0.05, SpectraRtConfig.Rt.ColorGrading.BRIGHTNESS.get(), SpectraRtConfig.Rt.ColorGrading.BRIGHTNESS.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.ColorGrading.BRIGHTNESS.set((float) (double) v));

        addToggle("bloom_enabled", SettingCategory.POST, "HDR Multi-Scale Bloom",
                "Physically-based HDR progressive downsample/upsample bloom pyramid.",
                FpsImpact.LOW, "~25 MB", "Bloom Pyramid", "post_processing", "bloom hdr glow downsample post",
                SpectraRtConfig.Rt.PostProcess.BLOOM_ENABLED.value(), SpectraRtConfig.Rt.PostProcess.BLOOM_ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.PostProcess.BLOOM_ENABLED.set(val));

        addSlider("bloom_intensity", SettingCategory.POST, "Bloom Intensity",
                "Brightness of the bloom glow around emissive objects and the sun.",
                FpsImpact.VERY_LOW, "0 MB", "Glow Multiplier", "post_processing", "bloom intensity brightness glow",
                0.0, 1.0, 0.02, SpectraRtConfig.Rt.PostProcess.BLOOM_INTENSITY.get(), SpectraRtConfig.Rt.PostProcess.BLOOM_INTENSITY.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.PostProcess.BLOOM_INTENSITY.set((float) (double) v));

        addSlider("bloom_threshold", SettingCategory.POST, "Bloom Luminance Threshold",
                "Minimum brightness cutoff before an HDR pixel begins emitting bloom.",
                FpsImpact.VERY_LOW, "0 MB", "HDR Cutoff", "post_processing", "bloom threshold luminance cutoff hdr",
                0.5, 3.0, 0.1, SpectraRtConfig.Rt.PostProcess.BLOOM_THRESHOLD.get(), SpectraRtConfig.Rt.PostProcess.BLOOM_THRESHOLD.defaultValue(),
                v -> String.format("%.1fx", v),
                v -> SpectraRtConfig.Rt.PostProcess.BLOOM_THRESHOLD.set((float) (double) v));

        addToggle("lens_flare_enabled", SettingCategory.POST, "Anamorphic Lens Flare",
                "Anamorphic lens flare streaks and diffraction rings when looking towards the sun.",
                FpsImpact.LOW, "~15 MB", "Diffraction Streaks", "post_processing", "lens flare anamorphic sun streaks",
                SpectraRtConfig.Rt.PostProcess.LENS_FLARE_ENABLED.value(), SpectraRtConfig.Rt.PostProcess.LENS_FLARE_ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.PostProcess.LENS_FLARE_ENABLED.set(val));

        addSlider("lens_flare_intensity", SettingCategory.POST, "Lens Flare Intensity",
                "Brightness of sun flare streaks and anamorphic rings.",
                FpsImpact.VERY_LOW, "0 MB", "Diffraction Multiplier", "post_processing", "lens flare intensity sun streaks",
                0.0, 2.0, 0.1, SpectraRtConfig.Rt.PostProcess.LENS_FLARE_INTENSITY.get(), SpectraRtConfig.Rt.PostProcess.LENS_FLARE_INTENSITY.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.PostProcess.LENS_FLARE_INTENSITY.set((float) (double) v));

        addToggle("dof_enabled", SettingCategory.POST, "Depth of Field (DoF)",
                "Simulates realistic camera lens focus with foreground and background bokeh blur.",
                FpsImpact.MODERATE, "~35 MB", "Circle of Confusion", "post_processing", "dof depth of field bokeh camera lens",
                SpectraRtConfig.Rt.PostProcess.DOF_ENABLED.value(), SpectraRtConfig.Rt.PostProcess.DOF_ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.PostProcess.DOF_ENABLED.set(val));

        addToggle("dof_autofocus", SettingCategory.POST, "DoF Dynamic Auto-Focus",
                "Automatically focuses on whatever block or entity you are aiming at with the crosshair.",
                FpsImpact.VERY_LOW, "0 MB", "Crosshair Depth Ray", "post_processing", "dof auto focus crosshair target",
                SpectraRtConfig.Rt.PostProcess.DOF_AUTO_FOCUS.value(), SpectraRtConfig.Rt.PostProcess.DOF_AUTO_FOCUS.defaultValue(),
                val -> SpectraRtConfig.Rt.PostProcess.DOF_AUTO_FOCUS.set(val));

        addSlider("dof_focus_distance", SettingCategory.POST, "DoF Manual Focus Distance",
                "Manual focal plane distance when Auto-Focus is disabled.",
                FpsImpact.VERY_LOW, "0 MB", "Focal Plane", "post_processing", "dof focus distance focal plane manual",
                0.5, 50.0, 0.5, SpectraRtConfig.Rt.PostProcess.DOF_FOCUS_DISTANCE.get(), SpectraRtConfig.Rt.PostProcess.DOF_FOCUS_DISTANCE.defaultValue(),
                v -> String.format("%.1f m", v),
                v -> SpectraRtConfig.Rt.PostProcess.DOF_FOCUS_DISTANCE.set((float) (double) v));

        addSlider("dof_focal_length", SettingCategory.POST, "DoF Lens Focal Length",
                "Focal length (mm) controlling optical depth compression and bokeh disc diameter.",
                FpsImpact.VERY_LOW, "0 MB", "Optical Focal Length", "post_processing", "dof focal length bokeh lens mm",
                10.0, 200.0, 5.0, SpectraRtConfig.Rt.PostProcess.DOF_FOCAL_LENGTH.get(), SpectraRtConfig.Rt.PostProcess.DOF_FOCAL_LENGTH.defaultValue(),
                v -> (int) (double) v + " mm",
                v -> SpectraRtConfig.Rt.PostProcess.DOF_FOCAL_LENGTH.set((float) (double) v));

        addToggle("motion_blur_enabled", SettingCategory.POST, "Per-Object Motion Blur",
                "Cinematic velocity vector motion blur on camera turns and fast-moving entities.",
                FpsImpact.MODERATE, "~25 MB", "Velocity Vectors", "post_processing", "motion blur camera velocity cinematic",
                SpectraRtConfig.Rt.PostProcess.MOTION_BLUR_ENABLED.value(), SpectraRtConfig.Rt.PostProcess.MOTION_BLUR_ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.PostProcess.MOTION_BLUR_ENABLED.set(val));

        addSlider("motion_blur_strength", SettingCategory.POST, "Motion Blur Strength",
                "Exposure shutter time scale for velocity motion blur.",
                FpsImpact.VERY_LOW, "0 MB", "Shutter Speed", "post_processing", "motion blur strength shutter",
                0.0, 1.0, 0.05, SpectraRtConfig.Rt.PostProcess.MOTION_BLUR_STRENGTH.get(), SpectraRtConfig.Rt.PostProcess.MOTION_BLUR_STRENGTH.defaultValue(),
                v -> (int) (v * 100) + "%",
                v -> SpectraRtConfig.Rt.PostProcess.MOTION_BLUR_STRENGTH.set((float) (double) v));

        addToggle("vignette_enabled", SettingCategory.POST, "Cinematic Lens Vignette",
                "Soft optical peripheral darkening around screen edges.",
                FpsImpact.VERY_LOW, "0 MB", "Optical Vignette", "post_processing", "vignette lens darkening screen edges",
                SpectraRtConfig.Rt.PostProcess.VIGNETTE_ENABLED.value(), SpectraRtConfig.Rt.PostProcess.VIGNETTE_ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.PostProcess.VIGNETTE_ENABLED.set(val));

        addToggle("chromatic_aberration", SettingCategory.POST, "Chromatic Aberration",
                "Simulates realistic optical lens dispersion RGB color fringing at screen corners.",
                FpsImpact.VERY_LOW, "0 MB", "Lens Dispersion", "post_processing", "chromatic aberration lens dispersion rgb fringing",
                SpectraRtConfig.Rt.PostProcess.CHROMATIC_ABERRATION_ENABLED.value(), SpectraRtConfig.Rt.PostProcess.CHROMATIC_ABERRATION_ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.PostProcess.CHROMATIC_ABERRATION_ENABLED.set(val));

        // ── 9. DIAGNOSTICS & DEBUG ────────────────────────────────────────
        addSlider("debug_view", SettingCategory.DIAGNOSTICS, "Debug Buffer View Mode",
                "Inspects raw G-Buffer attributes and RIS reservoir stages: 0:Off, 1:Normals, 2:Albedo, 3:Depth, 4:Roughness, 5:Motion, 8:EV, 10..17:RIS Stages, 18:RIS Total, 19:No RIS Base, 20:Call Diag, 21:Total Heatmap, 22:Primary, 23:Secondary, 24:Max Heatmap, 25:Average, 26:Positive Heatmap.",
                FpsImpact.VERY_LOW, "0 MB", "G-Buffer Visualizer", "diagnostics", "debug view buffer normals albedo depth motion vectors",
                0, 26, 1, SpectraRtConfig.Rt.Composite.DEBUG_VIEW.get(), SpectraRtConfig.Rt.Composite.DEBUG_VIEW.defaultValue(),
                v -> switch ((int) (double) v) {
                    case 0 -> "0: Normal Image";
                    case 1 -> "1: Geometry Normals";
                    case 2 -> "2: Diffuse Albedo";
                    case 3 -> "3: Depth Buffer";
                    case 4 -> "4: Surface Roughness";
                    case 5 -> "5: Motion Vectors (HSV)";
                    case 6 -> "6: Specular Albedo";
                    case 7 -> "7: Specular Motion";
                    case 8 -> "8: False Color EV";
                    case 9 -> "9: Metering Weight";
                    case 10 -> "10: RIS Le (Radiance)";
                    case 11 -> "11: RIS Proposal PDF";
                    case 12 -> "12: RIS P-Hat";
                    case 13 -> "13: RIS W (Weight)";
                    case 14 -> "14: RIS Unshadowed";
                    case 15 -> "15: RIS Visibility";
                    case 16 -> "16: RIS Shaded";
                    case 17 -> "17: RIS Diagnostics";
                    case 18 -> "18: RIS Total (outImage)";
                    case 19 -> "19: No RIS Base (outImage)";
                    case 20 -> "20: RIS Call Diagnostics";
                    case 21 -> "21: RIS Contrib Heatmap";
                    case 22 -> "22: RIS Primary Contrib";
                    case 23 -> "23: RIS Secondary Contrib";
                    case 24 -> "24: RIS Max Contrib Heatmap";
                    case 25 -> "25: RIS Average Contrib";
                    case 26 -> "26: RIS Positive Count Heatmap";
                    default -> "Mode " + (int) (double) v;
                },
                v -> SpectraRtConfig.Rt.Composite.DEBUG_VIEW.set((int) (double) v));

        addToggle("frame_stats", SettingCategory.DIAGNOSTICS, "Frame Timing Stats Overlay",
                "Displays detailed microsecond GPU and CPU pipeline timings for BVH building, raygen, and DLSS on screen.",
                FpsImpact.VERY_LOW, "0 MB", "Microsecond Profiler", "diagnostics", "stats overlay framerate timings bvh gpu",
                SpectraRtConfig.Rt.FrameStats.ENABLED.value(), SpectraRtConfig.Rt.FrameStats.ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.FrameStats.ENABLED.set(val));

        addToggle("exr_screenshots", SettingCategory.DIAGNOSTICS, "32-Bit Linear HDR Screenshots (.EXR)",
                "Saves uncompressed 32-bit linear floating-point OpenEXR screenshots for VFX post-production.",
                FpsImpact.VERY_LOW, "0 MB", "OpenEXR Exporter", "diagnostics", "exr screenshots hdr 32bit linear vfx",
                SpectraRtConfig.Rt.Screenshots.EXR_ENABLED.value(), SpectraRtConfig.Rt.Screenshots.EXR_ENABLED.defaultValue(),
                val -> SpectraRtConfig.Rt.Screenshots.EXR_ENABLED.set(val));
    }

    private void addToggle(String id, SettingCategory cat, String name, String desc, FpsImpact impact, String vram, String ray, String previewId, String kw, boolean currentVal, boolean defaultVal, java.util.function.Consumer<Boolean> setter) {
        CustomPillToggle toggle = new CustomPillToggle(currentVal, val -> {
            setter.accept(val);
            this.activePreset = SpectraRtPresets.CUSTOM;
        });
        allRows.add(new SettingRow(id, cat, name, desc, impact, vram, ray, previewId, kw, toggle, () -> {
            toggle.setValue(defaultVal);
            setter.accept(defaultVal);
        }, () -> setter.accept(toggle.getValue())));
    }

    private <T> void addEnumRadio(String id, SettingCategory cat, String name, String desc, FpsImpact impact, String vram, String ray, String previewId, String kw, List<T> options, T currentVal, T defaultVal, Function<T, String> nameProvider, java.util.function.Consumer<T> setter) {
        SegmentedRadioSelector<T> radio = new SegmentedRadioSelector<>(options, currentVal, nameProvider, val -> {
            setter.accept(val);
            this.activePreset = SpectraRtPresets.CUSTOM;
        });
        allRows.add(new SettingRow(id, cat, name, desc, impact, vram, ray, previewId, kw, radio, () -> {
            radio.setSelectedValue(defaultVal);
            setter.accept(defaultVal);
        }, () -> setter.accept(radio.getSelectedValue())));
    }

    private <T> void addEnumStepper(String id, SettingCategory cat, String name, String desc, FpsImpact impact, String vram, String ray, String previewId, String kw, List<T> options, T currentVal, T defaultVal, Function<T, String> nameProvider, java.util.function.Consumer<T> setter) {
        ChevronStepper<T> stepper = new ChevronStepper<>(options, currentVal, nameProvider, val -> {
            setter.accept(val);
            this.activePreset = SpectraRtPresets.CUSTOM;
        });
        allRows.add(new SettingRow(id, cat, name, desc, impact, vram, ray, previewId, kw, stepper, () -> {
            stepper.setValue(defaultVal);
            setter.accept(defaultVal);
        }, () -> setter.accept(stepper.getValue())));
    }

    private void addSlider(String id, SettingCategory cat, String name, String desc, FpsImpact impact, String vram, String ray, String previewId, String kw, double min, double max, double step, double currentVal, double defaultVal, Function<Double, String> formatter, java.util.function.Consumer<Double> setter) {
        PrecisionSlider slider = new PrecisionSlider(min, max, step, currentVal, formatter, val -> {
            setter.accept(val);
            this.activePreset = SpectraRtPresets.CUSTOM;
        });
        allRows.add(new SettingRow(id, cat, name, desc, impact, vram, ray, previewId, kw, slider, () -> {
            slider.setValue(defaultVal);
            setter.accept(defaultVal);
        }, () -> setter.accept(slider.getValue())));
    }

    public void filterRows() {
        visibleRows.clear();
        String query = searchBox != null ? searchBox.getValue() : "";
        boolean isSearching = query != null && !query.isBlank();

        for (SettingRow row : allRows) {
            // Category check if not searching
            if (!isSearching && row.getCategory() != activeCategory) {
                continue;
            }
            // Search text check
            if (isSearching && !row.matchesSearch(query)) {
                continue;
            }
            // Sub-category check if not searching
            if (!isSearching && !matchesSubTab(row, activeSubGroup)) {
                continue;
            }
            visibleRows.add(row);
        }

        scrollOffset = 0;
    }

    public static List<SubCategoryTab> getSubTabsForCategory(SettingCategory cat) {
        return switch (cat) {
            case ATMOSPHERE -> List.of(
                    new SubCategoryTab("ALL", "All"),
                    new SubCategoryTab("CLOUDS", "☁ Clouds & Fog"),
                    new SubCategoryTab("CELESTIAL", "✨ Night Sky & Stars")
            );
            case ENGINE -> List.of(
                    new SubCategoryTab("ALL", "All"),
                    new SubCategoryTab("CORE", "⚡ Core RT"),
                    new SubCategoryTab("BVH", "🛠 Performance & BVH")
            );
            case LIGHTING -> List.of(
                    new SubCategoryTab("ALL", "All"),
                    new SubCategoryTab("GI", "💡 Global Illumination"),
                    new SubCategoryTab("AO", "🌑 Ambient Occlusion"),
                    new SubCategoryTab("DYNAMIC", "🔦 Lights")
            );
            case WATER -> List.of(
                    new SubCategoryTab("ALL", "All"),
                    new SubCategoryTab("WAVES", "🌊 Waves & Physics"),
                    new SubCategoryTab("CAUSTICS", "💎 Caustics & Water")
            );
            case PBR -> List.of(
                    new SubCategoryTab("ALL", "All"),
                    new SubCategoryTab("PBR", "🎨 PBR Shading"),
                    new SubCategoryTab("POM", "🧱 POM / Parallax"),
                    new SubCategoryTab("SSS", "🍃 SSS Translucency")
            );
            case FOG -> List.of(
                    new SubCategoryTab("ALL", "All"),
                    new SubCategoryTab("FOG", "🌫 Volumetric Fog"),
                    new SubCategoryTab("GOD_RAYS", "☀️ Sun God Rays")
            );
            case UPSCALING -> List.of(
                    new SubCategoryTab("ALL", "All"),
                    new SubCategoryTab("SR", "🚀 Super Resolution"),
                    new SubCategoryTab("FG", "⚡ Frame Generation")
            );
            case POST -> List.of(
                    new SubCategoryTab("ALL", "All"),
                    new SubCategoryTab("EXPOSURE", "☀️ Exposure & Tonemap"),
                    new SubCategoryTab("BLOOM", "🌟 Bloom & HDR"),
                    new SubCategoryTab("CAMERA", "🎬 Lens & Camera FX")
            );
            default -> List.of(new SubCategoryTab("ALL", "All"));
        };
    }

    private boolean matchesSubTab(SettingRow row, String subTabId) {
        if ("ALL".equalsIgnoreCase(subTabId)) return true;
        String id = row.getId().toLowerCase();
        String kw = row.getKeywords().toLowerCase();
        String pid = (row.getPreviewId() != null) ? row.getPreviewId().toLowerCase() : "";

        return switch (subTabId) {
            case "CLOUDS" -> id.contains("cloud") || pid.contains("cloud") || kw.contains("cloud") || id.contains("v2_") || id.contains("mist");
            case "CELESTIAL" -> id.contains("rayleigh") || id.contains("mie") || id.contains("nebula") || id.contains("galaxy") || id.contains("milky") || id.contains("star") || id.contains("moon") || id.contains("aurora") || id.contains("rainbow");
            case "CORE" -> id.contains("rt_enabled") || id.contains("hdr") || id.contains("hybrid") || id.contains("shadow") || id.contains("denois");
            case "BVH" -> id.contains("bvh") || id.contains("thread") || id.contains("compact") || id.contains("budget") || id.contains("queue");
            case "GI" -> id.contains("gi_") || id.contains("bounce") || id.contains("indirect") || id.contains("diffuse");
            case "AO" -> id.contains("ao") || id.contains("rtao") || id.contains("ssao") || id.contains("gtao");
            case "DYNAMIC" -> id.contains("hand") || id.contains("light") || id.contains("emiss");
            case "WAVES" -> id.contains("wave") || id.contains("wind") || id.contains("dispersion");
            case "CAUSTICS" -> id.contains("caustic") || id.contains("absorp") || id.contains("tint") || id.contains("shaft");
            case "PBR" -> id.contains("pbr") || id.contains("rough") || id.contains("spec") || id.contains("metal");
            case "POM" -> id.contains("pom") || id.contains("parallax") || id.contains("normal");
            case "SSS" -> id.contains("sss") || id.contains("foliage") || id.contains("waving");
            case "FOG" -> id.contains("fog") || id.contains("density") || id.contains("height");
            case "GOD_RAYS" -> id.contains("ray") || id.contains("shaft") || id.contains("god");
            case "SR" -> id.contains("mode") || id.contains("quality") || id.contains("sharp") || id.contains("dlaa");
            case "FG" -> id.contains("fg") || id.contains("frame_gen") || id.contains("reflex");
            case "EXPOSURE" -> id.contains("exposure") || id.contains("ev") || id.contains("adapt") || id.contains("tonemap") || id.contains("color_temp") || id.contains("contrast") || id.contains("saturation") || id.contains("brightness");
            case "BLOOM" -> id.contains("bloom") || id.contains("hdr") || id.contains("aces");
            case "CAMERA" -> id.contains("dof") || id.contains("flare") || id.contains("vignette") || id.contains("chromatic") || id.contains("droplet");
            default -> true;
        };
    }

    public void applyPreset(SpectraRtPresets preset) {
        this.activePreset = preset;
        SpectraRtPresets.applyPreset(preset);
        buildSettingsHierarchy();
        filterRows();
        showToast("Applied Preset: " + preset.getLabel(), SpectraRtTheme.CYAN_PRIMARY, 3000);
    }

    public void resetAllToDefaults() {
        for (SettingRow row : allRows) {
            row.resetToDefault();
        }
        this.activePreset = SpectraRtPresets.BALANCED;
        showToast("All settings restored to defaults!", SpectraRtTheme.WARNING_AMBER, 3500);
    }

    public void applyAndSave() {
        for (SettingRow row : allRows) {
            row.applySetting();
        }
        SpectraRtConfig.save();
        if (Minecraft.getInstance().levelRenderer != null) {
            dev.comfyfluffy.spectrart.rt.terrain.RtTerrain.requestFullClear();
        }
        SpectraRtMod.LOGGER.info("[SpectraRT] Shader settings applied & saved via Bespoke GUI!");
        showToast("Settings applied & saved to config!", SpectraRtTheme.SUCCESS_GREEN, 3000);
    }

    public SpectraRtPresets getActivePreset() {
        return activePreset;
    }

    public void setActivePreset(SpectraRtPresets preset) {
        this.activePreset = preset;
    }

    public String getActiveSubGroup() {
        return activeSubGroup;
    }

    public void setActiveSubGroup(String subGroup) {
        this.activeSubGroup = subGroup;
        filterRows();
    }

    public boolean isPresetDropdownOpen() {
        return isPresetDropdownOpen;
    }

    public void setPresetDropdownOpen(boolean open) {
        this.isPresetDropdownOpen = open;
    }

    public List<SettingRow> getVisibleRows() {
        return List.copyOf(visibleRows);
    }

    public List<SettingRow> getAllRows() {
        return List.copyOf(allRows);
    }

    public int getDialogW() {
        return Math.clamp(dialogCustomW, 360, Math.max(360, this.width - 20));
    }

    public int getDialogH() {
        return Math.clamp(dialogCustomH, 260, Math.max(260, this.height - 20));
    }

    public int getDialogX() {
        int baseX = (this.width - getDialogW()) / 2;
        return Math.clamp(baseX + dialogOffsetX, 10, Math.max(10, this.width - getDialogW() - 10));
    }

    public int getDialogY() {
        int baseY = (this.height - getDialogH()) / 2;
        return Math.clamp(baseY + dialogOffsetY, 10, Math.max(10, this.height - getDialogH() - 10));
    }

    public int getSidebarW() {
        return (getDialogW() < 420) ? 36 : 115;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        float currentOpacity = SpectraRtConfig.Rt.Ui.GUI_OPACITY.get();

        // Master Dark Background (translucent so live 3D world is visible behind)
        g.fill(0, 0, this.width, this.height, 0x44000000);

        int dialogW = getDialogW();
        int dialogH = getDialogH();
        int dialogX = getDialogX();
        int dialogY = getDialogY();

        int headerH = 34;
        int footerH = 32;
        int mainY = dialogY + headerH;
        int mainH = dialogH - headerH - footerH;

        int sidebarW = getSidebarW();
        int sidebarX = dialogX;
        int listX = dialogX + sidebarW;
        int listW = dialogW - sidebarW;

        // Dialog Card Background & Glowing Cyan Border
        g.fill(dialogX, dialogY, dialogX + dialogW, dialogY + dialogH, SpectraRtTheme.getBgDark(currentOpacity));
        g.outline(dialogX, dialogY, dialogW, dialogH, SpectraRtTheme.applyOpacity(SpectraRtTheme.CYAN_PRIMARY, currentOpacity));

        // ── 1. Top Header ──────────────────────────────────────────────────
        SpectraRtTheme.drawHeaderBanner(g, dialogX, dialogY, dialogW, headerH, currentOpacity);

        // Prism Logo & Move Handle
        SpectraRtTheme.drawPrismLogo(g, dialogX + 8, dialogY + 8, 16);
        if (sidebarW >= 60) {
            g.text(this.font, "SPECTRART", dialogX + 28, dialogY + 11, SpectraRtTheme.CYAN_PRIMARY, false);
            g.text(this.font, "⠿", dialogX + 28 + this.font.width("SPECTRART") + 4, dialogY + 11, SpectraRtTheme.TEXT_MUTED, false);
        }

        // Close '✕' Button
        int closeX = dialogX + dialogW - 22;
        int closeY = dialogY + 7;
        boolean isHoveredClose = mouseX >= closeX && mouseX <= closeX + 16 && mouseY >= closeY && mouseY <= closeY + 16;
        g.fill(closeX, closeY, closeX + 16, closeY + 16, isHoveredClose ? 0xFF3D1620 : 0xFF141923);
        g.outline(closeX, closeY, 16, 16, isHoveredClose ? SpectraRtTheme.DANGER_RED : SpectraRtTheme.BORDER_SUBTLE);
        g.centeredText(this.font, "✕", closeX + 8, closeY + 3, isHoveredClose ? SpectraRtTheme.DANGER_RED : SpectraRtTheme.TEXT_MUTED);

        // Quick Opacity Slider/Button in Header
        int opacityBtnW = 56;
        int opacityBtnX = closeX - opacityBtnW - 4;
        int opacityBtnY = dialogY + 7;
        boolean isHoveredOpacity = mouseX >= opacityBtnX && mouseX <= opacityBtnX + opacityBtnW && mouseY >= opacityBtnY && mouseY <= opacityBtnY + 16;

        g.fill(opacityBtnX, opacityBtnY, opacityBtnX + opacityBtnW, opacityBtnY + 16, (isHoveredOpacity || isDraggingHeaderOpacity) ? 0xFF1E283A : 0xFF141A26);
        g.outline(opacityBtnX, opacityBtnY, opacityBtnW, 16, (isHoveredOpacity || isDraggingHeaderOpacity) ? SpectraRtTheme.CYAN_PRIMARY : SpectraRtTheme.BORDER_SUBTLE);

        int opFillW = (int) (opacityBtnW * ((currentOpacity - 0.20f) / 0.80f));
        if (opFillW > 0) {
            g.fill(opacityBtnX + 1, opacityBtnY + 14, opacityBtnX + Math.min(opFillW, opacityBtnW - 2), opacityBtnY + 15, SpectraRtTheme.CYAN_PRIMARY);
        }

        String opacityText = "👁 " + (int) (currentOpacity * 100) + "%";
        g.centeredText(this.font, opacityText, opacityBtnX + opacityBtnW / 2, opacityBtnY + 4, (isHoveredOpacity || isDraggingHeaderOpacity) ? SpectraRtTheme.CYAN_PRIMARY : SpectraRtTheme.TEXT_SECONDARY);

        // Preset Selector Button in Header (Dropdown Trigger)
        int presetBtnW = (dialogW >= 460) ? 90 : 20;
        int presetBtnX = opacityBtnX - presetBtnW - 4;
        int presetBtnY = dialogY + 7;
        boolean isHoveredPreset = mouseX >= presetBtnX && mouseX <= presetBtnX + presetBtnW && mouseY >= presetBtnY && mouseY <= presetBtnY + 16;

        g.fill(presetBtnX, presetBtnY, presetBtnX + presetBtnW, presetBtnY + 16, (isHoveredPreset || isPresetDropdownOpen) ? 0xFF1E283A : 0xFF141A26);
        g.outline(presetBtnX, presetBtnY, presetBtnW, 16, (isHoveredPreset || isPresetDropdownOpen) ? SpectraRtTheme.CYAN_PRIMARY : SpectraRtTheme.BORDER_SUBTLE);

        if (presetBtnW > 30) {
            String presetBtnLabel = activePreset.getLabel();
            int maxBtnTextW = presetBtnW - 14;
            if (this.font.width(presetBtnLabel) > maxBtnTextW) {
                presetBtnLabel = this.font.plainSubstrByWidth(presetBtnLabel, maxBtnTextW - 4) + "..";
            }
            g.text(this.font, presetBtnLabel, presetBtnX + 4, presetBtnY + 4, SpectraRtTheme.CYAN_PRIMARY, false);
            g.text(this.font, isPresetDropdownOpen ? "▲" : "▼", presetBtnX + presetBtnW - 10, presetBtnY + 4, SpectraRtTheme.TEXT_MUTED, false);
        } else {
            g.centeredText(this.font, "P", presetBtnX + presetBtnW / 2, presetBtnY + 4, SpectraRtTheme.CYAN_PRIMARY);
        }

        // Search Box Repositioning (takes available middle space cleanly)
        int searchX = (sidebarW >= 60) ? dialogX + 104 : dialogX + 30;
        int searchW = Math.max(70, presetBtnX - searchX - 8);
        if (this.searchBox != null) {
            this.searchBox.setPosition(searchX, dialogY + 7);
            this.searchBox.setSize(searchW, 16);
        }

        // ── 2. Left Sidebar (Category Navigation) ──────────────────────────
        g.fill(sidebarX, mainY, sidebarX + sidebarW, mainY + mainH, SpectraRtTheme.getBgPanel(currentOpacity));
        g.fill(sidebarX + sidebarW - 1, mainY, sidebarX + sidebarW, mainY + mainH, SpectraRtTheme.applyOpacity(SpectraRtTheme.BORDER_SUBTLE, currentOpacity));

        SettingCategory[] categories = SettingCategory.values();
        int catItemH = Math.max(18, Math.min(26, (mainH - 8) / categories.length));

        for (int i = 0; i < categories.length; i++) {
            SettingCategory cat = categories[i];
            int cy = mainY + 4 + i * catItemH;
            boolean isSelected = cat == activeCategory;
            boolean isHovered = mouseX >= sidebarX && mouseX < sidebarX + sidebarW && mouseY >= cy && mouseY < cy + catItemH;

            if (isSelected) {
                g.fill(sidebarX, cy, sidebarX + sidebarW - 1, cy + catItemH - 2, 0xCC002B3D);
                g.fill(sidebarX, cy, sidebarX + 3, cy + catItemH - 2, SpectraRtTheme.CYAN_PRIMARY);
            } else if (isHovered) {
                g.fill(sidebarX, cy, sidebarX + sidebarW - 1, cy + catItemH - 2, 0x551E283A);
            }

            int iconColor = isSelected ? SpectraRtTheme.CYAN_PRIMARY : (isHovered ? 0xFFFFFFFF : SpectraRtTheme.TEXT_MUTED);
            int iconX = (sidebarW < 60) ? sidebarX + (sidebarW - 14) / 2 : sidebarX + 8;
            cat.drawIcon(g, iconX, cy + (catItemH - 14) / 2, 14, iconColor);

            if (sidebarW >= 60) {
                int textColor = isSelected ? SpectraRtTheme.TEXT_PRIMARY : (isHovered ? 0xFFCBD5E1 : SpectraRtTheme.TEXT_SECONDARY);
                String catText = cat.getShortName();
                int maxCatW = sidebarW - 28;
                if (font.width(catText) > maxCatW) {
                    catText = font.plainSubstrByWidth(catText, maxCatW - 6) + "..";
                }
                g.text(this.font, catText, sidebarX + 24, cy + (catItemH - font.lineHeight) / 2 + 1, textColor, false);
            }
        }

        // ── 3. Center Settings List & Structured Sub-Categories ────────────
        int rowH = 36;
        int totalListH = visibleRows.size() * rowH;

        // Header for list area
        String listTitle = (searchBox != null && !searchBox.getValue().isBlank())
                ? "Search Results (" + visibleRows.size() + ")"
                : activeCategory.getTitle();
        g.text(this.font, listTitle, listX + 8, mainY + 6, SpectraRtTheme.TEXT_PRIMARY, false);
        g.fill(listX + 8, mainY + 16, listX + listW - 8, mainY + 17, SpectraRtTheme.applyOpacity(SpectraRtTheme.BORDER_SUBTLE, currentOpacity));

        // Sub-Category Tabs bar (e.g. Clouds vs Night Sky)
        List<SubCategoryTab> subTabs = getSubTabsForCategory(activeCategory);
        int tabX = listX + 8;
        int tabY = mainY + 20;
        int listContentY = mainY + 20;

        if (subTabs.size() > 1 && (searchBox == null || searchBox.getValue().isBlank())) {
            for (SubCategoryTab st : subTabs) {
                int tabW = this.font.width(st.label()) + 14;
                boolean isTabActive = st.id().equalsIgnoreCase(activeSubGroup);
                boolean isTabHov = mouseX >= tabX && mouseX <= tabX + tabW && mouseY >= tabY && mouseY <= tabY + 18;

                int tabBg = isTabActive ? 0xCC003852 : (isTabHov ? 0x661E283A : 0x33141924);
                int tabBorder = isTabActive ? SpectraRtTheme.CYAN_PRIMARY : (isTabHov ? SpectraRtTheme.BORDER_HOVER : SpectraRtTheme.BORDER_SUBTLE);
                int tabText = isTabActive ? SpectraRtTheme.CYAN_PRIMARY : (isTabHov ? 0xFFFFFFFF : SpectraRtTheme.TEXT_SECONDARY);

                g.fill(tabX, tabY, tabX + tabW, tabY + 18, tabBg);
                g.outline(tabX, tabY, tabW, 18, tabBorder);
                g.centeredText(this.font, st.label(), tabX + tabW / 2, tabY + 5, tabText);

                tabX += tabW + 6;
            }
            listContentY = mainY + 44;
        }

        int listContentH = Math.max(20, mainH - (listContentY - mainY) - 4);
        this.maxScroll = Math.max(0, totalListH - listContentH);
        this.scrollOffset = Math.clamp(this.scrollOffset, 0, maxScroll);

        g.enableScissor(listX, listContentY, listX + listW, listContentY + listContentH);

        for (int i = 0; i < visibleRows.size(); i++) {
            SettingRow row = visibleRows.get(i);
            int ry = listContentY + i * rowH - scrollOffset;
            if (ry + rowH < listContentY || ry > listContentY + listContentH) {
                continue;
            }

            row.setBounds(listX + 6, ry, listW - 12, rowH);
            row.render(g, this.font, mouseX, mouseY, partialTick, false);
        }

        g.disableScissor();

        // Draggable Scrollbar
        if (maxScroll > 0) {
            int sbX = listX + listW - 5;
            int sbY = listContentY;
            int sbH = listContentH;
            g.fill(sbX, sbY, sbX + 3, sbY + sbH, 0xFF141924);

            float scrollRatio = (float) scrollOffset / (float) maxScroll;
            int thumbH = Math.max(16, (int) ((float) sbH * (float) sbH / (float) totalListH));
            int thumbY = sbY + (int) ((sbH - thumbH) * scrollRatio);

            g.fill(sbX, thumbY, sbX + 3, thumbY + thumbH, isDraggingScrollbar ? SpectraRtTheme.CYAN_PRIMARY : SpectraRtTheme.CYAN_DIM);
        }

        // ── 4. Bottom Footer ───────────────────────────────────────────────
        int footerY = dialogY + dialogH - footerH;
        SpectraRtTheme.drawFooterBanner(g, dialogX, footerY, dialogW, footerH, currentOpacity);

        int btnH = 18;
        int btnY = footerY + (footerH - btnH) / 2;
        int btnW = Math.clamp((dialogW - 56) / 4, 55, 95);

        // Button 1: Reset Defaults
        int btn1X = dialogX + 8;
        boolean hov1 = mouseX >= btn1X && mouseX <= btn1X + btnW && mouseY >= btnY && mouseY <= btnY + btnH;
        g.fill(btn1X, btnY, btn1X + btnW, btnY + btnH, hov1 ? 0xFF2A1E24 : 0xFF18151C);
        g.outline(btn1X, btnY, btnW, btnH, hov1 ? SpectraRtTheme.DANGER_RED : SpectraRtTheme.BORDER_SUBTLE);
        g.centeredText(this.font, "Reset", btn1X + btnW / 2, btnY + 5, hov1 ? SpectraRtTheme.DANGER_RED : 0xFFE2E8F0);

        // Button 2: Preset Manager
        int btn2X = btn1X + btnW + 6;
        boolean hov2 = mouseX >= btn2X && mouseX <= btn2X + btnW && mouseY >= btnY && mouseY <= btnY + btnH;
        g.fill(btn2X, btnY, btn2X + btnW, btnY + btnH, (hov2 || isPresetDropdownOpen) ? 0xFF1E283A : 0xFF141A26);
        g.outline(btn2X, btnY, btnW, btnH, (hov2 || isPresetDropdownOpen) ? SpectraRtTheme.CYAN_PRIMARY : SpectraRtTheme.BORDER_SUBTLE);
        g.centeredText(this.font, "Presets", btn2X + btnW / 2, btnY + 5, (hov2 || isPresetDropdownOpen) ? SpectraRtTheme.CYAN_PRIMARY : 0xFFCBD5E1);

        // Button 4: Done (Right aligned)
        int btnDoneX = dialogX + dialogW - btnW - 22;
        boolean hovDone = mouseX >= btnDoneX && mouseX <= btnDoneX + btnW && mouseY >= btnY && mouseY <= btnY + btnH;
        g.fill(btnDoneX, btnY, btnDoneX + btnW, btnY + btnH, hovDone ? 0xFF006894 : 0xFF004C70);
        g.outline(btnDoneX, btnY, btnW, btnH, SpectraRtTheme.CYAN_PRIMARY);
        g.centeredText(this.font, "Done", btnDoneX + btnW / 2, btnY + 5, SpectraRtTheme.TEXT_PRIMARY);

        // Button 3: Apply Changes (Left of Done)
        int btnApplyX = btnDoneX - btnW - 6;
        boolean hovApply = mouseX >= btnApplyX && mouseX <= btnApplyX + btnW && mouseY >= btnY && mouseY <= btnY + btnH;
        g.fill(btnApplyX, btnY, btnApplyX + btnW, btnY + btnH, hovApply ? 0xFF1A3828 : 0xFF10281C);
        g.outline(btnApplyX, btnY, btnW, btnH, hovApply ? SpectraRtTheme.SUCCESS_GREEN : SpectraRtTheme.BORDER_SUBTLE);
        g.centeredText(this.font, "Apply", btnApplyX + btnW / 2, btnY + 5, hovApply ? SpectraRtTheme.SUCCESS_GREEN : 0xFFCBD5E1);

        // Resize Grip Icon in Bottom-Right Corner
        int gripSize = 14;
        int rx = dialogX + dialogW - gripSize;
        int ry = dialogY + dialogH - gripSize;
        boolean isHovResize = mouseX >= rx && mouseX <= rx + gripSize && mouseY >= ry && mouseY <= ry + gripSize;
        int gripColor = (isHovResize || isResizingDialog) ? SpectraRtTheme.CYAN_PRIMARY : SpectraRtTheme.TEXT_MUTED;
        g.fill(rx + 9, ry + 11, rx + 13, ry + 12, gripColor);
        g.fill(rx + 5, ry + 8, rx + 13, ry + 9, gripColor);
        g.fill(rx + 1, ry + 5, rx + 13, ry + 6, gripColor);

        // ── 5. Preset Dropdown Popup Menu Overlay ──────────────────────────
        if (isPresetDropdownOpen) {
            renderPresetDropdownMenu(g, mouseX, mouseY);
        }

        // ── 6. Toast Notification Banner ───────────────────────────────────
        if (System.currentTimeMillis() < toastExpiry && !toastMessage.isEmpty()) {
            int toastW = this.font.width(toastMessage) + 24;
            int toastX = dialogX + (dialogW - toastW) / 2;
            int toastY = footerY - 26;

            g.fill(toastX, toastY, toastX + toastW, toastY + 20, 0xEE111827);
            g.outline(toastX, toastY, toastW, 20, toastColor);
            g.centeredText(this.font, toastMessage, toastX + toastW / 2, toastY + 6, SpectraRtTheme.TEXT_PRIMARY);
        }

        super.extractRenderState(g, mouseX, mouseY, partialTick);
    }

    private void renderPresetDropdownMenu(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        float currentOpacity = SpectraRtConfig.Rt.Ui.GUI_OPACITY.get();
        SpectraRtPresets[] allPresets = SpectraRtPresets.values();
        int itemH = 30;
        int dropW = Math.min(240, getDialogW() - 20);
        int dropH = allPresets.length * itemH + 8;

        int presetBtnW = (getDialogW() >= 460) ? 90 : 20;
        int closeX = getDialogX() + getDialogW() - 22;
        int opacityBtnW = 56;
        int presetBtnX = closeX - presetBtnW - opacityBtnW - 8;
        int dropX = Math.clamp(presetBtnX, getDialogX() + 8, getDialogX() + getDialogW() - dropW - 8);
        int dropY = getDialogY() + 32;

        // Modal shadow & background
        g.fill(dropX - 2, dropY - 2, dropX + dropW + 2, dropY + dropH + 2, 0x55000000);
        g.fill(dropX, dropY, dropX + dropW, dropY + dropH, SpectraRtTheme.applyOpacity(0xF50F1420, currentOpacity));
        g.outline(dropX, dropY, dropW, dropH, SpectraRtTheme.CYAN_PRIMARY);

        for (int i = 0; i < allPresets.length; i++) {
            SpectraRtPresets p = allPresets[i];
            int py = dropY + 4 + i * itemH;
            boolean isCur = p == activePreset;
            boolean isHov = mouseX >= dropX + 4 && mouseX <= dropX + dropW - 4 && mouseY >= py && mouseY < py + itemH;

            if (isCur) {
                g.fill(dropX + 4, py, dropX + dropW - 4, py + itemH - 2, 0xCC003852);
                g.outline(dropX + 4, py, dropW - 8, itemH - 2, SpectraRtTheme.CYAN_PRIMARY);
            } else if (isHov) {
                g.fill(dropX + 4, py, dropX + dropW - 4, py + itemH - 2, 0x661E283A);
            }

            String check = isCur ? "✓ " : "  ";
            int titleColor = isCur ? SpectraRtTheme.CYAN_PRIMARY : (isHov ? 0xFFFFFFFF : SpectraRtTheme.TEXT_PRIMARY);
            g.text(this.font, check + p.getLabel(), dropX + 8, py + 4, titleColor, false);

            String desc = p.getDescription();
            int maxDescW = dropW - 20;
            if (this.font.width(desc) > maxDescW) {
                desc = this.font.plainSubstrByWidth(desc, maxDescW - 6) + "..";
            }
            g.text(this.font, desc, dropX + 16, py + 16, SpectraRtTheme.TEXT_MUTED, false);
        }
    }

    private void updateHeaderOpacity(double mouseX, int btnX, int btnW) {
        if (btnW <= 0) return;
        float progress = (float) ((mouseX - btnX) / (double) btnW);
        float newOpacity = Math.clamp(0.20f + progress * 0.80f, 0.20f, 1.0f);
        newOpacity = Math.round(newOpacity * 20.0f) / 20.0f;
        SpectraRtConfig.Rt.Ui.GUI_OPACITY.set(newOpacity);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
        double mouseX = e.x();
        double mouseY = e.y();
        int button = e.button();

        int dialogW = getDialogW();
        int dialogH = getDialogH();
        int dialogX = getDialogX();
        int dialogY = getDialogY();
        int sidebarW = getSidebarW();
        int headerH = 34;

        // 1. Preset Dropdown
        if (isPresetDropdownOpen) {
            SpectraRtPresets[] allPresets = SpectraRtPresets.values();
            int itemH = 30;
            int dropW = Math.min(240, dialogW - 20);
            int dropH = allPresets.length * itemH + 8;
            int presetBtnW = (dialogW >= 460) ? 90 : 20;
            int closeX = dialogX + dialogW - 22;
            int opacityBtnW = 56;
            int presetBtnX = closeX - presetBtnW - opacityBtnW - 8;
            int dropX = Math.clamp(presetBtnX, dialogX + 8, dialogX + dialogW - dropW - 8);
            int dropY = dialogY + 32;

            if (mouseX >= dropX && mouseX <= dropX + dropW && mouseY >= dropY && mouseY <= dropY + dropH) {
                int clickedIdx = (int) ((mouseY - dropY - 4) / itemH);
                if (clickedIdx >= 0 && clickedIdx < allPresets.length) {
                    applyPreset(allPresets[clickedIdx]);
                    isPresetDropdownOpen = false;
                    return true;
                }
            } else {
                isPresetDropdownOpen = false;
                return true;
            }
        }

        // 2. Resize Corner Grip Click
        int gripSize = 14;
        int rx = dialogX + dialogW - gripSize;
        int ry = dialogY + dialogH - gripSize;
        if (mouseX >= rx && mouseX <= rx + gripSize && mouseY >= ry && mouseY <= ry + gripSize) {
            this.isResizingDialog = true;
            this.dragStartMouseX = mouseX;
            this.dragStartMouseY = mouseY;
            this.resizeStartW = dialogW;
            this.resizeStartH = dialogH;
            return true;
        }

        // 3. Close Button
        int closeX = dialogX + dialogW - 22;
        int closeY = dialogY + 7;
        if (mouseX >= closeX && mouseX <= closeX + 16 && mouseY >= closeY && mouseY <= closeY + 16) {
            onClose();
            return true;
        }

        // 4. Quick Opacity Button
        int opacityBtnW = 56;
        int opacityBtnX = closeX - opacityBtnW - 4;
        int opacityBtnY = dialogY + 7;
        if (mouseX >= opacityBtnX && mouseX <= opacityBtnX + opacityBtnW && mouseY >= opacityBtnY && mouseY <= opacityBtnY + 16) {
            this.isDraggingHeaderOpacity = true;
            updateHeaderOpacity(mouseX, opacityBtnX, opacityBtnW);
            return true;
        }

        // 5. Preset Selector Button
        int presetBtnW = (dialogW >= 460) ? 90 : 20;
        int presetBtnX = opacityBtnX - presetBtnW - 4;
        int presetBtnY = dialogY + 7;
        if (mouseX >= presetBtnX && mouseX <= presetBtnX + presetBtnW && mouseY >= presetBtnY && mouseY <= presetBtnY + 16) {
            isPresetDropdownOpen = !isPresetDropdownOpen;
            return true;
        }

        // 6. Header Drag (Moveable Dialog)
        int searchX = (sidebarW >= 60) ? dialogX + 104 : dialogX + 30;
        int searchW = Math.max(70, presetBtnX - searchX - 8);
        if (mouseX >= dialogX && mouseX <= dialogX + dialogW && mouseY >= dialogY && mouseY <= dialogY + headerH) {
            // Only drag if not clicking inside search box
            if (!(mouseX >= searchX && mouseX <= searchX + searchW && mouseY >= dialogY + 7 && mouseY <= dialogY + 23)) {
                this.isDraggingDialog = true;
                this.dragStartMouseX = mouseX;
                this.dragStartMouseY = mouseY;
                this.dragStartOffsetX = dialogOffsetX;
                this.dragStartOffsetY = dialogOffsetY;
                return true;
            }
        }

        // 7. Left Sidebar Category Click
        int sidebarX = dialogX;
        int mainY = dialogY + 34;
        int mainH = dialogH - 34 - 32;
        if (mouseX >= sidebarX && mouseX < sidebarX + sidebarW && mouseY >= mainY && mouseY <= mainY + mainH) {
            SettingCategory[] categories = SettingCategory.values();
            int catItemH = Math.max(18, Math.min(26, (mainH - 8) / categories.length));
            int clickedIdx = (int) ((mouseY - mainY - 4) / catItemH);
            if (clickedIdx >= 0 && clickedIdx < categories.length) {
                this.activeCategory = categories[clickedIdx];
                this.activeSubGroup = "ALL";
                if (searchBox != null) {
                    searchBox.setValue("");
                }
                filterRows();
                return true;
            }
        }

        // 8. Sub-Category Tabs Click
        int listX = dialogX + sidebarW;
        int listW = dialogW - sidebarW;
        List<SubCategoryTab> subTabs = getSubTabsForCategory(activeCategory);
        int listContentY = mainY + 20;

        if (subTabs.size() > 1 && (searchBox == null || searchBox.getValue().isBlank())) {
            int tabX = listX + 8;
            int tabY = mainY + 20;
            for (SubCategoryTab st : subTabs) {
                int tabW = this.font.width(st.label()) + 14;
                if (mouseX >= tabX && mouseX <= tabX + tabW && mouseY >= tabY && mouseY <= tabY + 18) {
                    this.activeSubGroup = st.id();
                    filterRows();
                    return true;
                }
                tabX += tabW + 6;
            }
            listContentY = mainY + 44;
        }

        int listContentH = Math.max(20, mainH - (listContentY - mainY) - 4);

        // 9. Scrollbar Click
        if (maxScroll > 0) {
            int sbX = listX + listW - 6;
            int sbY = listContentY;
            int sbH = listContentH;
            if (mouseX >= sbX - 4 && mouseX <= sbX + 10 && mouseY >= sbY && mouseY <= sbY + sbH) {
                this.isDraggingScrollbar = true;
                this.scrollbarDragStartY = (int) mouseY;
                float ratio = (float) (mouseY - sbY) / (float) sbH;
                this.scrollOffset = Math.clamp((int) (ratio * maxScroll), 0, maxScroll);
                return true;
            }
        }

        // 10. Settings List Rows Click
        if (mouseX >= listX && mouseX <= listX + listW && mouseY >= listContentY && mouseY <= listContentY + listContentH) {
            for (SettingRow row : visibleRows) {
                if (row.isMouseOver(mouseX, mouseY)) {
                    row.mouseClicked(mouseX, mouseY, button);
                    return true;
                }
            }
            return true;
        }

        // 11. Bottom Footer Buttons
        int footerY = dialogY + dialogH - 32;
        int btnH = 18;
        int btnY = footerY + (32 - btnH) / 2;
        int btnW = Math.clamp((dialogW - 56) / 4, 55, 95);

        // Reset Defaults
        int btn1X = dialogX + 8;
        if (mouseX >= btn1X && mouseX <= btn1X + btnW && mouseY >= btnY && mouseY <= btnY + btnH) {
            resetAllToDefaults();
            return true;
        }

        // Preset Manager Button
        int btn2X = btn1X + btnW + 6;
        if (mouseX >= btn2X && mouseX <= btn2X + btnW && mouseY >= btnY && mouseY <= btnY + btnH) {
            isPresetDropdownOpen = !isPresetDropdownOpen;
            return true;
        }

        // Done Button
        int btnDoneX = dialogX + dialogW - btnW - 22;
        if (mouseX >= btnDoneX && mouseX <= btnDoneX + btnW && mouseY >= btnY && mouseY <= btnY + btnH) {
            applyAndSave();
            this.minecraft.setScreenAndShow(this.lastScreen);
            return true;
        }

        // Apply Changes Button
        int btnApplyX = btnDoneX - btnW - 6;
        if (mouseX >= btnApplyX && mouseX <= btnApplyX + btnW && mouseY >= btnY && mouseY <= btnY + btnH) {
            applyAndSave();
            return true;
        }

        return super.mouseClicked(e, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double deltaX, double deltaY) {
        double mouseX = e.x();
        double mouseY = e.y();
        int button = e.button();

        if (isDraggingDialog) {
            dialogOffsetX = dragStartOffsetX + (int) (mouseX - dragStartMouseX);
            dialogOffsetY = dragStartOffsetY + (int) (mouseY - dragStartMouseY);
            return true;
        }

        if (isResizingDialog) {
            dialogCustomW = Math.clamp(resizeStartW + (int) (mouseX - dragStartMouseX), 360, this.width - 20);
            dialogCustomH = Math.clamp(resizeStartH + (int) (mouseY - dragStartMouseY), 260, this.height - 20);
            return true;
        }

        if (isDraggingScrollbar) {
            int mainY = getDialogY() + 34;
            int mainH = getDialogH() - 34 - 32;
            List<SubCategoryTab> subTabs = getSubTabsForCategory(activeCategory);
            int listContentY = (subTabs.size() > 1 && (searchBox == null || searchBox.getValue().isBlank())) ? mainY + 44 : mainY + 20;
            int listContentH = Math.max(20, mainH - (listContentY - mainY) - 4);
            if (listContentH > 0 && maxScroll > 0) {
                float ratio = (float) (mouseY - listContentY) / (float) listContentH;
                this.scrollOffset = Math.clamp((int) (ratio * maxScroll), 0, maxScroll);
            }
            return true;
        }

        if (isDraggingHeaderOpacity) {
            int closeX = getDialogX() + getDialogW() - 22;
            int opacityBtnW = 56;
            int opacityBtnX = closeX - opacityBtnW - 4;
            updateHeaderOpacity(mouseX, opacityBtnX, opacityBtnW);
            return true;
        }

        for (SettingRow row : allRows) {
            if (row.mouseDragged(mouseX, mouseY, button)) {
                return true;
            }
        }

        return super.mouseDragged(e, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        boolean handled = false;
        if (isDraggingDialog) {
            this.isDraggingDialog = false;
            handled = true;
        }

        if (isResizingDialog) {
            this.isResizingDialog = false;
            handled = true;
        }

        if (isDraggingScrollbar) {
            this.isDraggingScrollbar = false;
            handled = true;
        }

        if (isDraggingHeaderOpacity) {
            this.isDraggingHeaderOpacity = false;
            handled = true;
        }



        // Release across all rows so hidden/scrolled rows also release drag locks
        for (SettingRow row : allRows) {
            if (row.mouseReleased(e.x(), e.y(), e.button())) {
                handled = true;
            }
        }

        if (handled) {
            return true;
        }
        return super.mouseReleased(e);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (maxScroll > 0) {
            this.scrollOffset -= (int) (scrollY * 28.0);
            this.scrollOffset = Math.clamp(this.scrollOffset, 0, maxScroll);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        int key = e.key();
        if (key == 256) { // ESC key
            if (isPresetDropdownOpen) {
                isPresetDropdownOpen = false;
                return true;
            }
            if (searchBox != null && searchBox.isFocused()) {
                searchBox.setFocused(false);
                return true;
            }
            if (searchBox != null && !searchBox.getValue().isEmpty()) {
                searchBox.setValue("");
                filterRows();
                return true;
            }
            this.onClose();
            return true;
        }

        // If search box is focused, let EditBox handle text typing, cursor navigation, etc.
        if (searchBox != null && searchBox.isFocused()) {
            if (key == 257) { // Enter key -> unfocus search box
                searchBox.setFocused(false);
                return true;
            }
            return super.keyPressed(e);
        }

        // Arrow keys and PageUp/PageDown scrolling when search box is not focused
        if (key == 264) { // Down arrow
            this.scrollOffset = Math.clamp(this.scrollOffset + 38, 0, maxScroll);
            return true;
        }
        if (key == 265) { // Up arrow
            this.scrollOffset = Math.clamp(this.scrollOffset - 38, 0, maxScroll);
            return true;
        }
        if (key == 267) { // Page Down
            this.scrollOffset = Math.clamp(this.scrollOffset + 150, 0, maxScroll);
            return true;
        }
        if (key == 266) { // Page Up
            this.scrollOffset = Math.clamp(this.scrollOffset - 150, 0, maxScroll);
            return true;
        }
        if (key == 268) { // Home key
            this.scrollOffset = 0;
            return true;
        }
        if (key == 269) { // End key
            this.scrollOffset = maxScroll;
            return true;
        }

        // Left / Right arrow category cycling when search box is not focused
        if (key == 262) { // Right Arrow -> next category
            SettingCategory[] cats = SettingCategory.values();
            int nextIdx = (activeCategory.ordinal() + 1) % cats.length;
            this.activeCategory = cats[nextIdx];
            filterRows();
            return true;
        }
        if (key == 263) { // Left Arrow -> previous category
            SettingCategory[] cats = SettingCategory.values();
            int prevIdx = (activeCategory.ordinal() - 1 + cats.length) % cats.length;
            this.activeCategory = cats[prevIdx];
            filterRows();
            return true;
        }

        return super.keyPressed(e);
    }

    @Override
    public void removed() {
        SpectraRtConfig.save();
        super.removed();
    }

    @Override
    public void onClose() {
        applyAndSave();
        this.minecraft.setScreenAndShow(this.lastScreen);
    }
}
