package dev.comfyfluffy.spectrart.client;

import dev.comfyfluffy.spectrart.SpectraRtConfig;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import me.shedaniel.clothconfig2.impl.builders.SubCategoryBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

public class SpectraRtClothConfigScreen {

    private static final String[] DLSS_QUALITY_LABELS = {
            "Ultra Performance", "Performance", "Balanced", "Quality", "Ultra Quality", "DLAA"
    };

    private static final String[] FSR_QUALITY_LABELS = {
            "Quality", "Balanced", "Performance", "Ultra Performance"
    };

    public static Screen buildScreen(Screen parent) {
        ConfigBuilder builder = ConfigBuilder.create()
                .setParentScreen(parent)
                .setTitle(Component.literal("SpectraRT Shader Options"))
                .setTransparentBackground(true);

        builder.setSavingRunnable(() -> {
            SpectraRtConfig.save();
            dev.comfyfluffy.spectrart.SpectraRtMod.LOGGER.info("[SpectraRT] Shader settings applied & saved! Backend: {}, GI: {}, Tonemapper: {}, Water Clarity: {}",
                    SpectraRtConfig.Rt.Backend.MODE.get(),
                    SpectraRtConfig.Rt.Gi.METHOD.get(),
                    SpectraRtConfig.Rt.ColorGrading.TONEMAPPER.get(),
                    SpectraRtConfig.Rt.Water.CLARITY.get());
        });

        ConfigEntryBuilder entryBuilder = builder.entryBuilder();

        // ── 1. Core & Backend ──────────────────────────────────────────
        ConfigCategory core = builder.getOrCreateCategory(Component.literal("Core & Backend"));

        core.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Enable Ray Tracing"), SpectraRtConfig.Rt.ENABLED.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("Master toggle for Ray Tracing. When off, Upscaling & Frame Gen still work!"))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.ENABLED.set(v))
                .build());

