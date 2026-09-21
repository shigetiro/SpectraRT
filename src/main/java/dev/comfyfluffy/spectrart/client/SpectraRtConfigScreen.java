package dev.comfyfluffy.spectrart.client;

import dev.comfyfluffy.spectrart.SpectraRtConfig;
import dev.comfyfluffy.spectrart.SpectraRtMod;
import dev.isxander.yacl3.api.*;
import dev.isxander.yacl3.api.controller.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class SpectraRtConfigScreen {

    public static Screen buildScreen(Screen parent) {
        return new dev.comfyfluffy.spectrart.client.gui.SpectraRtCustomSettingsScreen(parent);
    }

    public static Screen buildYaclScreen(Screen parent) {
        YetAnotherConfigLib.Builder builder = YetAnotherConfigLib.createBuilder()
                .title(Component.literal("SpectraRT Shader Options"))
                .save(() -> {
                    SpectraRtConfig.save();
                    if (Minecraft.getInstance().levelRenderer != null) {
                        dev.comfyfluffy.spectrart.rt.terrain.RtTerrain.requestFullClear();
                    }
                    SpectraRtMod.LOGGER.info("[SpectraRT] Shader settings applied & saved via YACL!");
                });

        // ── 1. Core & Backend ──────────────────────────────────────────
        ConfigCategory.Builder core = ConfigCategory.createBuilder()
                .name(Component.literal("Core & Backend"))
                .tooltip(Component.literal("Core ray tracing engine and rendering backend"));

        OptionGroup.Builder coreGroup = OptionGroup.createBuilder()
                .name(Component.literal("General Engine"))
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Enable Ray Tracing"))
                        .description(OptionDescription.of(Component.literal("Master toggle for SpectraRT's real-time hardware ray tracing and path tracing engine.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.ENABLED::value, SpectraRtConfig.Rt.ENABLED::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<SpectraRtConfig.RenderTier>createBuilder()
                        .name(Component.literal("Render Mode"))
                        .description(OptionDescription.of(Component.literal("Select rendering pipeline: Vanilla + DLSS 2 (Max FPS, raster only), Hybrid Ray Tracing (2x-4x FPS with RT shadows & reflections), or Full Path Tracing (Max quality).")))
                        .binding(Binding.generic(SpectraRtConfig.RenderTier.FULL_PATH_TRACING, SpectraRtConfig.Rt.RENDER_TIER::value, SpectraRtConfig.Rt.RENDER_TIER::set))
                        .controller(opt -> EnumControllerBuilder.create(opt)
                                .enumClass(SpectraRtConfig.RenderTier.class)
                                .formatValue(e -> Component.literal(switch (e) {
                                    case VANILLA_RASTER -> "Vanilla + DLSS (Raster Only)";
                                    case SOFTWARE_RT -> "Software RT (Iris-style SSGI & GTAO)";
                                    case HYBRID_RT -> "Hardware RT (Hybrid 2x-4x FPS)";
                                    case FULL_PATH_TRACING -> "Path Tracing (Full Monte Carlo)";
                                })))
                        .build())
                .option(Option.<Integer>createBuilder()
                        .name(Component.literal("Samples Per Pixel (SPP)"))
                        .description(OptionDescription.of(Component.literal("Number of Monte Carlo path tracing rays traced per pixel per frame. 1 SPP is the standard for real-time 60+ FPS gameplay. 2-8 SPP gives ultra-clean denoised ray detail for screenshots at lower framerates.")))
                        .binding(Binding.generic(1, SpectraRtConfig.Rt.Composite.SPP::get, SpectraRtConfig.Rt.Composite.SPP::set))
                        .controller(opt -> IntegerSliderControllerBuilder.create(opt).range(1, 8).step(1))
                        .build())
                .option(Option.<Integer>createBuilder()
                        .name(Component.literal("Max Ray Bounces"))
                        .description(OptionDescription.of(Component.literal("Maximum indirect radiance bounces through glass, water, specular reflections and diffuse GI.")))
                        .binding(Binding.generic(2, SpectraRtConfig.Rt.Composite.MAX_BOUNCES::get, SpectraRtConfig.Rt.Composite.MAX_BOUNCES::set))
                        .controller(opt -> IntegerSliderControllerBuilder.create(opt).range(2, 8).step(1))
                        .build())
                .option(Option.<Integer>createBuilder()
                        .name(Component.literal("Worker Threads"))
                        .description(OptionDescription.of(Component.literal("Number of background CPU worker threads for building chunk BVH acceleration structures during chunk loading and world movement.")))
                        .binding(Binding.generic(6, SpectraRtConfig.Rt.WORKER_THREADS::get, SpectraRtConfig.Rt.WORKER_THREADS::set))
                        .controller(opt -> IntegerSliderControllerBuilder.create(opt).range(1, 32).step(1))
                        .build())
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Blurry UI Background (Acrylic)"))
                        .description(OptionDescription.of(Component.literal("Applies an acrylic frosted glass Gaussian blur behind in-game menus, chat, and inventory screens.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.Ui.BLURRY_BACKGROUND::value, SpectraRtConfig.Rt.Ui.BLURRY_BACKGROUND::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build());

        core.group(coreGroup.build());

        OptionGroup.Builder hybridGroup = OptionGroup.createBuilder()
                .name(Component.literal("Hybrid Ray Tracing Options"))
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("RT Direct Sun & Block Shadows"))
                        .description(OptionDescription.of(Component.literal("Traces physically correct, crisp contact shadow rays towards the sun/moon and held light sources in Hybrid RT mode.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.HybridRt.RT_SHADOWS::value, SpectraRtConfig.Rt.HybridRt.RT_SHADOWS::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("RT Specular Reflections (Water & Glass)"))
                        .description(OptionDescription.of(Component.literal("Traces real-time reflection rays on water bodies, glass panes, ice, and smooth surfaces in Hybrid RT mode.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.HybridRt.RT_REFLECTIONS::value, SpectraRtConfig.Rt.HybridRt.RT_REFLECTIONS::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("RT Ambient Occlusion (RTAO)"))
                        .description(OptionDescription.of(Component.literal("Applies fast ray-traced contact shadows in crevices, corners, and under foliage in Hybrid RT mode.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.HybridRt.RT_AO::value, SpectraRtConfig.Rt.HybridRt.RT_AO::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Water Refractions & Caustics"))
                        .description(OptionDescription.of(Component.literal("Enables physical ray-traced water surface refractions and underwater caustics in Hybrid RT mode.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.HybridRt.REFRACTIONS::value, SpectraRtConfig.Rt.HybridRt.REFRACTIONS::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build());

        core.group(hybridGroup.build());

        OptionGroup.Builder ommGroup = OptionGroup.createBuilder()
                .name(Component.literal("Hardware RT Acceleration (OMM)"))
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Enable Opacity Micro-Maps (OMM)"))
                        .description(OptionDescription.of(Component.literal("Hardware-accelerated micro-triangles for leaves and foliage using VK_EXT_opacity_micromap. Dramatically cuts Any-Hit shader invocations on NVIDIA RTX 40 and RTX 50 Series GPUs.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.Omm.ENABLED::value, SpectraRtConfig.Rt.Omm.ENABLED::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Integer>createBuilder()
                        .name(Component.literal("OMM Subdivision Level"))
                        .description(OptionDescription.of(Component.literal("Subdivision depth for opacity micro-grids per leaf/grass triangle (1 = 4 micro-tris, 2 = 16 micro-tris). Higher levels improve alpha testing precision.")))
                        .binding(Binding.generic(1, SpectraRtConfig.Rt.Omm.SUBDIVISION::get, SpectraRtConfig.Rt.Omm.SUBDIVISION::set))
                        .controller(opt -> IntegerSliderControllerBuilder.create(opt).range(0, 4).step(1))
                        .build());

        core.group(ommGroup.build());
        builder.category(core.build());

        // ── 2. Upscaling & Frame Generation ─────────────────────────────
        ConfigCategory.Builder upscaling = ConfigCategory.createBuilder()
                .name(Component.literal("Upscaling & Frame Gen"))
                .tooltip(Component.literal("Super Resolution upscaling, Sharpening and Frame Generation"));

        OptionGroup.Builder upGroup = OptionGroup.createBuilder()
                .name(Component.literal("Super Resolution"))
                .option(Option.<SpectraRtConfig.UpscalerMode>createBuilder()
                        .name(Component.literal("Upscaler Mode"))
                        .description(OptionDescription.of(Component.literal("NVIDIA DLSS uses Tensor Core Ray Reconstruction (RTX GPUs). TAAU provides high-quality GPU temporal reconstruction for all GPUs. Off renders native 1:1.")))
                        .binding(Binding.generic(SpectraRtConfig.UpscalerMode.DLSS_SR, SpectraRtConfig.Rt.Upscale.MODE::value, v -> {
                            SpectraRtConfig.Rt.Upscale.MODE.set(v);
                            if (v == SpectraRtConfig.UpscalerMode.DLSS_SR || v == SpectraRtConfig.UpscalerMode.AUTO) {
                                SpectraRtConfig.Rt.DlssRr.MODE.set(SpectraRtConfig.Upscaler.DLSS);
                            } else {
                                SpectraRtConfig.Rt.DlssRr.MODE.set(SpectraRtConfig.Upscaler.OFF);
                            }
                        }))
                        .controller(opt -> EnumControllerBuilder.create(opt)
                                .enumClass(SpectraRtConfig.UpscalerMode.class)
                                .formatValue(e -> Component.literal(switch (e) {
                                    case AUTO -> "Auto (Best GPU Match)";
                                    case DLSS_SR -> "NVIDIA DLSS Super Resolution & RR (RTX)";
                                    case TAAU -> "TAAU (Temporal Anti-Aliasing Upsample)";
                                    case FSR2 -> "AMD FSR 2 (TAAU Mode)";
                                    case FSR1 -> "AMD FSR 1 (Spatial)";
                                    case OFF -> "Off (Native 1:1 Render)";
                                })))
                        .build())
                .option(Option.<Integer>createBuilder()
                        .name(Component.literal("Upscaler Quality Scale"))
                        .description(OptionDescription.of(Component.literal("Sets the internal render resolution factor relative to display resolution.")))
                        .binding(Binding.generic(1, SpectraRtConfig.Rt.Upscale.QUALITY::get, v -> {
                            SpectraRtConfig.Rt.Upscale.QUALITY.set(v);
                            SpectraRtConfig.Rt.DlssRr.QUALITY.set(SpectraRtConfig.Rt.Upscale.toNgxQuality(v));
                        }))
                        .controller(opt -> IntegerSliderControllerBuilder.create(opt)
                                .range(0, 4).step(1)
                                .formatValue(idx -> Component.literal(switch (idx) {
                                    case 0 -> "Native (1.0x)";
                                    case 1 -> "Quality (1.5x)";
                                    case 2 -> "Balanced (1.7x)";
                                    case 3 -> "Performance (2.0x)";
                                    case 4 -> "Ultra Performance (3.0x)";
                                    default -> "Quality " + idx;
                                })))
                        .build())
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Sharpening (AMD RCAS / CAS)"))
                        .description(OptionDescription.of(Component.literal("Applies Contrast-Adaptive Sharpening to eliminate temporal blur.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.Upscale.SHARPEN::value, SpectraRtConfig.Rt.Upscale.SHARPEN::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Sharpness"))
                        .description(OptionDescription.of(Component.literal("Intensity of the Contrast-Adaptive Sharpening filter.")))
                        .binding(Binding.generic(0.5f, SpectraRtConfig.Rt.Upscale.SHARPNESS::get, SpectraRtConfig.Rt.Upscale.SHARPNESS::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.0f, 1.0f).step(0.05f).formatValue(v -> Component.literal((int)(v * 100) + "%")))
                        .build());

        OptionGroup.Builder fgGroup = OptionGroup.createBuilder()
                .name(Component.literal("Frame Generation"))
                .option(Option.<SpectraRtConfig.FrameGenerator>createBuilder()
                        .name(Component.literal("Frame Generation Mode"))
                        .description(OptionDescription.of(Component.literal("NVIDIA DLSS Frame Generation inserts AI optical flow frames into the Vulkan swapchain. Requires an NVIDIA RTX 40-Series or RTX 50-Series GPU.")))
                        .binding(Binding.generic(SpectraRtConfig.FrameGenerator.OFF, SpectraRtConfig.Rt.Fg.MODE::value, v -> {
                            if (SpectraRtConfig.Rt.Fg.MODE.value() != v) {
                                SpectraRtConfig.Rt.Fg.MODE.set(v);
                                SpectraRtConfig.Rt.Fg.ENABLED.set(v != SpectraRtConfig.FrameGenerator.OFF);
                                try {
                                    Minecraft.getInstance().invalidateSurfaceConfiguration();
                                } catch (Throwable ignored) {}
                            }
                        }))
                        .controller(opt -> EnumControllerBuilder.create(opt)
                                .enumClass(SpectraRtConfig.FrameGenerator.class)
                                .formatValue(e -> Component.literal(switch (e) {
                                    case OFF -> "Off";
                                    case NVIDIA_DLSSG -> "NVIDIA DLSS Frame Gen (RTX 40/50)";
                                    case AMD_FSR3 -> "AMD FSR 3 (In Development)";
                                })))
                        .build())
                .option(Option.<Integer>createBuilder()
                        .name(Component.literal("Multi-Frame Generation Count"))
                        .description(OptionDescription.of(Component.literal("Number of AI-generated frames inserted between each rendered frame (1 = 2x FPS, up to 5 = 6x FPS).")))
                        .binding(Binding.generic(1, SpectraRtConfig.Rt.Fg.MULTI_FRAME_COUNT::value, v -> {
                            if (SpectraRtConfig.Rt.Fg.MULTI_FRAME_COUNT.value() != v) {
                                SpectraRtConfig.Rt.Fg.MULTI_FRAME_COUNT.set(v);
                                try {
                                    Minecraft.getInstance().invalidateSurfaceConfiguration();
                                } catch (Throwable ignored) {}
                            }
                        }))
                        .controller(opt -> IntegerSliderControllerBuilder.create(opt).range(1, 5).step(1).formatValue(v -> Component.literal(v + "x (" + (v + 1) + "x Total FPS)")))
                        .build());

        upscaling.group(upGroup.build());
        upscaling.group(fgGroup.build());
        builder.category(upscaling.build());

        // ── 3. Lighting & GI ────────────────────────────────────────────
        ConfigCategory.Builder gi = ConfigCategory.createBuilder()
                .name(Component.literal("Lighting & GI"))
                .tooltip(Component.literal("Global illumination and block lighting"));

        OptionGroup.Builder giGroup = OptionGroup.createBuilder()
                .name(Component.literal("Global Illumination"))
                .option(Option.<SpectraRtConfig.GiMethod>createBuilder()
                        .name(Component.literal("GI Method"))
                        .description(OptionDescription.of(Component.literal("ReSTIR Hardware Path Tracing is the primary physically-based multi-bounce global illumination engine. Off turns off indirect GI for maximum performance.")))
                        .binding(Binding.generic(SpectraRtConfig.GiMethod.RESTIR_HARDWARE, SpectraRtConfig.Rt.Gi.METHOD::value, SpectraRtConfig.Rt.Gi.METHOD::set))
                        .controller(opt -> EnumControllerBuilder.create(opt)
                                .enumClass(SpectraRtConfig.GiMethod.class)
                                .formatValue(e -> Component.literal(switch (e) {
                                    case RESTIR_HARDWARE -> "ReSTIR Hardware Path Tracing (Full GI)";
                                    case VOGI -> "VOGI (Voxel Octree Global Illumination)";
                                    case SSGI -> "SSGI (Screen Space Approximation)";
                                    case VOXEL_GI -> "Voxel GI (Volumetric Approximation)";
                                    case LIGHT_PROBES -> "Light Probes";
                                    case OFF -> "Off (Direct Light Only)";
                                })))
                        .build())
                .option(Option.<SpectraRtConfig.AoMethod>createBuilder()
                        .name(Component.literal("Ambient Occlusion (AO) Method"))
                        .description(OptionDescription.of(Component.literal("Selects the contact shadow and ambient occlusion algorithm: RTAO (Ray-Traced), GTAO (Screen-Space), VXAO (Voxel), or Hybrid.")))
                        .binding(Binding.generic(SpectraRtConfig.AoMethod.HYBRID, SpectraRtConfig.Rt.Ao.METHOD::value, SpectraRtConfig.Rt.Ao.METHOD::set))
                        .controller(opt -> EnumControllerBuilder.create(opt)
                                .enumClass(SpectraRtConfig.AoMethod.class)
                                .formatValue(e -> Component.literal(switch (e) {
                                    case VANILLA_AO -> "Vanilla AO";
                                    case SSAO -> "SSAO (Screen-Space AO)";
                                    case HQ_SSAO -> "HQ SSAO (High-Quality)";
                                    case GTAO -> "GTAO (Ground Truth Horizon AO)";
                                    case SSRT -> "SSRT (Screen-Space Ray Traced AO)";
                                    case RTAO -> "RTAO (Ray-Traced Contact AO)";
                                    case GTAO_SSAO -> "GTAO / SSAO (Screen-Space)";
                                    case VXAO -> "VXAO (Voxel Cone Traced)";
                                    case HYBRID -> "Hybrid (RTAO + LabPBR Micro-AO)";
                                    case MATERIAL_ONLY -> "Material Only (LabPBR Textures)";
                                    case OFF -> "Off";
                                })))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("AO Radius"))
                        .description(OptionDescription.of(Component.literal("Distance in meters over which ambient contact occlusion is calculated.")))
                        .binding(Binding.generic(1.5f, SpectraRtConfig.Rt.Ao.RADIUS::get, SpectraRtConfig.Rt.Ao.RADIUS::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.2f, 5.0f).step(0.1f))
                        .build())
                .option(Option.<Integer>createBuilder()
                        .name(Component.literal("RIS Emitter Light Candidates"))
                        .description(OptionDescription.of(Component.literal("Number of candidate block lights (torches, lanterns, fire, lava) tested per pixel with Resampled Importance Sampling.")))
                        .binding(Binding.generic(6, SpectraRtConfig.Rt.Lights.RIS_CANDIDATES::value, SpectraRtConfig.Rt.Lights.RIS_CANDIDATES::set))
                        .controller(opt -> IntegerSliderControllerBuilder.create(opt).range(0, 32).step(2))
                        .build())
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Colored Lights (Custom Emitters)"))
                        .description(OptionDescription.of(Component.literal("Enables chromatic light emission from custom blocks (Redstone Block, Lapis, Amethyst, Soul Torches).")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.Gi.COLORED_LIGHTS_ENABLED::value, v -> {
                            SpectraRtConfig.Rt.Gi.COLORED_LIGHTS_ENABLED.set(v);
                            if (Minecraft.getInstance().levelRenderer != null) {
                                dev.comfyfluffy.spectrart.rt.terrain.RtTerrain.requestFullClear();
                            }
                        }))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Subsurface Scattering (Foliage)"))
                        .description(OptionDescription.of(Component.literal("Simulates sunlight scattering through leaves, grass, and plants for rich backlit greenery.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.Gi.SSS_ENABLED::value, SpectraRtConfig.Rt.Gi.SSS_ENABLED::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Foliage Translucency"))
                        .description(OptionDescription.of(Component.literal("Forward light transmission factor through leaves and vegetation.")))
                        .binding(Binding.generic(0.7f, SpectraRtConfig.Rt.Gi.FOLIAGE_TRANSLUCENCY::get, SpectraRtConfig.Rt.Gi.FOLIAGE_TRANSLUCENCY::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.0f, 1.0f).step(0.05f).formatValue(v -> Component.literal((int)(v * 100) + "%")))
                        .build());

        gi.group(giGroup.build());
        builder.category(gi.build());

        // ── 3b. PBR & Materials ─────────────────────────────────────────
        ConfigCategory.Builder pbrCategory = ConfigCategory.createBuilder()
                .name(Component.literal("PBR & Materials"))
                .tooltip(Component.literal("LabPBR, OldPBR/SEUS, Parallax Occlusion Mapping, and Surface Relief"));

        OptionGroup.Builder pbrGroup = OptionGroup.createBuilder()
                .name(Component.literal("Material Settings"))
                .option(Option.<SpectraRtConfig.PbrMode>createBuilder()
                        .name(Component.literal("PBR Mode"))
                        .description(OptionDescription.of(Component.literal("Integrated PBR automatically adds physical reflections and metallic surfaces. Resource Pack loads external LabPBR/OldPBR textures.")))
                        .binding(Binding.generic(SpectraRtConfig.PbrMode.INTEGRATED_AUTO, SpectraRtConfig.Rt.Pbr.MODE::value, SpectraRtConfig.Rt.Pbr.MODE::set))
                        .controller(opt -> EnumControllerBuilder.create(opt).enumClass(SpectraRtConfig.PbrMode.class).formatValue(e -> Component.literal(switch ((SpectraRtConfig.PbrMode) e) {
                            case INTEGRATED_AUTO -> "Integrated PBR (Auto Vanilla Materials & Relief)";
                            case RESOURCE_PACK -> "Resource Pack (LabPBR / OldPBR textures)";
                            case DISABLED -> "Off (Flat Diffuse)";
                        })))
                        .build())
                .option(Option.<SpectraRtConfig.PbrFormat>createBuilder()
                        .name(Component.literal("PBR Texture Format"))
                        .description(OptionDescription.of(Component.literal("Texture encoding format for external PBR resource packs.")))
                        .binding(Binding.generic(SpectraRtConfig.PbrFormat.AUTO_DETECT, SpectraRtConfig.Rt.Pbr.FORMAT::value, SpectraRtConfig.Rt.Pbr.FORMAT::set))
                        .controller(opt -> EnumControllerBuilder.create(opt).enumClass(SpectraRtConfig.PbrFormat.class).formatValue(e -> Component.literal(switch ((SpectraRtConfig.PbrFormat) e) {
                            case AUTO_DETECT -> "Auto-Detect";
                            case LAB_PBR_1_3 -> "LabPBR 1.3 (Standard)";
                            case OLD_PBR_SEUS -> "OldPBR / SEUS";
                        })))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Roughness Scale"))
                        .description(OptionDescription.of(Component.literal("Global scale multiplier for surface micro-roughness.")))
                        .binding(Binding.generic(1.0f, SpectraRtConfig.Rt.Pbr.ROUGHNESS_SCALE::get, SpectraRtConfig.Rt.Pbr.ROUGHNESS_SCALE::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.0f, 2.0f).step(0.05f).formatValue(v -> Component.literal((int)(v * 100) + "%")))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Specular & Reflection Strength"))
                        .description(OptionDescription.of(Component.literal("Strength of specular reflections on non-metallic surfaces.")))
                        .binding(Binding.generic(1.0f, SpectraRtConfig.Rt.Pbr.SPECULAR_STRENGTH::get, SpectraRtConfig.Rt.Pbr.SPECULAR_STRENGTH::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.0f, 2.0f).step(0.05f).formatValue(v -> Component.literal((int)(v * 100) + "%")))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Metallic Reflection Boost"))
                        .description(OptionDescription.of(Component.literal("Fresnel reflectance multiplier for metallic materials.")))
                        .binding(Binding.generic(1.0f, SpectraRtConfig.Rt.Pbr.METALLIC_BOOST::get, SpectraRtConfig.Rt.Pbr.METALLIC_BOOST::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.5f, 2.0f).step(0.05f).formatValue(v -> Component.literal((int)(v * 100) + "%")))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Normal Map Bump Intensity"))
                        .description(OptionDescription.of(Component.literal("Depth intensity of surface normal map bumps and grooves.")))
                        .binding(Binding.generic(1.0f, SpectraRtConfig.Rt.Pbr.NORMAL_MAP_INTENSITY::get, SpectraRtConfig.Rt.Pbr.NORMAL_MAP_INTENSITY::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.0f, 2.0f).step(0.05f).formatValue(v -> Component.literal((int)(v * 100) + "%")))
                        .build())
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Integrated Normal Relief (Sobel)"))
                        .description(OptionDescription.of(Component.literal("Generates automatic surface relief on vanilla textures without resource packs.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.Pbr.INTEGRATED_NORMALS::value, SpectraRtConfig.Rt.Pbr.INTEGRATED_NORMALS::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Parallax Occlusion Mapping (POM)"))
                        .description(OptionDescription.of(Component.literal("Simulates 3D geometric depth and parallax displacement in textured surfaces.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.Pbr.POM_ENABLED::value, SpectraRtConfig.Rt.Pbr.POM_ENABLED::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("POM Depth"))
                        .description(OptionDescription.of(Component.literal("Maximum displacement depth of parallax relief.")))
                        .binding(Binding.generic(0.25f, SpectraRtConfig.Rt.Pbr.POM_DEPTH::get, SpectraRtConfig.Rt.Pbr.POM_DEPTH::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.0f, 1.0f).step(0.05f).formatValue(v -> Component.literal((int)(v * 100) + "%")))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Emissive Light Multiplier"))
                        .description(OptionDescription.of(Component.literal("Multiplier for emissive texture brightness.")))
                        .binding(Binding.generic(1.0f, SpectraRtConfig.Rt.Pbr.EMISSION_STRENGTH::get, SpectraRtConfig.Rt.Pbr.EMISSION_STRENGTH::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.0f, 5.0f).step(0.1f).formatValue(v -> Component.literal(String.format("%.1fx", v))))
                        .build())
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Subsurface Scattering (SSS)"))
                        .description(OptionDescription.of(Component.literal("Simulates translucent light scattering through jade, marble, leaves, and organic blocks.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.Pbr.SSS_ENABLED::value, SpectraRtConfig.Rt.Pbr.SSS_ENABLED::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build());

        pbrCategory.group(pbrGroup.build());
        builder.category(pbrCategory.build());

        // ── 4. Atmosphere & Sky ─────────────────────────────────────────
        ConfigCategory.Builder atmosphere = ConfigCategory.createBuilder()
                .name(Component.literal("Atmosphere & Sky"))
                .tooltip(Component.literal("Celestial bodies, Stars, Deep-Space Nebula and Aurora"));

        OptionGroup.Builder atmoGroup = OptionGroup.createBuilder()
                .name(Component.literal("Celestial & Atmosphere"))
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Sun Limb Darkening & Corona"))
                        .description(OptionDescription.of(Component.literal("Simulates physical solar photosphere limb darkening with convective plasma granulation and glowing corona.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.Atmosphere.SUN_LIMB_DARKENING::value, SpectraRtConfig.Rt.Atmosphere.SUN_LIMB_DARKENING::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("3D Realistic Moon Phases & Maria"))
                        .description(OptionDescription.of(Component.literal("Renders physically shaded spherical lunar topography with volcanic basalt maria seas and impact craters.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.Atmosphere.MOON_PHASE_3D::value, SpectraRtConfig.Rt.Atmosphere.MOON_PHASE_3D::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Deep-Space Nebula"))
                        .description(OptionDescription.of(Component.literal("Renders procedural deep-space interstellar nebulae with H-alpha and oxygen-III emission lines.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.Atmosphere.NEBULA_ENABLED::value, SpectraRtConfig.Rt.Atmosphere.NEBULA_ENABLED::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Nebula Brightness"))
                        .description(OptionDescription.of(Component.literal("Luminance scaling of the night-sky nebulae.")))
                        .binding(Binding.generic(1.0f, SpectraRtConfig.Rt.Atmosphere.NEBULA_INTENSITY::get, SpectraRtConfig.Rt.Atmosphere.NEBULA_INTENSITY::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.1f, 3.0f).step(0.1f).formatValue(v -> Component.literal((int)(v * 100) + "%")))
                        .build())
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Aurora Borealis (Northern Lights)"))
                        .description(OptionDescription.of(Component.literal("Renders dynamic, waving green and magenta polar geomagnetic auroras across cold biomes.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.Atmosphere.AURORA_ENABLED::value, SpectraRtConfig.Rt.Atmosphere.AURORA_ENABLED::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Aurora Intensity"))
                        .description(OptionDescription.of(Component.literal("Brightness of the Aurora Borealis curtains.")))
                        .binding(Binding.generic(1.0f, SpectraRtConfig.Rt.Atmosphere.AURORA_INTENSITY::get, SpectraRtConfig.Rt.Atmosphere.AURORA_INTENSITY::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.1f, 3.0f).step(0.1f).formatValue(v -> Component.literal((int)(v * 100) + "%")))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Aurora Animation Speed"))
                        .description(OptionDescription.of(Component.literal("Speed of the swaying and undulating geomagnetic ribbons.")))
                        .binding(Binding.generic(1.0f, SpectraRtConfig.Rt.Atmosphere.AURORA_SPEED::get, SpectraRtConfig.Rt.Atmosphere.AURORA_SPEED::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.1f, 3.0f).step(0.1f).formatValue(v -> Component.literal((int)(v * 100) + "%")))
                        .build());

        atmosphere.group(atmoGroup.build());
        builder.category(atmosphere.build());

        // ── 5. Volumetric Clouds ────────────────────────────────────────
        ConfigCategory.Builder clouds = ConfigCategory.createBuilder()
                .name(Component.literal("Volumetric Clouds"))
                .tooltip(Component.literal("Physically-based Realistic Multi-Layer or SEUS PTGI Blocky clouds"));

        OptionGroup.Builder cloudGroup = OptionGroup.createBuilder()
                .name(Component.literal("Cloud Settings"))
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Enable Volumetric Clouds"))
                        .description(OptionDescription.of(Component.literal("Master switch for raymarched 3D volumetric clouds with dynamic solar scattering.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.Clouds.ENABLED::value, SpectraRtConfig.Rt.Clouds.ENABLED::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<SpectraRtConfig.CloudStyle>createBuilder()
                        .name(Component.literal("Cloud Style"))
                        .description(OptionDescription.of(Component.literal("Realistic: Organic multi-layer clouds (Cumulus, Altocumulus, Congestus, Cirrus, Noctilucent) with mist. Blocky: SEUS PTGI-style volumetric clouds in stepped block formations with silver rims.")))
                        .binding(Binding.generic(SpectraRtConfig.CloudStyle.REALISTIC, SpectraRtConfig.Rt.Clouds.STYLE::value, SpectraRtConfig.Rt.Clouds.STYLE::set))
                        .controller(opt -> EnumControllerBuilder.create(opt).enumClass(SpectraRtConfig.CloudStyle.class))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Cloud Coverage"))
                        .description(OptionDescription.of(Component.literal("Percentage of the sky covered by cloud density formations.")))
                        .binding(Binding.generic(0.54f, SpectraRtConfig.Rt.Clouds.COVERAGE::get, SpectraRtConfig.Rt.Clouds.COVERAGE::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.0f, 1.0f).step(0.02f).formatValue(v -> Component.literal((int)(v * 100) + "%")))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Cloud Density"))
                        .description(OptionDescription.of(Component.literal("Optical extinction thickness of the cloud volume.")))
                        .binding(Binding.generic(1.25f, SpectraRtConfig.Rt.Clouds.DENSITY::get, SpectraRtConfig.Rt.Clouds.DENSITY::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.1f, 3.0f).step(0.1f).formatValue(v -> Component.literal((int)(v * 100) + "%")))
                        .build())
                .option(Option.<Integer>createBuilder()
                        .name(Component.literal("Cloud Base Altitude"))
                        .description(OptionDescription.of(Component.literal("World Y-level where the cloud base layer begins.")))
                        .binding(Binding.generic(192, SpectraRtConfig.Rt.Clouds.HEIGHT::get, SpectraRtConfig.Rt.Clouds.HEIGHT::set))
                        .controller(opt -> IntegerSliderControllerBuilder.create(opt).range(64, 384).step(16).formatValue(v -> Component.literal("Y = " + v)))
                        .build())
                .option(Option.<Integer>createBuilder()
                        .name(Component.literal("Cloud Layer Thickness"))
                        .description(OptionDescription.of(Component.literal("Vertical height thickness of the cloud slab in blocks.")))
                        .binding(Binding.generic(144, SpectraRtConfig.Rt.Clouds.THICKNESS::get, SpectraRtConfig.Rt.Clouds.THICKNESS::set))
                        .controller(opt -> IntegerSliderControllerBuilder.create(opt).range(32, 256).step(16).formatValue(v -> Component.literal(v + " blocks")))
                        .build());

        clouds.group(cloudGroup.build());
        builder.category(clouds.build());

        // ── 6. Fog & God Rays ───────────────────────────────────────────
        ConfigCategory.Builder fog = ConfigCategory.createBuilder()
                .name(Component.literal("Fog & God Rays"))
                .tooltip(Component.literal("Atmospheric height fog and volumetric sunlight shafts"));

        OptionGroup.Builder fogGroup = OptionGroup.createBuilder()
                .name(Component.literal("Atmospheric Haze & Sunbeams"))
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Atmospheric Fog"))
                        .description(OptionDescription.of(Component.literal("Exponential height fog that provides soft atmospheric distance perspective.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.Fog.ENABLED::value, SpectraRtConfig.Rt.Fog.ENABLED::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Fog Density"))
                        .description(OptionDescription.of(Component.literal("Atmospheric extinction coefficient per block. Lower values keep close-range terrain crystal-clear.")))
                        .binding(Binding.generic(9.856799e-4f, SpectraRtConfig.Rt.Fog.DENSITY::get, SpectraRtConfig.Rt.Fog.DENSITY::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.0001f, 0.005f).step(0.0001f).formatValue(v -> Component.literal(String.format("%.4f", v))))
                        .build())
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Volumetric God Rays (Crepuscular Beams)"))
                        .description(OptionDescription.of(Component.literal("Sharp volumetric sunbeams streaming through leaves, peaks, and gaps in trees/buildings.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.PostProcess.GOD_RAYS_ENABLED::value, SpectraRtConfig.Rt.PostProcess.GOD_RAYS_ENABLED::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("God Rays Intensity"))
                        .description(OptionDescription.of(Component.literal("Brightness of the volumetric light shafts.")))
                        .binding(Binding.generic(1.0f, SpectraRtConfig.Rt.PostProcess.GOD_RAYS_INTENSITY::get, SpectraRtConfig.Rt.PostProcess.GOD_RAYS_INTENSITY::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.1f, 3.0f).step(0.1f).formatValue(v -> Component.literal((int)(v * 100) + "%")))
                        .build());

        fog.group(fogGroup.build());
        builder.category(fog.build());

        // ── 7. Water & Oceans ───────────────────────────────────────────
        ConfigCategory.Builder water = ConfigCategory.createBuilder()
                .name(Component.literal("Water & Oceans"))
                .tooltip(Component.literal("Wave spectrum, Voronoi caustics, and refraction"));

        OptionGroup.Builder waterGroup = OptionGroup.createBuilder()
                .name(Component.literal("Water Simulation"))
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Animated Water Waves"))
                        .description(OptionDescription.of(Component.literal("Dynamic Gerstner wave spectrum with surface normal displacement.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.Water.WAVES_ENABLED::value, SpectraRtConfig.Rt.Water.WAVES_ENABLED::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Wave Height"))
                        .description(OptionDescription.of(Component.literal("Amplitude of the water surface waves.")))
                        .binding(Binding.generic(1.0f, SpectraRtConfig.Rt.Water.WAVE_HEIGHT::get, SpectraRtConfig.Rt.Water.WAVE_HEIGHT::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.1f, 3.0f).step(0.1f).formatValue(v -> Component.literal((int)(v * 100) + "%")))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Water Clarity"))
                        .description(OptionDescription.of(Component.literal("Controls physical Beer-Lambert light penetration depth and underwater visibility.")))
                        .binding(Binding.generic(0.85f, SpectraRtConfig.Rt.Water.CLARITY::get, SpectraRtConfig.Rt.Water.CLARITY::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.1f, 1.0f).step(0.05f).formatValue(v -> Component.literal((int)(v * 100) + "%")))
                        .build())
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Water Caustics"))
                        .description(OptionDescription.of(Component.literal("Dynamic Voronoi caustic light network projected onto the ocean bed.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.Water.CAUSTICS_ENABLED::value, SpectraRtConfig.Rt.Water.CAUSTICS_ENABLED::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Caustics Brightness"))
                        .description(OptionDescription.of(Component.literal("Intensity of underwater sunlight caustics.")))
                        .binding(Binding.generic(1.0f, SpectraRtConfig.Rt.Water.CAUSTICS_BRIGHTNESS::get, SpectraRtConfig.Rt.Water.CAUSTICS_BRIGHTNESS::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.1f, 3.0f).step(0.1f).formatValue(v -> Component.literal((int)(v * 100) + "%")))
                        .build())
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Water Refraction"))
                        .description(OptionDescription.of(Component.literal("Snell's law ray refraction through the water surface (IOR = 1.333).")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.Water.REFRACTION_ENABLED::value, SpectraRtConfig.Rt.Water.REFRACTION_ENABLED::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build());

        water.group(waterGroup.build());
        builder.category(water.build());

        // ── 8. Weather & Climate ────────────────────────────────────────
        ConfigCategory.Builder weather = ConfigCategory.createBuilder()
                .name(Component.literal("Weather & Climate"))
                .tooltip(Component.literal("Wind simulation, Waving foliage, Rain puddles, and Lens droplets"));

        OptionGroup.Builder weatherGroup = OptionGroup.createBuilder()
                .name(Component.literal("Dynamic Weather"))
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Waving Foliage (Wind)"))
                        .description(OptionDescription.of(Component.literal("Dynamic wind simulation that causes grass, leaves, crops, and flowers to wave realistically.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.Weather.WAVING_PLANTS_ENABLED::value, SpectraRtConfig.Rt.Weather.WAVING_PLANTS_ENABLED::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Wind Strength"))
                        .description(OptionDescription.of(Component.literal("Intensity of wind swaying on vegetation.")))
                        .binding(Binding.generic(1.0f, SpectraRtConfig.Rt.Weather.WIND_SPEED::get, SpectraRtConfig.Rt.Weather.WIND_SPEED::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.1f, 3.0f).step(0.1f).formatValue(v -> Component.literal((int)(v * 100) + "%")))
                        .build())
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Rain Puddles"))
                        .description(OptionDescription.of(Component.literal("Accumulates realistic wet specular water puddles on ground blocks during rainy weather.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.Weather.PUDDLES_ENABLED::value, SpectraRtConfig.Rt.Weather.PUDDLES_ENABLED::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Rain Droplets on Camera"))
                        .description(OptionDescription.of(Component.literal("Simulates water droplets on the camera lens when looking upwards into the rain.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.Weather.CAMERA_DROPLETS_ENABLED::value, SpectraRtConfig.Rt.Weather.CAMERA_DROPLETS_ENABLED::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build());

        weather.group(weatherGroup.build());
        builder.category(weather.build());

        // ── 9. Post-Processing ──────────────────────────────────────────
        ConfigCategory.Builder post = ConfigCategory.createBuilder()
                .name(Component.literal("Post-Processing"))
                .tooltip(Component.literal("Bloom, Lens Flare, Depth of Field, Motion Blur, and Lens Effects"));

        OptionGroup.Builder bloomGroup = OptionGroup.createBuilder()
                .name(Component.literal("Bloom"))
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Enable Bloom"))
                        .description(OptionDescription.of(Component.literal("Physically-based HDR progressive downsample/upsample bloom pyramid.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.PostProcess.BLOOM_ENABLED::value, SpectraRtConfig.Rt.PostProcess.BLOOM_ENABLED::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Bloom Intensity"))
                        .description(OptionDescription.of(Component.literal("Brightness of the bloom glow around emissive objects and the sun.")))
                        .binding(Binding.generic(0.15f, SpectraRtConfig.Rt.PostProcess.BLOOM_INTENSITY::get, SpectraRtConfig.Rt.PostProcess.BLOOM_INTENSITY::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.0f, 1.0f).step(0.02f).formatValue(v -> Component.literal((int)(v * 100) + "%")))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Bloom Threshold"))
                        .description(OptionDescription.of(Component.literal("Luminance threshold above which pixels bleed into the bloom buffer.")))
                        .binding(Binding.generic(1.0f, SpectraRtConfig.Rt.PostProcess.BLOOM_THRESHOLD::get, SpectraRtConfig.Rt.PostProcess.BLOOM_THRESHOLD::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.5f, 3.0f).step(0.1f).formatValue(v -> Component.literal(String.format("%.1fx", v))))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Bloom Radius"))
                        .description(OptionDescription.of(Component.literal("Spread width of the bloom glow.")))
                        .binding(Binding.generic(1.0f, SpectraRtConfig.Rt.PostProcess.BLOOM_RADIUS::get, SpectraRtConfig.Rt.PostProcess.BLOOM_RADIUS::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.2f, 3.0f).step(0.1f).formatValue(v -> Component.literal(String.format("%.1fx", v))))
                        .build());

        OptionGroup.Builder flareGroup = OptionGroup.createBuilder()
                .name(Component.literal("Lens Flare"))
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Enable Lens Flare"))
                        .description(OptionDescription.of(Component.literal("Anamorphic lens flare streaks and diffraction rings when looking towards the sun.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.PostProcess.LENS_FLARE_ENABLED::value, SpectraRtConfig.Rt.PostProcess.LENS_FLARE_ENABLED::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Lens Flare Intensity"))
                        .description(OptionDescription.of(Component.literal("Brightness of the solar anamorphic lens flare elements.")))
                        .binding(Binding.generic(1.0f, SpectraRtConfig.Rt.PostProcess.LENS_FLARE_INTENSITY::get, SpectraRtConfig.Rt.PostProcess.LENS_FLARE_INTENSITY::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.1f, 3.0f).step(0.1f).formatValue(v -> Component.literal((int)(v * 100) + "%")))
                        .build());

        OptionGroup.Builder dofGroup = OptionGroup.createBuilder()
                .name(Component.literal("Depth of Field & Motion Blur"))
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Enable Depth of Field (DoF)"))
                        .description(OptionDescription.of(Component.literal("Simulates realistic camera lens focus with foreground and background blur.")))
                        .binding(Binding.generic(false, SpectraRtConfig.Rt.PostProcess.DOF_ENABLED::value, SpectraRtConfig.Rt.PostProcess.DOF_ENABLED::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("DoF Dynamic Auto-Focus"))
                        .description(OptionDescription.of(Component.literal("Automatically focuses on whatever block or entity you are aiming at with the crosshair.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.PostProcess.DOF_AUTO_FOCUS::value, SpectraRtConfig.Rt.PostProcess.DOF_AUTO_FOCUS::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Manual Focus Distance"))
                        .description(OptionDescription.of(Component.literal("Fixed focus distance in meters when Dynamic Auto-Focus is disabled.")))
                        .binding(Binding.generic(8.0f, SpectraRtConfig.Rt.PostProcess.DOF_FOCUS_DISTANCE::get, SpectraRtConfig.Rt.PostProcess.DOF_FOCUS_DISTANCE::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(1.0f, 64.0f).step(1.0f).formatValue(v -> Component.literal((int)(float)v + " m")))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("DoF Lens Focal Length"))
                        .description(OptionDescription.of(Component.literal("Simulated lens aperture and focal length (higher values produce shallower depth of field with stronger bokeh).")))
                        .binding(Binding.generic(50.0f, SpectraRtConfig.Rt.PostProcess.DOF_FOCAL_LENGTH::get, SpectraRtConfig.Rt.PostProcess.DOF_FOCAL_LENGTH::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(10.0f, 150.0f).step(5.0f).formatValue(v -> Component.literal((int)(float)v + " mm")))
                        .build())
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Enable Motion Blur"))
                        .description(OptionDescription.of(Component.literal("Applies motion vector-guided camera velocity blur.")))
                        .binding(Binding.generic(false, SpectraRtConfig.Rt.PostProcess.MOTION_BLUR_ENABLED::value, SpectraRtConfig.Rt.PostProcess.MOTION_BLUR_ENABLED::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Motion Blur Strength"))
                        .description(OptionDescription.of(Component.literal("Intensity of motion blur during rapid camera rotation.")))
                        .binding(Binding.generic(0.5f, SpectraRtConfig.Rt.PostProcess.MOTION_BLUR_STRENGTH::get, SpectraRtConfig.Rt.PostProcess.MOTION_BLUR_STRENGTH::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.1f, 2.0f).step(0.1f).formatValue(v -> Component.literal((int)(v * 100) + "%")))
                        .build());

        OptionGroup.Builder lensGroup = OptionGroup.createBuilder()
                .name(Component.literal("Lens Effects"))
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Vignette"))
                        .description(OptionDescription.of(Component.literal("Subtle optical light falloff at the outer edges of the screen.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.PostProcess.VIGNETTE_ENABLED::value, SpectraRtConfig.Rt.PostProcess.VIGNETTE_ENABLED::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Chromatic Aberration"))
                        .description(OptionDescription.of(Component.literal("Simulates camera lens radial chromatic dispersion at screen borders.")))
                        .binding(Binding.generic(false, SpectraRtConfig.Rt.PostProcess.CHROMATIC_ABERRATION_ENABLED::value, SpectraRtConfig.Rt.PostProcess.CHROMATIC_ABERRATION_ENABLED::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build());

        post.group(bloomGroup.build());
        post.group(flareGroup.build());
        post.group(dofGroup.build());
        post.group(lensGroup.build());
        builder.category(post.build());

        // ── 10. Color & Tonemapping ─────────────────────────────────────
        ConfigCategory.Builder color = ConfigCategory.createBuilder()
                .name(Component.literal("Color & Tonemapping"))
                .tooltip(Component.literal("Film tonemapper, color temperature, and grading"));

        OptionGroup.Builder colorGroup = OptionGroup.createBuilder()
                .name(Component.literal("Color Grading"))
                .option(Option.<SpectraRtConfig.Tonemapper>createBuilder()
                        .name(Component.literal("Tonemapper Curve"))
                        .description(OptionDescription.of(Component.literal("AgX Punchy (rich highlights), ACES 2.0 (Academy standard), Reinhard, or Filmic.")))
                        .binding(Binding.generic(SpectraRtConfig.Tonemapper.AGX_PUNCHY, SpectraRtConfig.Rt.ColorGrading.TONEMAPPER::value, SpectraRtConfig.Rt.ColorGrading.TONEMAPPER::set))
                        .controller(opt -> EnumControllerBuilder.create(opt).enumClass(SpectraRtConfig.Tonemapper.class))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Contrast"))
                        .description(OptionDescription.of(Component.literal("Midtone contrast adjustment in scene-referred HDR space.")))
                        .binding(Binding.generic(1.0f, SpectraRtConfig.Rt.ColorGrading.CONTRAST::get, SpectraRtConfig.Rt.ColorGrading.CONTRAST::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.5f, 2.0f).step(0.05f).formatValue(v -> Component.literal((int)(v * 100) + "%")))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Saturation"))
                        .description(OptionDescription.of(Component.literal("Color saturation multiplier.")))
                        .binding(Binding.generic(1.0f, SpectraRtConfig.Rt.ColorGrading.SATURATION::get, SpectraRtConfig.Rt.ColorGrading.SATURATION::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.0f, 2.0f).step(0.05f).formatValue(v -> Component.literal((int)(v * 100) + "%")))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Brightness"))
                        .description(OptionDescription.of(Component.literal("Global image exposure gain multiplier.")))
                        .binding(Binding.generic(1.0f, SpectraRtConfig.Rt.ColorGrading.BRIGHTNESS::get, SpectraRtConfig.Rt.ColorGrading.BRIGHTNESS::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.5f, 2.0f).step(0.05f).formatValue(v -> Component.literal((int)(v * 100) + "%")))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Color Temperature"))
                        .description(OptionDescription.of(Component.literal("Shift white-point temperature from warm sunset glow (3500K) to cool daylight (6500K).")))
                        .binding(Binding.generic(6500.0f, SpectraRtConfig.Rt.ColorGrading.COLOR_TEMPERATURE::get, SpectraRtConfig.Rt.ColorGrading.COLOR_TEMPERATURE::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(3000.0f, 10000.0f).step(250.0f).formatValue(v -> Component.literal((int)(float)v + " K")))
                        .build());

        OptionGroup.Builder exposureGroup = OptionGroup.createBuilder()
                .name(Component.literal("Exposure & Camera"))
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Auto Exposure (Dynamic Adaptation)"))
                        .description(OptionDescription.of(Component.literal("When enabled, the camera dynamically adapts to dark caves and bright daylight. When disabled, exposure is locked to a fixed/static brightness.")))
                        .binding(Binding.generic(true, SpectraRtConfig.Rt.Exposure.AUTO_ENABLED::value, SpectraRtConfig.Rt.Exposure.AUTO_ENABLED::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Fixed Exposure (EV)"))
                        .description(OptionDescription.of(Component.literal("Sets fixed camera exposure when Auto Exposure is OFF. 14.0 EV = Bright Sun, 12.0 EV = Daylight, 9.0 EV = Sunset, 4.0 EV = Caves/Torches.")))
                        .binding(Binding.generic(13.5f, SpectraRtConfig.Rt.Exposure.MANUAL_EV::get, SpectraRtConfig.Rt.Exposure.MANUAL_EV::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(2.0f, 18.0f).step(0.5f).formatValue(v -> Component.literal(String.format("%.1f EV", v))))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Exposure Bias / Offset (EV)"))
                        .description(OptionDescription.of(Component.literal("Fine-tune overall exposure brightness in EV units when Auto Exposure is ON.")))
                        .binding(Binding.generic(0.0f, SpectraRtConfig.Rt.Exposure.EV_BIAS::get, SpectraRtConfig.Rt.Exposure.EV_BIAS::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(-3.0f, 3.0f).step(0.1f).formatValue(v -> Component.literal((v >= 0.0f ? "+" : "") + String.format("%.1f EV", v))))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("Adaptation Speed"))
                        .description(OptionDescription.of(Component.literal("How smoothly camera exposure transitions when moving between dark and bright areas.")))
                        .binding(Binding.generic(1.0f, SpectraRtConfig.Rt.Exposure.ADAPT_SPEED::get, SpectraRtConfig.Rt.Exposure.ADAPT_SPEED::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(0.2f, 3.0f).step(0.1f).formatValue(v -> Component.literal(String.format("%.1fx", v))))
                        .build());

        color.group(exposureGroup.build());
        color.group(colorGroup.build());

        OptionGroup.Builder hdrGroup = OptionGroup.createBuilder()
                .name(Component.literal("HDR Display (ST.2084 / PQ)"))
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Enable HDR Output"))
                        .description(OptionDescription.of(Component.literal("Enables true High Dynamic Range output (ACES 2.0 REC.2020 / ST.2084 PQ) on supported HDR monitors and TVs.")))
                        .binding(Binding.generic(false, SpectraRtConfig.Rt.Hdr.ENABLED::value, SpectraRtConfig.Rt.Hdr.ENABLED::set))
                        .controller(TickBoxControllerBuilder::create)
                        .build())
                .option(Option.<Integer>createBuilder()
                        .name(Component.literal("HDR Peak Brightness"))
                        .description(OptionDescription.of(Component.literal("Mastering target peak luminance matching your monitor specifications.")))
                        .binding(Binding.generic(1000, SpectraRtConfig.Rt.Hdr.PEAK_NITS::get, SpectraRtConfig.Rt.Hdr.PEAK_NITS::set))
                        .controller(opt -> IntegerSliderControllerBuilder.create(opt).range(500, 4000).step(500).formatValue(v -> Component.literal(v + " nits")))
                        .build())
                .option(Option.<Float>createBuilder()
                        .name(Component.literal("HDR UI Brightness"))
                        .description(OptionDescription.of(Component.literal("Target luminance for 2D interface elements, menus, and HUD in HDR mode.")))
                        .binding(Binding.generic(200.0f, SpectraRtConfig.Rt.Hdr.UI_NITS::get, SpectraRtConfig.Rt.Hdr.UI_NITS::set))
                        .controller(opt -> FloatSliderControllerBuilder.create(opt).range(80.0f, 500.0f).step(10.0f).formatValue(v -> Component.literal((int)(float)v + " nits")))
                        .build());

        color.group(hdrGroup.build());
        builder.category(color.build());

        // ── 11. Diagnostics & Debugging ────────────────────────────────
        ConfigCategory.Builder debug = ConfigCategory.createBuilder()
                .name(Component.literal("Diagnostics & Debug"))
                .tooltip(Component.literal("In-game ray tracing diagnostic buffers, motion vector inspection, and performance metrics"));

        OptionGroup.Builder debugGroup = OptionGroup.createBuilder()
                .name(Component.literal("Buffer Inspection"))
                .option(Option.<Integer>createBuilder()
                        .name(Component.literal("Debug View Mode"))
                        .description(OptionDescription.of(Component.literal("Inspects raw G-Buffer attributes and guide buffers: Normals, Albedo, Depth, Roughness, Motion Vectors (Optical Flow HSV), Specular Motion, Exposure False Color, or Metering Weights.")))
                        .binding(Binding.generic(0, SpectraRtConfig.Rt.Composite.DEBUG_VIEW::get, SpectraRtConfig.Rt.Composite.DEBUG_VIEW::set))
                        .controller(opt -> IntegerSliderControllerBuilder.create(opt)
                                .range(0, 9).step(1)
                                .formatValue(v -> Component.literal(switch (v) {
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
                                })))
                        .build())
                .option(Option.<Boolean>createBuilder()
                        .name(Component.literal("Frame Performance Stats Overlay"))
                        .description(OptionDescription.of(Component.literal("Displays detailed microsecond GPU and CPU pipeline timings for BVH building, raygen, DLSS-RR, and tone mapping on screen.")))
                        .binding(Binding.generic(false, SpectraRtConfig.Rt.FrameStats.ENABLED::value, SpectraRtConfig.Rt.FrameStats.ENABLED::set))
                        .controller(opt -> BooleanControllerBuilder.create(opt).coloured(true))
                        .build());

        debug.group(debugGroup.build());
        builder.category(debug.build());

        return builder.build().generateScreen(parent);
    }
}
