package dev.comfyfluffy.spectrart.client.gui.preset;

import dev.comfyfluffy.spectrart.SpectraRtConfig;

public enum SpectraRtPresets {
    PERFORMANCE("Performance (Fast)", "Optimized for maximum framerates (120+ FPS) on mainstream RTX & AMD GPUs."),
    BALANCED("Balanced (Standard)", "Ideal balance between crisp ray-traced visuals and smooth 60+ FPS gameplay."),
    ULTRA_RTX("Ultra RTX (High Fidelity)", "Full Path Tracing with ReSTIR GI, 3D volumetric clouds, and physical caustics."),
    CINEMATIC("Cinematic Path Tracing", "Maximum ray budget, 4 SPP, 6 bounces, and depth of field for photos and movies."),
    CUSTOM("Custom", "Custom user-configured shader profile.");

    private final String label;
    private final String description;

    SpectraRtPresets(String label, String description) {
        this.label = label;
        this.description = description;
    }

    public String getLabel() {
        return label;
    }

    public String getDescription() {
        return description;
    }

    public static void applyPreset(SpectraRtPresets preset) {
        switch (preset) {
            case PERFORMANCE -> {
                SpectraRtConfig.Rt.ENABLED.set(true);
                SpectraRtConfig.Rt.RENDER_TIER.set(SpectraRtConfig.RenderTier.HYBRID_RT);
                SpectraRtConfig.Rt.Composite.SPP.set(1);
                SpectraRtConfig.Rt.Composite.MAX_BOUNCES.set(2);
                SpectraRtConfig.Rt.Upscale.MODE.set(SpectraRtConfig.UpscalerMode.AUTO);
                SpectraRtConfig.Rt.Upscale.QUALITY.set(3); // Performance
                SpectraRtConfig.Rt.Gi.METHOD.set(SpectraRtConfig.GiMethod.SSGI);
                SpectraRtConfig.Rt.Ao.METHOD.set(SpectraRtConfig.AoMethod.GTAO_SSAO);
                SpectraRtConfig.Rt.Clouds.ENABLED.set(true);
                SpectraRtConfig.Rt.Clouds.QUALITY.set(0); // Low
                SpectraRtConfig.Rt.PostProcess.GOD_RAYS_ENABLED.set(false);
                SpectraRtConfig.Rt.PostProcess.DOF_ENABLED.set(false);
                SpectraRtConfig.Rt.Omm.ENABLED.set(true);
            }
            case BALANCED -> {
                SpectraRtConfig.Rt.ENABLED.set(true);
                SpectraRtConfig.Rt.RENDER_TIER.set(SpectraRtConfig.RenderTier.HYBRID_RT);
                SpectraRtConfig.Rt.Composite.SPP.set(1);
                SpectraRtConfig.Rt.Composite.MAX_BOUNCES.set(3);
                SpectraRtConfig.Rt.Upscale.MODE.set(SpectraRtConfig.UpscalerMode.AUTO);
                SpectraRtConfig.Rt.Upscale.QUALITY.set(1); // Quality
                SpectraRtConfig.Rt.Gi.METHOD.set(SpectraRtConfig.GiMethod.RESTIR_HARDWARE);
                SpectraRtConfig.Rt.Ao.METHOD.set(SpectraRtConfig.AoMethod.HYBRID);
                SpectraRtConfig.Rt.Clouds.ENABLED.set(true);
                SpectraRtConfig.Rt.Clouds.STYLE.set(SpectraRtConfig.CloudStyle.REALISTIC);
                SpectraRtConfig.Rt.Clouds.QUALITY.set(1); // Medium
                SpectraRtConfig.Rt.Water.CAUSTICS_ENABLED.set(true);
                SpectraRtConfig.Rt.PostProcess.GOD_RAYS_ENABLED.set(true);
                SpectraRtConfig.Rt.PostProcess.BLOOM_ENABLED.set(true);
                SpectraRtConfig.Rt.PostProcess.DOF_ENABLED.set(false);
                SpectraRtConfig.Rt.Omm.ENABLED.set(true);
            }
            case ULTRA_RTX -> {
                SpectraRtConfig.Rt.ENABLED.set(true);
                SpectraRtConfig.Rt.RENDER_TIER.set(SpectraRtConfig.RenderTier.FULL_PATH_TRACING);
                SpectraRtConfig.Rt.Composite.SPP.set(2);
                SpectraRtConfig.Rt.Composite.MAX_BOUNCES.set(4);
                SpectraRtConfig.Rt.Upscale.MODE.set(SpectraRtConfig.UpscalerMode.DLSS_SR);
                SpectraRtConfig.Rt.Upscale.QUALITY.set(1); // Quality
                SpectraRtConfig.Rt.Gi.METHOD.set(SpectraRtConfig.GiMethod.RESTIR_HARDWARE);
                SpectraRtConfig.Rt.Ao.METHOD.set(SpectraRtConfig.AoMethod.RTAO);
                SpectraRtConfig.Rt.Clouds.ENABLED.set(true);
                SpectraRtConfig.Rt.Clouds.STYLE.set(SpectraRtConfig.CloudStyle.REALISTIC);
                SpectraRtConfig.Rt.Clouds.QUALITY.set(2); // High
                SpectraRtConfig.Rt.Water.CAUSTICS_ENABLED.set(true);
                SpectraRtConfig.Rt.Water.REFRACTION_ENABLED.set(true);
                SpectraRtConfig.Rt.PostProcess.GOD_RAYS_ENABLED.set(true);
                SpectraRtConfig.Rt.PostProcess.BLOOM_ENABLED.set(true);
                SpectraRtConfig.Rt.PostProcess.LENS_FLARE_ENABLED.set(true);
                SpectraRtConfig.Rt.Atmosphere.SUN_LIMB_DARKENING.set(true);
                SpectraRtConfig.Rt.Atmosphere.MOON_PHASE_3D.set(true);
                SpectraRtConfig.Rt.Atmosphere.NEBULA_ENABLED.set(true);
                SpectraRtConfig.Rt.Atmosphere.AURORA_ENABLED.set(true);
                SpectraRtConfig.Rt.Omm.ENABLED.set(true);
            }
            case CINEMATIC -> {
                SpectraRtConfig.Rt.ENABLED.set(true);
                SpectraRtConfig.Rt.RENDER_TIER.set(SpectraRtConfig.RenderTier.FULL_PATH_TRACING);
                SpectraRtConfig.Rt.Composite.SPP.set(4);
                SpectraRtConfig.Rt.Composite.MAX_BOUNCES.set(6);
                SpectraRtConfig.Rt.Upscale.MODE.set(SpectraRtConfig.UpscalerMode.OFF);
                SpectraRtConfig.Rt.Gi.METHOD.set(SpectraRtConfig.GiMethod.RESTIR_HARDWARE);
                SpectraRtConfig.Rt.Ao.METHOD.set(SpectraRtConfig.AoMethod.RTAO);
                SpectraRtConfig.Rt.Clouds.ENABLED.set(true);
                SpectraRtConfig.Rt.Clouds.QUALITY.set(2);
                SpectraRtConfig.Rt.Clouds.COVERAGE.set(0.52f);
                SpectraRtConfig.Rt.Water.CAUSTICS_ENABLED.set(true);
                SpectraRtConfig.Rt.Water.REFRACTION_ENABLED.set(true);
                SpectraRtConfig.Rt.PostProcess.GOD_RAYS_ENABLED.set(true);
                SpectraRtConfig.Rt.PostProcess.BLOOM_ENABLED.set(true);
                SpectraRtConfig.Rt.PostProcess.LENS_FLARE_ENABLED.set(true);
                SpectraRtConfig.Rt.PostProcess.DOF_ENABLED.set(true);
                SpectraRtConfig.Rt.Atmosphere.SUN_LIMB_DARKENING.set(true);
                SpectraRtConfig.Rt.Atmosphere.MOON_PHASE_3D.set(true);
                SpectraRtConfig.Rt.Atmosphere.NEBULA_ENABLED.set(true);
                SpectraRtConfig.Rt.Atmosphere.AURORA_ENABLED.set(true);
                SpectraRtConfig.Rt.Pbr.POM_ENABLED.set(true);
                SpectraRtConfig.Rt.Pbr.SSS_ENABLED.set(true);
                SpectraRtConfig.Rt.Omm.ENABLED.set(true);
            }
            case CUSTOM -> {}
        }
    }
}