        core.addEntry(entryBuilder.startEnumSelector(
                        Component.literal("Render Mode"), SpectraRtConfig.RenderTier.class, SpectraRtConfig.Rt.RENDER_TIER.value())
                .setDefaultValue(SpectraRtConfig.RenderTier.FULL_PATH_TRACING)
                .setTooltip(Component.literal("Select rendering pipeline: Vanilla + DLSS 2 (Max FPS, raster only), Hybrid Ray Tracing (2x-4x FPS with RT shadows & reflections), or Full Path Tracing (Max quality)."))
                .setEnumNameProvider(e -> Component.literal(switch ((SpectraRtConfig.RenderTier) e) {
                    case VANILLA_RASTER -> "Vanilla + DLSS (Raster Only)";
                    case SOFTWARE_RT -> "Software RT (Iris-style SSGI & GTAO)";
                    case HYBRID_RT -> "Hardware RT (Hybrid 2x-4x FPS)";
                    case FULL_PATH_TRACING -> "Path Tracing (Full Monte Carlo)";
                }))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.RENDER_TIER.set(v))
                .build());

        SubCategoryBuilder hybridSub = entryBuilder.startSubCategory(Component.literal("Hybrid Ray Tracing Options"));
        hybridSub.add(entryBuilder.startBooleanToggle(
                        Component.literal("RT Direct Sun & Block Shadows"), SpectraRtConfig.Rt.HybridRt.RT_SHADOWS.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("Traces physically correct, crisp contact shadow rays towards the sun/moon and held light sources in Hybrid RT mode."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.HybridRt.RT_SHADOWS.set(v))
                .build());
        hybridSub.add(entryBuilder.startBooleanToggle(
                        Component.literal("RT Specular Reflections (Water & Glass)"), SpectraRtConfig.Rt.HybridRt.RT_REFLECTIONS.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("Traces real-time reflection rays on water bodies, glass panes, ice, and smooth surfaces in Hybrid RT mode."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.HybridRt.RT_REFLECTIONS.set(v))
                .build());
        hybridSub.add(entryBuilder.startBooleanToggle(
                        Component.literal("RT Ambient Occlusion (RTAO)"), SpectraRtConfig.Rt.HybridRt.RT_AO.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("Applies fast ray-traced contact shadows in crevices, corners, and under foliage in Hybrid RT mode."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.HybridRt.RT_AO.set(v))
                .build());
        hybridSub.add(entryBuilder.startBooleanToggle(
                        Component.literal("Water Refractions & Caustics"), SpectraRtConfig.Rt.HybridRt.REFRACTIONS.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("Enables physical ray-traced water surface refractions and underwater caustics in Hybrid RT mode."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.HybridRt.REFRACTIONS.set(v))
                .build());
        core.addEntry(hybridSub.build());

        core.addEntry(entryBuilder.startEnumSelector(
                        Component.literal("Rendering Backend"), SpectraRtConfig.BackendMode.class, SpectraRtConfig.Rt.Backend.MODE.value())
                .setDefaultValue(SpectraRtConfig.BackendMode.HARDWARE_RT)
                .setEnumNameProvider(e -> Component.literal(switch ((SpectraRtConfig.BackendMode) e) {
                    case HARDWARE_RT -> "Hardware RT (Vulkan Ray Tracing Pipeline)";
                    case SOFTWARE_COMPUTE -> "Software / Compute (Voxel & SSGI)";
                }))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Backend.MODE.set(v))
                .build());

        core.addEntry(entryBuilder.startIntSlider(
                        Component.literal("Worker Threads"), SpectraRtConfig.Rt.WORKER_THREADS.get(), 1, 32)
                .setDefaultValue(1)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.WORKER_THREADS.set(v))
                .build());

        core.addEntry(entryBuilder.startIntSlider(
                        Component.literal("Samples Per Pixel (SPP)"), SpectraRtConfig.Rt.Composite.SPP.get(), 1, 8)
                .setDefaultValue(1)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Composite.SPP.set(v))
                .build());

        core.addEntry(entryBuilder.startIntSlider(
                        Component.literal("Max Bounces"), SpectraRtConfig.Rt.Composite.MAX_BOUNCES.get(), 2, 8)
                .setDefaultValue(4)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Composite.MAX_BOUNCES.set(v))
                .build());

        core.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Blurry UI Background (Acrylic)"), SpectraRtConfig.Rt.Ui.BLURRY_BACKGROUND.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("Toggles frosted glass / blur behind settings menus."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Ui.BLURRY_BACKGROUND.set(v))
                .build());

        core.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Enable Opacity Micro-Maps (OMM)"), SpectraRtConfig.Rt.Omm.ENABLED.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("Hardware-accelerated micro-triangles for leaves and foliage using VK_EXT_opacity_micromap. Cuts Any-Hit invocations on NVIDIA RTX 40 and RTX 50 GPUs."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Omm.ENABLED.set(v))
                .build());

        core.addEntry(entryBuilder.startIntSlider(
                        Component.literal("OMM Subdivision Level"), SpectraRtConfig.Rt.Omm.SUBDIVISION.get(), 0, 4)
                .setDefaultValue(1)
                .setTooltip(Component.literal("Subdivision depth for opacity micro-grids per triangle (1 = 4 micro-tris, 2 = 16 micro-tris)."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Omm.SUBDIVISION.set(v))
                .build());

        // ── 2. Upscaling & Frame Generation ─────────────────────────────
        ConfigCategory upscaling = builder.getOrCreateCategory(Component.literal("Upscaling & Frame Gen"));

        upscaling.addEntry(entryBuilder.startEnumSelector(
                        Component.literal("Upscaler Mode"), SpectraRtConfig.UpscalerMode.class, SpectraRtConfig.Rt.Upscale.MODE.value())
                .setDefaultValue(SpectraRtConfig.UpscalerMode.AUTO)
                .setEnumNameProvider(e -> Component.literal(switch ((SpectraRtConfig.UpscalerMode) e) {
                    case AUTO -> "Auto (Optimal for GPU)";
                    case TAAU -> "TAAU (Temporal Anti-Aliasing Upsample)";
                    case FSR2 -> "AMD FSR 2 (FidelityFX Super Resolution 2)";
                    case DLSS_SR -> "NVIDIA DLSS Super Resolution";
                    case FSR1 -> "AMD FSR 1 (Spatial)";
                    case OFF -> "Off (Native 1:1 Render)";
                }))
                .setSaveConsumer(v -> {
                    SpectraRtConfig.Rt.Upscale.MODE.set(v);
                    if (v == SpectraRtConfig.UpscalerMode.DLSS_SR || v == SpectraRtConfig.UpscalerMode.AUTO) {
                        SpectraRtConfig.Rt.DlssRr.MODE.set(SpectraRtConfig.Upscaler.DLSS);
                    } else if (v == SpectraRtConfig.UpscalerMode.FSR2 || v == SpectraRtConfig.UpscalerMode.TAAU) {
                        SpectraRtConfig.Rt.DlssRr.MODE.set(SpectraRtConfig.Upscaler.FSR_2);
                    } else if (v == SpectraRtConfig.UpscalerMode.FSR1) {
                        SpectraRtConfig.Rt.DlssRr.MODE.set(SpectraRtConfig.Upscaler.FSR_1);
                    } else if (v == SpectraRtConfig.UpscalerMode.OFF) {
                        SpectraRtConfig.Rt.DlssRr.MODE.set(SpectraRtConfig.Upscaler.OFF);
                    }
                })
                .build());

        upscaling.addEntry(entryBuilder.startIntSlider(
                        Component.literal("Upscaler Quality"), SpectraRtConfig.Rt.Upscale.QUALITY.get(), 0, 4)
                .setDefaultValue(1)
                .setTextGetter(idx -> Component.literal(switch (idx) {
                    case 0 -> "Native (1.0x)";
                    case 1 -> "Quality (1.5x)";
                    case 2 -> "Balanced (1.7x)";
                    case 3 -> "Performance (2.0x)";
                    case 4 -> "Ultra Performance (3.0x)";
                    default -> "Quality " + idx;
                }))
                .setRequirement(() -> SpectraRtConfig.Rt.Upscale.MODE.value() != SpectraRtConfig.UpscalerMode.OFF)
                .setSaveConsumer(v -> {
                    SpectraRtConfig.Rt.Upscale.QUALITY.set(v);
                    SpectraRtConfig.Rt.DlssRr.QUALITY.set(SpectraRtConfig.Rt.Upscale.toNgxQuality(v));
                })
                .build());

        upscaling.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Sharpening (AMD RCAS / CAS)"), SpectraRtConfig.Rt.Upscale.SHARPEN.value())
                .setDefaultValue(true)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Upscale.SHARPEN.set(v))
                .build());

        upscaling.addEntry(entryBuilder.startIntSlider(
                        Component.literal("Sharpness"), (int)(SpectraRtConfig.Rt.Upscale.SHARPNESS.get() * 100), 0, 100)
                .setDefaultValue(50)
                .setTextGetter(val -> Component.literal(val + "%"))
                .setRequirement(() -> SpectraRtConfig.Rt.Upscale.SHARPEN.value())
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Upscale.SHARPNESS.set(v / 100.0f))
                .build());

        List<Integer> dlssSteps = SpectraRtConfig.Rt.DlssRr.QUALITY_STEPS;
        int currentDlssIdx = dlssSteps.indexOf(SpectraRtConfig.Rt.DlssRr.QUALITY.get());
        if (currentDlssIdx < 0) currentDlssIdx = 1;

        upscaling.addEntry(entryBuilder.startIntSlider(
                        Component.literal("DLSS Quality (NVIDIA)"), currentDlssIdx, 0, dlssSteps.size() - 1)
                .setDefaultValue(1)
                .setTextGetter(idx -> Component.literal(
                        idx >= 0 && idx < DLSS_QUALITY_LABELS.length ? DLSS_QUALITY_LABELS[idx] : "Unknown"))
                .setRequirement(() -> SpectraRtConfig.Rt.Upscale.MODE.value() == SpectraRtConfig.UpscalerMode.DLSS_SR || SpectraRtConfig.Rt.DlssRr.MODE.value() == SpectraRtConfig.Upscaler.DLSS)
                .setSaveConsumer(idx -> SpectraRtConfig.Rt.DlssRr.QUALITY.set(dlssSteps.get(idx)))
                .build());

        upscaling.addEntry(entryBuilder.startIntSlider(
                        Component.literal("DLSS Model Preset"), SpectraRtConfig.Rt.DlssRr.PRESET.get(), 0, 11)
                .setDefaultValue(0)
                .setTextGetter(preset -> Component.literal(switch (preset) {
                    case 0 -> "Default (CNN)";
                    case 11 -> "Preset K (Transformer)";
                    default -> "Preset " + (char) ('A' + (preset - 1));
                }))
                .setRequirement(() -> SpectraRtConfig.Rt.Upscale.MODE.value() == SpectraRtConfig.UpscalerMode.DLSS_SR || SpectraRtConfig.Rt.DlssRr.MODE.value() == SpectraRtConfig.Upscaler.DLSS)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.DlssRr.PRESET.set(v))
                .build());

        // Frame Generation sub-block
        upscaling.addEntry(entryBuilder.startEnumSelector(
                        Component.literal("Frame Generator"), SpectraRtConfig.FrameGenerator.class, SpectraRtConfig.Rt.Fg.MODE.value())
                .setDefaultValue(SpectraRtConfig.FrameGenerator.OFF)
                .setEnumNameProvider(e -> Component.literal(switch ((SpectraRtConfig.FrameGenerator) e) {
                    case OFF -> "OFF";
                    case AMD_FSR3 -> "AMD FSR 3 / Vulkan Motion FG";
                    case NVIDIA_DLSSG -> "NVIDIA DLSS Frame Generation";
                }))
                .setSaveConsumer(v -> {
                    if (SpectraRtConfig.Rt.Fg.MODE.value() != v) {
                        SpectraRtConfig.Rt.Fg.MODE.set(v);
                        SpectraRtConfig.Rt.Fg.ENABLED.set(v != SpectraRtConfig.FrameGenerator.OFF);
                        try {
                            Minecraft.getInstance().invalidateSurfaceConfiguration();
                        } catch (Throwable ignored) {}
                    }
                })
                .build());

        upscaling.addEntry(entryBuilder.startIntSlider(
                        Component.literal("Multi-Frame Count"), SpectraRtConfig.Rt.Fg.MULTI_FRAME_COUNT.get(), 1, 5)
                .setDefaultValue(1)
                .setTextGetter(count -> Component.literal(switch (count) {
                    case 1 -> "2x (1 generated)";
                    case 2 -> "3x (2 generated)";
                    case 3 -> "4x (3 generated)";
                    case 4 -> "5x (4 generated)";
                    case 5 -> "6x (5 generated)";
                    default -> (count + 1) + "x (" + count + " generated)";
                }))
                .setRequirement(() -> SpectraRtConfig.Rt.Fg.MODE.value() != SpectraRtConfig.FrameGenerator.OFF)
                .setSaveConsumer(v -> {
                    if (SpectraRtConfig.Rt.Fg.MULTI_FRAME_COUNT.value() != v) {
                        SpectraRtConfig.Rt.Fg.MULTI_FRAME_COUNT.set(v);
                        try {
                            Minecraft.getInstance().invalidateSurfaceConfiguration();
                        } catch (Throwable ignored) {}
                    }
                })
                .build());

        upscaling.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("NVIDIA Reflex"), SpectraRtConfig.Rt.Reflex.ENABLED.value())
                .setDefaultValue(false)
                .setRequirement(() -> SpectraRtConfig.Rt.Fg.MODE.value() != SpectraRtConfig.FrameGenerator.OFF)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Reflex.ENABLED.set(v))
                .build());

        upscaling.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Reflex Low-Latency Boost"), SpectraRtConfig.Rt.Reflex.LOW_LATENCY_BOOST.value())
                .setDefaultValue(false)
                .setRequirement(() -> SpectraRtConfig.Rt.Fg.MODE.value() != SpectraRtConfig.FrameGenerator.OFF && SpectraRtConfig.Rt.Reflex.ENABLED.value())
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Reflex.LOW_LATENCY_BOOST.set(v))
                .build());

        // ── 2b. Denoiser & Ray Reconstruction ──────────────────────────
        ConfigCategory denoisers = builder.getOrCreateCategory(Component.literal("Denoiser & Reconstruction"));

        denoisers.addEntry(entryBuilder.startEnumSelector(
                        Component.literal("Denoiser Mode"), SpectraRtConfig.DenoiserKind.class, SpectraRtConfig.Rt.Denoise.MODE.value())
                .setDefaultValue(SpectraRtConfig.DenoiserKind.AUTO)
                .setEnumNameProvider(e -> Component.literal(switch ((SpectraRtConfig.DenoiserKind) e) {
                    case AUTO -> "Auto (Best GPU Match)";
                    case DLSS_RR -> "NVIDIA DLSS Ray Reconstruction (RTX)";
                    case NRD -> "NRD ReBLUR (NVIDIA Real-Time Denoisers)";
                    case RELAX -> "NRD ReLAX (Fast Attention-based Denoiser)";
                    case FFX -> "AMD FidelityFX Denoiser (Vulkan Compute)";
                    case HYBRID -> "Hybrid Cascade (FFX + NRD Cascade)";
                    case BILATERAL -> "Cross-Bilateral (Edge-Preserving Compute)";
                    case OFF -> "Off (Raw Monte Carlo Rays)";
                }))
                .setTooltip(Component.literal("Selects the denoising algorithm for diffuse GI and specular reflections."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Denoise.MODE.set(v))
                .build());

        denoisers.addEntry(entryBuilder.startIntSlider(
                        Component.literal("NRD Max Accumulated Frames"), SpectraRtConfig.Rt.Denoise.NRD_MAX_ACCUMULATED_FRAMES.get(), 1, 63)
                .setDefaultValue(32)
                .setTooltip(Component.literal("Higher values provide greater stability and noise reduction in static scenes, while lower values reduce ghosting."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Denoise.NRD_MAX_ACCUMULATED_FRAMES.set(v))
                .build());

        denoisers.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("FFX Reflection Composite"), SpectraRtConfig.Rt.Denoise.FFX_REFLECTION_COMPOSITE.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("Composites denoised specular reflections back with diffuse irradiance."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Denoise.FFX_REFLECTION_COMPOSITE.set(v))
                .build());

        denoisers.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("NRD Residual Bilateral Filter"), SpectraRtConfig.Rt.Denoise.NRD_RESIDUAL_BILATERAL.value())
                .setDefaultValue(false)
                .setTooltip(Component.literal("Applies an extra cross-bilateral pass to clean up residual high-frequency NRD variance."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Denoise.NRD_RESIDUAL_BILATERAL.set(v))
                .build());

        denoisers.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("AMD FidelityFX Residual Filter"), SpectraRtConfig.Rt.Denoise.AMD_FIDELITY_FX_RESIDUAL.value())
                .setDefaultValue(true)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Denoise.AMD_FIDELITY_FX_RESIDUAL.set(v))
                .build());

        // ── 3. PBR & Materials ──────────────────────────────────────────
        ConfigCategory pbr = builder.getOrCreateCategory(Component.literal("PBR & Materials"));

        pbr.addEntry(entryBuilder.startEnumSelector(
                        Component.literal("PBR Mode"), SpectraRtConfig.PbrMode.class, SpectraRtConfig.Rt.Pbr.MODE.value())
                .setDefaultValue(SpectraRtConfig.PbrMode.INTEGRATED_AUTO)
                .setEnumNameProvider(e -> Component.literal(switch ((SpectraRtConfig.PbrMode) e) {
                    case INTEGRATED_AUTO -> "Integrated PBR (Auto Vanilla Materials & Bump Relief)";
                    case RESOURCE_PACK -> "Resource Pack (LabPBR / OldPBR textures)";
                    case DISABLED -> "Disabled";
                }))
                .setTooltip(Component.literal("Integrated PBR automatically adds physical reflections, metallic surfaces (iron/gold/copper), smooth gloss, and 3D surface relief to all vanilla blocks without needing any texture pack."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Pbr.MODE.set(v))
                .build());

        pbr.addEntry(entryBuilder.startEnumSelector(
                        Component.literal("PBR Texture Format"), SpectraRtConfig.PbrFormat.class, SpectraRtConfig.Rt.Pbr.FORMAT.value())
                .setDefaultValue(SpectraRtConfig.PbrFormat.AUTO_DETECT)
                .setEnumNameProvider(e -> Component.literal(switch ((SpectraRtConfig.PbrFormat) e) {
                    case AUTO_DETECT -> "Auto-Detect";
                    case LAB_PBR_1_3 -> "LabPBR 1.3 (Standard)";
                    case OLD_PBR_SEUS -> "OldPBR / SEUS";
                }))
                .setTooltip(Component.literal("Texture encoding format for external PBR resource packs."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Pbr.FORMAT.set(v))
                .build());

        pbr.addEntry(entryBuilder.startIntSlider(
                        Component.literal("Roughness Scale"), (int)(SpectraRtConfig.Rt.Pbr.ROUGHNESS_SCALE.get() * 100), 0, 200)
                .setDefaultValue(100)
                .setTextGetter(val -> Component.literal(val + "%"))
                .setTooltip(Component.literal("Scales surface roughness. Lower values make reflections sharper and more glossy."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Pbr.ROUGHNESS_SCALE.set(v / 100.0f))
                .build());

        pbr.addEntry(entryBuilder.startIntSlider(
                        Component.literal("Specular & Reflection Strength"), (int)(SpectraRtConfig.Rt.Pbr.SPECULAR_STRENGTH.get() * 100), 0, 200)
                .setDefaultValue(100)
                .setTextGetter(val -> Component.literal(val + "%"))
                .setTooltip(Component.literal("Controls the intensity and brightness of raytraced specular reflections."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Pbr.SPECULAR_STRENGTH.set(v / 100.0f))
                .build());

        pbr.addEntry(entryBuilder.startIntSlider(
                        Component.literal("Metallic Reflection Boost"), (int)(SpectraRtConfig.Rt.Pbr.METALLIC_BOOST.get() * 100), 50, 200)
                .setDefaultValue(100)
                .setTextGetter(val -> Component.literal(val + "%"))
                .setTooltip(Component.literal("Boosts colored metallic reflections on iron, gold, copper, and netherite."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Pbr.METALLIC_BOOST.set(v / 100.0f))
                .build());

        pbr.addEntry(entryBuilder.startIntSlider(
                        Component.literal("Normal Map Bump Intensity"), (int)(SpectraRtConfig.Rt.Pbr.NORMAL_MAP_INTENSITY.get() * 100), 0, 200)
                .setDefaultValue(100)
                .setTextGetter(val -> Component.literal(val + "%"))
                .setTooltip(Component.literal("Controls the depth and sharpness of normal map surface bumps and relief."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Pbr.NORMAL_MAP_INTENSITY.set(v / 100.0f))
                .build());

        pbr.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Integrated Normal Relief (Sobel)"), SpectraRtConfig.Rt.Pbr.INTEGRATED_NORMALS.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("Generates authentic 3D surface bumps from texture luminance when no normal map is authored."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Pbr.INTEGRATED_NORMALS.set(v))
                .build());

        pbr.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Parallax Occlusion Mapping (POM)"), SpectraRtConfig.Rt.Pbr.POM_ENABLED.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("Simulates true 3D geometric depth and displacement within textures."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Pbr.POM_ENABLED.set(v))
                .build());

        pbr.addEntry(entryBuilder.startIntSlider(
                        Component.literal("POM Depth"), (int)(SpectraRtConfig.Rt.Pbr.POM_DEPTH.get() * 100), 0, 100)
                .setDefaultValue(25)
                .setTextGetter(val -> Component.literal(val + "%"))
                .setRequirement(() -> SpectraRtConfig.Rt.Pbr.POM_ENABLED.value())
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Pbr.POM_DEPTH.set(v / 100.0f))
                .build());

        pbr.addEntry(entryBuilder.startIntSlider(
                        Component.literal("Emissive Light Multiplier"), (int)(SpectraRtConfig.Rt.Pbr.EMISSION_STRENGTH.get() * 100), 0, 500)
                .setDefaultValue(100)
                .setTextGetter(val -> Component.literal(val + "%"))
                .setTooltip(Component.literal("Scales the brightness of emissive block surfaces and glowing texture elements."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Pbr.EMISSION_STRENGTH.set(v / 100.0f))
                .build());

        pbr.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Subsurface Scattering (SSS)"), SpectraRtConfig.Rt.Pbr.SSS_ENABLED.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("Enables realistic translucent light diffusion through leaves, foliage, grass, and wax."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Pbr.SSS_ENABLED.set(v))
                .build());

        // ── 4. Global Illumination & Lighting ───────────────────────────
        ConfigCategory gi = builder.getOrCreateCategory(Component.literal("Lighting & GI"));

        gi.addEntry(entryBuilder.startEnumSelector(
                        Component.literal("GI Method"), SpectraRtConfig.GiMethod.class, SpectraRtConfig.Rt.Gi.METHOD.value())
                .setDefaultValue(SpectraRtConfig.GiMethod.RESTIR_HARDWARE)
                .setEnumNameProvider(e -> Component.literal(switch ((SpectraRtConfig.GiMethod) e) {
                    case RESTIR_HARDWARE -> "ReSTIR GI (Hardware Path Tracing)";
                    case VOGI -> "VOGI (Voxel Octree Global Illumination)";
                    case SSGI -> "Screen Space GI (SSGI)";
                    case VOXEL_GI -> "Voxel GI (3D Clipmap DDA)";
                    case LIGHT_PROBES -> "Light Probes / Irradiance Grid";
                    case OFF -> "Off (Direct Only)";
                }))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Gi.METHOD.set(v))
                .build());

        gi.addEntry(entryBuilder.startEnumSelector(
                        Component.literal("Ambient Occlusion (AO) Method"), SpectraRtConfig.AoMethod.class, SpectraRtConfig.Rt.Ao.METHOD.value())
                .setDefaultValue(SpectraRtConfig.AoMethod.HYBRID)
                .setEnumNameProvider(e -> Component.literal(switch ((SpectraRtConfig.AoMethod) e) {
                    case VANILLA_AO -> "Vanilla AO";
                    case SSAO -> "SSAO (Screen-Space AO)";
                    case HQ_SSAO -> "HQ SSAO (High-Quality)";
                    case GTAO -> "GTAO (Ground Truth Horizon AO)";
                    case SSRT -> "SSRT (Screen-Space Ray Traced AO)";
                    case RTAO -> "RTAO (Ray-Traced Geometry AO)";
                    case GTAO_SSAO -> "GTAO / SSAO (Screen-Space Horizon Scan)";
                    case VXAO -> "VXAO (Voxel Cone Occlusion)";
                    case HYBRID -> "Hybrid (RTAO + LabPBR Micro Texture AO)";
                    case MATERIAL_ONLY -> "Material Only (LabPBR Texture AO)";
                    case OFF -> "Off";
                }))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Ao.METHOD.set(v))
                .build());

        gi.addEntry(entryBuilder.startFloatField(
                        Component.literal("AO Radius (Meters)"), SpectraRtConfig.Rt.Ao.RADIUS.get())
                .setDefaultValue(1.5f)
                .setMin(0.2f)
                .setMax(5.0f)
                .setTooltip(Component.literal("Distance over which geometric ambient contact occlusion is calculated."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Ao.RADIUS.set(v))
                .build());

        gi.addEntry(entryBuilder.startIntSlider(
                        Component.literal("AO Sample Count"), SpectraRtConfig.Rt.Ao.SAMPLES.get(), 1, 8)
                .setDefaultValue(2)
                .setTooltip(Component.literal("Number of hemisphere visibility rays evaluated per surface point."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Ao.SAMPLES.set(v))
                .build());

        gi.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Neural Ray Radiance Cache (NRC)"), SpectraRtConfig.Rt.Gi.NRC_ENABLED.value())
                .setDefaultValue(false)
                .setTooltip(Component.literal("Neural radiance caching to predict 4-8 bounces with minimal ray queries."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Gi.NRC_ENABLED.set(v))
                .build());

        gi.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Multi-Bounce Colored Emissives"), SpectraRtConfig.Rt.Gi.MULTI_BOUNCE_COLORED.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("True colored photon propagation (e.g. Redstone + Lapis = Purple bounce)."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Gi.MULTI_BOUNCE_COLORED.set(v))
                .build());

        gi.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Colored Lighting"), SpectraRtConfig.Rt.Gi.COLORED_LIGHTS_ENABLED.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("Enables vibrant, realistic colored light emitted from blocks (Redstone, Lapis, Amethyst, Soul Fire, etc.)"))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Gi.COLORED_LIGHTS_ENABLED.set(v))
                .build());

        gi.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Stained Glass Light Transmission"), SpectraRtConfig.Rt.Gi.STAINED_GLASS_TRANSMISSION.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("Sun and torch light shining through colored stained glass projects vibrant colored light and tinted shadows."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Gi.STAINED_GLASS_TRANSMISSION.set(v))
                .build());

        gi.addEntry(entryBuilder.startFloatField(
                        Component.literal("Stained Glass Light Intensity"), SpectraRtConfig.Rt.Gi.STAINED_GLASS_INTENSITY.get())
                .setDefaultValue(1.0f)
                .setRequirement(() -> SpectraRtConfig.Rt.Gi.STAINED_GLASS_TRANSMISSION.value())
                .setTooltip(Component.literal("Brightness of colored light filtered through stained glass."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Gi.STAINED_GLASS_INTENSITY.set(v))
                .build());

        gi.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Glowing Redstone Blocks"), SpectraRtConfig.Rt.Gi.EMISSIVE_REDSTONE.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("Makes Redstone blocks and dust emit rich crimson red light."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Gi.EMISSIVE_REDSTONE.set(v))
                .build());

        gi.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Glowing Lapis Lazuli Blocks"), SpectraRtConfig.Rt.Gi.EMISSIVE_LAPIS.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("Makes Lapis Lazuli blocks emit mystical cobalt blue light."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Gi.EMISSIVE_LAPIS.set(v))
                .build());

        gi.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Glowing Amethyst Crystals"), SpectraRtConfig.Rt.Gi.EMISSIVE_AMETHYST.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("Makes Amethyst clusters and blocks emit glowing violet light."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Gi.EMISSIVE_AMETHYST.set(v))
                .build());

        gi.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Subsurface Scattering (SSS)"), SpectraRtConfig.Rt.Gi.SSS_ENABLED.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("Translucent sunlight penetration through leaves, plants, flowers, and vegetation."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Gi.SSS_ENABLED.set(v))
                .build());

        gi.addEntry(entryBuilder.startFloatField(
                        Component.literal("SSS Strength"), SpectraRtConfig.Rt.Gi.SSS_STRENGTH.get())
                .setDefaultValue(1.0f)
                .setRequirement(() -> SpectraRtConfig.Rt.Gi.SSS_ENABLED.value())
                .setTooltip(Component.literal("Controls the brightness of translucent backlighting through foliage."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Gi.SSS_STRENGTH.set(v))
                .build());

        gi.addEntry(entryBuilder.startFloatField(
                        Component.literal("Foliage Translucency"), SpectraRtConfig.Rt.Gi.FOLIAGE_TRANSLUCENCY.get())
                .setDefaultValue(0.7f)
                .setRequirement(() -> SpectraRtConfig.Rt.Gi.SSS_ENABLED.value())
                .setTooltip(Component.literal("Forward scattering ratio for botanical materials."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Gi.FOLIAGE_TRANSLUCENCY.set(v))
                .build());

        gi.addEntry(entryBuilder.startIntSlider(
                        Component.literal("SSGI Ray Count"), SpectraRtConfig.Rt.Gi.SSGI_RAY_COUNT.get(), 1, 32)
                .setDefaultValue(8)
                .setRequirement(() -> SpectraRtConfig.Rt.Gi.METHOD.value() == SpectraRtConfig.GiMethod.SSGI)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Gi.SSGI_RAY_COUNT.set(v))
                .build());

        gi.addEntry(entryBuilder.startIntSlider(
                        Component.literal("Direct Light RIS Candidates"), SpectraRtConfig.Rt.Lights.RIS_CANDIDATES.get(), 0, 64)
                .setDefaultValue(8)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Lights.RIS_CANDIDATES.set(v))
                .build());

        // ── 4. Atmosphere & Sky ────────────────────────────────────────
        ConfigCategory atmosphere = builder.getOrCreateCategory(Component.literal("Atmosphere & Sky"));

        atmosphere.addEntry(entryBuilder.startFloatField(
                        Component.literal("Rayleigh Scattering Strength"), SpectraRtConfig.Rt.Atmosphere.RAYLEIGH_STRENGTH.get())
                .setDefaultValue(1.0f)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Atmosphere.RAYLEIGH_STRENGTH.set(v))
                .build());

        atmosphere.addEntry(entryBuilder.startFloatField(
                        Component.literal("Mie Scattering Strength"), SpectraRtConfig.Rt.Atmosphere.MIE_STRENGTH.get())
                .setDefaultValue(1.0f)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Atmosphere.MIE_STRENGTH.set(v))
                .build());

        atmosphere.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Solar Limb Darkening"), SpectraRtConfig.Rt.Atmosphere.SUN_LIMB_DARKENING.value())
                .setDefaultValue(true)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Atmosphere.SUN_LIMB_DARKENING.set(v))
                .build());

        atmosphere.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("3D Phase-Lit Moon"), SpectraRtConfig.Rt.Atmosphere.MOON_PHASE_3D.value())
                .setDefaultValue(true)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Atmosphere.MOON_PHASE_3D.set(v))
                .build());

        atmosphere.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Deep Space Nebula"), SpectraRtConfig.Rt.Atmosphere.NEBULA_ENABLED.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("Cosmic dust and glowing interstellar gas visible at night."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Atmosphere.NEBULA_ENABLED.set(v))
                .build());

        atmosphere.addEntry(entryBuilder.startFloatField(
                        Component.literal("Nebula Intensity"), SpectraRtConfig.Rt.Atmosphere.NEBULA_INTENSITY.get())
                .setDefaultValue(1.0f)
                .setRequirement(() -> SpectraRtConfig.Rt.Atmosphere.NEBULA_ENABLED.value())
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Atmosphere.NEBULA_INTENSITY.set(v))
                .build());

        atmosphere.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Aurora Borealis (Polarlicht)"), SpectraRtConfig.Rt.Atmosphere.AURORA_ENABLED.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("Dynamic waving ribbons of light dancing in the night sky in cold and snowy biomes."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Atmosphere.AURORA_ENABLED.set(v))
                .build());

        atmosphere.addEntry(entryBuilder.startFloatField(
                        Component.literal("Aurora Intensity"), SpectraRtConfig.Rt.Atmosphere.AURORA_INTENSITY.get())
                .setDefaultValue(1.0f)
                .setRequirement(() -> SpectraRtConfig.Rt.Atmosphere.AURORA_ENABLED.value())
                .setTooltip(Component.literal("Brightness of the northern lights."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Atmosphere.AURORA_INTENSITY.set(v))
                .build());

        atmosphere.addEntry(entryBuilder.startFloatField(
                        Component.literal("Aurora Animation Speed"), SpectraRtConfig.Rt.Atmosphere.AURORA_SPEED.get())
                .setDefaultValue(1.0f)
                .setRequirement(() -> SpectraRtConfig.Rt.Atmosphere.AURORA_ENABLED.value())
                .setTooltip(Component.literal("Speed of the swaying atmospheric curtains."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Atmosphere.AURORA_SPEED.set(v))
                .build());

        // ── 5. Volumetric Clouds ───────────────────────────────────────
        ConfigCategory clouds = builder.getOrCreateCategory(Component.literal("Volumetric Clouds"));

        clouds.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Enable Volumetric Clouds"), SpectraRtConfig.Rt.Clouds.ENABLED.value())
                .setDefaultValue(true)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Clouds.ENABLED.set(v))
                .build());

        clouds.addEntry(entryBuilder.startEnumSelector(
                        Component.literal("Cloud Style"), SpectraRtConfig.CloudStyle.class, SpectraRtConfig.Rt.Clouds.STYLE.value())
                .setDefaultValue(SpectraRtConfig.CloudStyle.REALISTIC)
                .setEnumNameProvider(e -> Component.literal(switch ((SpectraRtConfig.CloudStyle) e) {
                    case REALISTIC -> "Realistic (Organic Multi-Layer Atmospheric Clouds)";
                    case BLOCKY -> "Blocky (SEUS PTGI-style Stepped Formations)";
                }))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Clouds.STYLE.set(v))
                .build());

        clouds.addEntry(entryBuilder.startIntSlider(
                        Component.literal("Quality (Raymarch Steps)"), SpectraRtConfig.Rt.Clouds.QUALITY.get(), 0, 2)
                .setDefaultValue(1)
                .setTextGetter(idx -> Component.literal(switch (idx) {
                    case 0 -> "Low";
                    case 1 -> "Medium";
                    case 2 -> "High";
                    default -> "Unknown";
                }))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Clouds.QUALITY.set(v))
                .build());

        clouds.addEntry(entryBuilder.startFloatField(
                        Component.literal("Coverage"), SpectraRtConfig.Rt.Clouds.COVERAGE.get())
                .setDefaultValue(0.52f)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Clouds.COVERAGE.set(v))
                .build());

        clouds.addEntry(entryBuilder.startFloatField(
                        Component.literal("Density"), SpectraRtConfig.Rt.Clouds.DENSITY.get())
                .setDefaultValue(1.0f)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Clouds.DENSITY.set(v))
                .build());

        clouds.addEntry(entryBuilder.startIntField(
                        Component.literal("Base Height"), SpectraRtConfig.Rt.Clouds.HEIGHT.get())
                .setDefaultValue(280)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Clouds.HEIGHT.set(v))
                .build());

        clouds.addEntry(entryBuilder.startFloatField(
                        Component.literal("Thickness"), SpectraRtConfig.Rt.Clouds.THICKNESS.get())
                .setDefaultValue(160.0f)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Clouds.THICKNESS.set(v.intValue()))
                .build());

        clouds.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Sunset / Golden Hour Shift"), SpectraRtConfig.Rt.Clouds.SUNSET_COLORING.value())
                .setDefaultValue(true)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Clouds.SUNSET_COLORING.set(v))
                .build());

        clouds.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Thunderstorm Darkening"), SpectraRtConfig.Rt.Clouds.STORM_DARKENING.value())
                .setDefaultValue(true)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Clouds.STORM_DARKENING.set(v))
                .build());

        clouds.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Cloud Shadows on World"), SpectraRtConfig.Rt.Clouds.TERRAIN_SHADOWS.value())
                .setDefaultValue(true)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Clouds.TERRAIN_SHADOWS.set(v))
                .build());

        // Realistic Subcategory
        SubCategoryBuilder realisticSub = entryBuilder.startSubCategory(Component.literal("Realistic Atmospheric Cloud Settings"));
        realisticSub.add(entryBuilder.startFloatField(
                        Component.literal("Powder Sugar Fluffiness"), SpectraRtConfig.Rt.Clouds.FLUFFINESS.get())
                .setDefaultValue(1.2f)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Clouds.FLUFFINESS.set(v))
                .build());
        realisticSub.add(entryBuilder.startFloatField(
                        Component.literal("Macro Scale"), SpectraRtConfig.Rt.Clouds.MACRO_SCALE.get())
                .setDefaultValue(1.0f)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Clouds.MACRO_SCALE.set(v))
                .build());
        realisticSub.add(entryBuilder.startFloatField(
                        Component.literal("Vertical Scale"), SpectraRtConfig.Rt.Clouds.VERTICAL_SCALE.get())
                .setDefaultValue(1.0f)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Clouds.VERTICAL_SCALE.set(v))
                .build());
        realisticSub.add(entryBuilder.startFloatField(
                        Component.literal("Sun Scattering Intensity"), SpectraRtConfig.Rt.Clouds.SUN_SCATTERING.get())
                .setDefaultValue(1.0f)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Clouds.SUN_SCATTERING.set(v))
                .build());
        realisticSub.add(entryBuilder.startFloatField(
                        Component.literal("Ambient Light Coupling"), SpectraRtConfig.Rt.Clouds.AMBIENT_LIGHT.get())
                .setDefaultValue(1.0f)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Clouds.AMBIENT_LIGHT.set(v))
                .build());
        clouds.addEntry(realisticSub.build());

        // Blocky Subcategory
        SubCategoryBuilder blockySub = entryBuilder.startSubCategory(Component.literal("SEUS PTGI Blocky Formation Settings"));
        blockySub.add(entryBuilder.startFloatField(
                        Component.literal("Block Formation Size"), SpectraRtConfig.Rt.Clouds.BLOCKY_VOXEL_SIZE.get())
                .setDefaultValue(16.0f)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Clouds.BLOCKY_VOXEL_SIZE.set(v))
                .build());
        blockySub.add(entryBuilder.startFloatField(
                        Component.literal("Edge Powder / Cotton"), SpectraRtConfig.Rt.Clouds.BLOCKY_POWDER.get())
                .setDefaultValue(1.2f)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Clouds.BLOCKY_POWDER.set(v))
                .build());
        blockySub.add(entryBuilder.startFloatField(
                        Component.literal("Edge Softness"), SpectraRtConfig.Rt.Clouds.BLOCKY_EDGE_SOFTNESS.get())
                .setDefaultValue(0.10f)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Clouds.BLOCKY_EDGE_SOFTNESS.set(v))
                .build());
        clouds.addEntry(blockySub.build());

        // ── 6. Volumetric Fog & God Rays ───────────────────────────────
        ConfigCategory fog = builder.getOrCreateCategory(Component.literal("Fog & Volumetric Light"));

        fog.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Enable Fog"), SpectraRtConfig.Rt.Fog.ENABLED.value())
                .setDefaultValue(true)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Fog.ENABLED.set(v))
                .build());

        fog.addEntry(entryBuilder.startFloatField(
                        Component.literal("Fog Density"), SpectraRtConfig.Rt.Fog.DENSITY.get())
                .setDefaultValue(9.856799e-4f)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Fog.DENSITY.set(v))
                .build());

        fog.addEntry(entryBuilder.startFloatField(
                        Component.literal("Height Falloff"), SpectraRtConfig.Rt.Fog.HEIGHT_FALLOFF.get())
                .setDefaultValue(0.04f)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Fog.HEIGHT_FALLOFF.set(v))
                .build());

        fog.addEntry(entryBuilder.startIntField(
                        Component.literal("Base Height"), SpectraRtConfig.Rt.Fog.BASE_HEIGHT.get())
                .setDefaultValue(56)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Fog.BASE_HEIGHT.set(v))
                .build());

        fog.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Volumetric Light / God Rays"), SpectraRtConfig.Rt.Fog.GOD_RAYS_ENABLED.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("Sun and moon light shafts streaming through the fog."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Fog.GOD_RAYS_ENABLED.set(v))
                .build());

        fog.addEntry(entryBuilder.startFloatField(
                        Component.literal("God Rays Intensity"), SpectraRtConfig.Rt.Fog.GOD_RAYS_INTENSITY.get())
                .setDefaultValue(1.0f)
                .setRequirement(() -> SpectraRtConfig.Rt.Fog.ENABLED.value())
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Fog.GOD_RAYS_INTENSITY.set(v))
                .build());

        // ── 7. Water & Oceans ──────────────────────────────────────────
        ConfigCategory water = builder.getOrCreateCategory(Component.literal("Water & Oceans"));

        water.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Water Waves"), SpectraRtConfig.Rt.Water.WAVES_ENABLED.value())
                .setDefaultValue(true)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Water.WAVES_ENABLED.set(v))
                .build());

        water.addEntry(entryBuilder.startFloatField(
                        Component.literal("Wave Height"), SpectraRtConfig.Rt.Water.WAVE_HEIGHT.get())
                .setDefaultValue(1.0f)
                .setRequirement(() -> SpectraRtConfig.Rt.Water.WAVES_ENABLED.value())
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Water.WAVE_HEIGHT.set(v))
                .build());

        water.addEntry(entryBuilder.startFloatField(
                        Component.literal("Wave Speed"), SpectraRtConfig.Rt.Water.WAVE_SPEED.get())
                .setDefaultValue(1.0f)
                .setRequirement(() -> SpectraRtConfig.Rt.Water.WAVES_ENABLED.value())
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Water.WAVE_SPEED.set(v))
                .build());

        water.addEntry(entryBuilder.startFloatField(
                        Component.literal("Water Clarity / Transparency"), SpectraRtConfig.Rt.Water.CLARITY.get())
                .setDefaultValue(0.85f)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Water.CLARITY.set(v))
                .build());

        water.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Snellius Refraction"), SpectraRtConfig.Rt.Water.REFRACTION_ENABLED.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("Physical light bending distorting the underwater scene."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Water.REFRACTION_ENABLED.set(v))
                .build());

        water.addEntry(entryBuilder.startFloatField(
                        Component.literal("Underwater Fog Density"), SpectraRtConfig.Rt.Water.UNDERWATER_FOG_DENSITY.get())
                .setDefaultValue(0.08f)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Water.UNDERWATER_FOG_DENSITY.set(v))
                .build());

        water.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Dynamic Water Caustics"), SpectraRtConfig.Rt.Water.CAUSTICS_ENABLED.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("Dancing underwater light patterns on sand, stone, and entities."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Water.CAUSTICS_ENABLED.set(v))
                .build());

        water.addEntry(entryBuilder.startFloatField(
                        Component.literal("Caustics Brightness"), SpectraRtConfig.Rt.Water.CAUSTICS_BRIGHTNESS.get())
                .setDefaultValue(1.0f)
                .setRequirement(() -> SpectraRtConfig.Rt.Water.CAUSTICS_ENABLED.value())
                .setTooltip(Component.literal("Intensity multiplier for dynamic underwater caustics."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Water.CAUSTICS_BRIGHTNESS.set(v))
                .build());

        water.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Underwater Volumetric God Rays"), SpectraRtConfig.Rt.Water.UNDERWATER_GODRAYS.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("Volumetric sunbeams refracting through waves and shimmering through underwater fog."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Water.UNDERWATER_GODRAYS.set(v))
                .build());

        // ── 8. Post-Processing ─────────────────────────────────────────
        ConfigCategory post = builder.getOrCreateCategory(Component.literal("Post-Processing"));

        post.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Bloom (Dual-Filter Pyramid)"), SpectraRtConfig.Rt.PostProcess.BLOOM_ENABLED.value())
                .setDefaultValue(true)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.PostProcess.BLOOM_ENABLED.set(v))
                .build());

        post.addEntry(entryBuilder.startFloatField(
                        Component.literal("Bloom Threshold"), SpectraRtConfig.Rt.PostProcess.BLOOM_THRESHOLD.get())
                .setDefaultValue(1.0f)
                .setRequirement(() -> SpectraRtConfig.Rt.PostProcess.BLOOM_ENABLED.value())
                .setSaveConsumer(v -> SpectraRtConfig.Rt.PostProcess.BLOOM_THRESHOLD.set(v))
                .build());

        post.addEntry(entryBuilder.startFloatField(
                        Component.literal("Bloom Intensity"), SpectraRtConfig.Rt.PostProcess.BLOOM_INTENSITY.get())
                .setDefaultValue(0.15f)
                .setRequirement(() -> SpectraRtConfig.Rt.PostProcess.BLOOM_ENABLED.value())
                .setSaveConsumer(v -> SpectraRtConfig.Rt.PostProcess.BLOOM_INTENSITY.set(v))
                .build());

        post.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Lens Flare"), SpectraRtConfig.Rt.PostProcess.LENS_FLARE_ENABLED.value())
                .setDefaultValue(true)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.PostProcess.LENS_FLARE_ENABLED.set(v))
                .build());

        post.addEntry(entryBuilder.startFloatField(
                        Component.literal("Lens Flare Intensity"), SpectraRtConfig.Rt.PostProcess.LENS_FLARE_INTENSITY.get())
                .setDefaultValue(0.5f)
                .setRequirement(() -> SpectraRtConfig.Rt.PostProcess.LENS_FLARE_ENABLED.value())
                .setSaveConsumer(v -> SpectraRtConfig.Rt.PostProcess.LENS_FLARE_INTENSITY.set(v))
                .build());

        post.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Depth of Field (Bokeh)"), SpectraRtConfig.Rt.PostProcess.DOF_ENABLED.value())
                .setDefaultValue(false)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.PostProcess.DOF_ENABLED.set(v))
                .build());

        post.addEntry(entryBuilder.startFloatField(
                        Component.literal("DoF Focus Distance"), SpectraRtConfig.Rt.PostProcess.DOF_FOCUS_DISTANCE.get())
                .setDefaultValue(5.0f)
                .setRequirement(() -> SpectraRtConfig.Rt.PostProcess.DOF_ENABLED.value())
                .setSaveConsumer(v -> SpectraRtConfig.Rt.PostProcess.DOF_FOCUS_DISTANCE.set(v))
                .build());

        post.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Motion Blur"), SpectraRtConfig.Rt.PostProcess.MOTION_BLUR_ENABLED.value())
                .setDefaultValue(false)
                .setTooltip(Component.literal("Cinematic velocity-based motion blur sampled using pixel motion vectors."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.PostProcess.MOTION_BLUR_ENABLED.set(v))
                .build());

        post.addEntry(entryBuilder.startFloatField(
                        Component.literal("Motion Blur Strength"), SpectraRtConfig.Rt.PostProcess.MOTION_BLUR_STRENGTH.get())
                .setDefaultValue(0.5f)
                .setRequirement(() -> SpectraRtConfig.Rt.PostProcess.MOTION_BLUR_ENABLED.value())
                .setTooltip(Component.literal("Shutter speed multiplier for motion blur length."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.PostProcess.MOTION_BLUR_STRENGTH.set(v))
                .build());

        post.addEntry(entryBuilder.startIntSlider(
                        Component.literal("Motion Blur Quality (Samples)"), SpectraRtConfig.Rt.PostProcess.MOTION_BLUR_SAMPLES.get(), 4, 16)
                .setDefaultValue(8)
                .setRequirement(() -> SpectraRtConfig.Rt.PostProcess.MOTION_BLUR_ENABLED.value())
                .setTooltip(Component.literal("Number of directional samples along the velocity vector."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.PostProcess.MOTION_BLUR_SAMPLES.set(v))
                .build());

        post.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Vignette"), SpectraRtConfig.Rt.PostProcess.VIGNETTE_ENABLED.value())
                .setDefaultValue(true)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.PostProcess.VIGNETTE_ENABLED.set(v))
                .build());

        post.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Chromatic Aberration"), SpectraRtConfig.Rt.PostProcess.CHROMATIC_ABERRATION_ENABLED.value())
                .setDefaultValue(false)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.PostProcess.CHROMATIC_ABERRATION_ENABLED.set(v))
                .build());

        // ── 9. Color & Tonemapping ─────────────────────────────────────
        ConfigCategory color = builder.getOrCreateCategory(Component.literal("Color & Tonemapping"));

        color.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Auto Exposure (Dynamic Adaptation)"), SpectraRtConfig.Rt.Exposure.AUTO_ENABLED.value())
                .setDefaultValue(true)
                .setTooltip(Component.literal("When enabled, the camera dynamically adapts to dark caves and bright daylight. When disabled, exposure is locked to a fixed/static brightness."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Exposure.AUTO_ENABLED.set(v))
                .build());

        color.addEntry(entryBuilder.startFloatField(
                        Component.literal("Fixed Exposure (EV)"), SpectraRtConfig.Rt.Exposure.MANUAL_EV.get())
                .setDefaultValue(13.5f)
                .setRequirement(() -> !SpectraRtConfig.Rt.Exposure.AUTO_ENABLED.value())
                .setTooltip(Component.literal("Sets fixed camera exposure when Auto Exposure is OFF. 14.0 EV = Bright Sun, 12.0 EV = Daylight, 9.0 EV = Sunset, 4.0 EV = Caves/Torches."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Exposure.MANUAL_EV.set(v))
                .build());

        color.addEntry(entryBuilder.startFloatField(
                        Component.literal("Exposure Bias / Offset (EV)"), SpectraRtConfig.Rt.Exposure.EV_BIAS.get())
                .setDefaultValue(0.0f)
                .setRequirement(() -> SpectraRtConfig.Rt.Exposure.AUTO_ENABLED.value())
                .setTooltip(Component.literal("Fine-tune overall exposure brightness in EV units when Auto Exposure is ON."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Exposure.EV_BIAS.set(v))
                .build());

        color.addEntry(entryBuilder.startFloatField(
                        Component.literal("Exposure Adaptation Speed"), SpectraRtConfig.Rt.Exposure.ADAPT_SPEED.get())
                .setDefaultValue(1.0f)
                .setRequirement(() -> SpectraRtConfig.Rt.Exposure.AUTO_ENABLED.value())
                .setTooltip(Component.literal("How smoothly camera exposure transitions when moving between dark and bright areas."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Exposure.ADAPT_SPEED.set(v))
                .build());

        color.addEntry(entryBuilder.startEnumSelector(
                        Component.literal("Tonemap Operator"), SpectraRtConfig.Tonemapper.class, SpectraRtConfig.Rt.ColorGrading.TONEMAPPER.value())
                .setDefaultValue(SpectraRtConfig.Tonemapper.AGX_PUNCHY)
                .setEnumNameProvider(e -> Component.literal(switch ((SpectraRtConfig.Tonemapper) e) {
                    case AGX_PUNCHY -> "AgX (Punchy Look)";
                    case AGX_BASE -> "AgX (Base / Film Standard)";
                    case ACES_FULL -> "ACES (Full RRT+ODT)";
                    case ACES_LITE -> "ACES Lite";
                    case REINHARD -> "Reinhard (Extended)";
                    case UNREAL_ENGINE -> "Unreal Engine 4/5 Film";
                    case SEUS -> "SEUS / Atmospheric";
                    case KHRONOS_NEUTRAL -> "Khronos PBR Neutral";
                    case FILMIC_HABLE -> "Filmic (Hable / Uncharted 2)";
                    case LOTTES_AMD -> "Lottes (AMD FidelityFX)";
                }))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.ColorGrading.TONEMAPPER.set(v))
                .build());

        color.addEntry(entryBuilder.startFloatField(
                        Component.literal("Contrast"), SpectraRtConfig.Rt.ColorGrading.CONTRAST.get())
                .setDefaultValue(1.0f)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.ColorGrading.CONTRAST.set(v))
                .build());

        color.addEntry(entryBuilder.startFloatField(
                        Component.literal("Saturation"), SpectraRtConfig.Rt.ColorGrading.SATURATION.get())
                .setDefaultValue(1.0f)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.ColorGrading.SATURATION.set(v))
                .build());

        color.addEntry(entryBuilder.startFloatField(
                        Component.literal("Brightness"), SpectraRtConfig.Rt.ColorGrading.BRIGHTNESS.get())
                .setDefaultValue(1.0f)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.ColorGrading.BRIGHTNESS.set(v))
                .build());

        color.addEntry(entryBuilder.startFloatField(
                        Component.literal("Color Temperature (K)"), SpectraRtConfig.Rt.ColorGrading.COLOR_TEMPERATURE.get())
                .setDefaultValue(6500.0f)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.ColorGrading.COLOR_TEMPERATURE.set(v))
                .build());

        color.addEntry(entryBuilder.startFloatField(
                        Component.literal("Gamma"), SpectraRtConfig.Rt.Tonemap.GAMMA.get())
                .setDefaultValue(1.0f)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Tonemap.GAMMA.set(v))
                .build());

        color.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Enable HDR Output"), SpectraRtConfig.Rt.Hdr.ENABLED.value())
                .setDefaultValue(false)
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Hdr.ENABLED.set(v))
                .build());

        List<Integer> nitSteps = SpectraRtConfig.Rt.Hdr.PEAK_NITS_STEPS;
        int currentNitIdx = nitSteps.indexOf(Math.round(SpectraRtConfig.Rt.Hdr.PEAK_NITS.get()));
        if (currentNitIdx < 0) currentNitIdx = 1;

        color.addEntry(entryBuilder.startIntSlider(
                        Component.literal("Peak Brightness (Nits)"), currentNitIdx, 0, nitSteps.size() - 1)
                .setDefaultValue(1)
                .setTextGetter(idx -> Component.literal(
                        idx >= 0 && idx < nitSteps.size() ? nitSteps.get(idx) + " nits" : "Unknown"))
                .setRequirement(() -> SpectraRtConfig.Rt.Hdr.ENABLED.value())
                .setSaveConsumer(idx -> SpectraRtConfig.Rt.Hdr.PEAK_NITS.set(nitSteps.get(idx)))
                .build());

        // ── 11. Diagnostics & Debugging ────────────────────────────────
        ConfigCategory debugCat = builder.getOrCreateCategory(Component.literal("Diagnostics & Debug"));

        debugCat.addEntry(entryBuilder.startIntSlider(
                        Component.literal("Debug View Mode"), SpectraRtConfig.Rt.Composite.DEBUG_VIEW.get(), 0, 9)
                .setDefaultValue(0)
                .setTextGetter(v -> Component.literal(switch (v) {
                    case 0 -> "0: Off (Normal Image)";
                    case 1 -> "1: Geometry Normals";
                    case 2 -> "2: Diffuse Albedo";
                    case 3 -> "3: Depth Buffer";
                    case 4 -> "4: Surface Roughness";
                    case 5 -> "5: Motion Vectors (Optical Flow HSV)";
                    case 6 -> "6: Specular Albedo";
                    case 7 -> "7: Specular / Reflection Motion (HSV)";
                    case 8 -> "8: Exposure False Color (EV Stops)";
                    case 9 -> "9: Metering Weights (Center + Sky/Emissive)";
                    default -> "Mode " + v;
                }))
                .setTooltip(Component.literal("Inspects raw G-Buffer attributes and guide buffers: Normals, Albedo, Depth, Roughness, Motion Vectors (Optical Flow HSV), Specular Motion, Exposure False Color, or Metering Weights."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.Composite.DEBUG_VIEW.set(v))
                .build());

        debugCat.addEntry(entryBuilder.startBooleanToggle(
                        Component.literal("Frame Performance Stats Overlay"), SpectraRtConfig.Rt.FrameStats.ENABLED.value())
                .setDefaultValue(false)
                .setTooltip(Component.literal("Displays detailed microsecond GPU and CPU pipeline timings on screen."))
                .setSaveConsumer(v -> SpectraRtConfig.Rt.FrameStats.ENABLED.set(v))
                .build());

        return builder.build();
    }
}
