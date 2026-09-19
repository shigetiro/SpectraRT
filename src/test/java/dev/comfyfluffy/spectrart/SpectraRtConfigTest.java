package dev.comfyfluffy.spectrart;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

final class SpectraRtConfigTest {
    @Test
    void peakNitsClampsToMinMax() {
        SpectraRtConfig.IntSetting setting = SpectraRtConfig.Rt.Hdr.PEAK_NITS;
        int previous = setting.value();
        try {
            setting.set(2000);
            assertEquals(2000, setting.value());

            setting.set(900);
            assertEquals(900, setting.value(), "Peak brightness should now allow intermediate values");

            setting.set(50);
            assertEquals(80, setting.value(), "Values below min should clamp to 80");

            setting.set(5000);
            assertEquals(4000, setting.value(), "Values above max should clamp to 4000");
        } finally {
            setting.set(previous);
        }
    }

    @Test
    void guiOpacityClampsToMinMax() {
        SpectraRtConfig.FloatSetting setting = SpectraRtConfig.Rt.Ui.GUI_OPACITY;
        float previous = setting.value();
        try {
            setting.set(0.70f);
            assertEquals(0.70f, setting.value(), 0.001f);

            setting.set(0.10f);
            assertEquals(0.20f, setting.value(), 0.001f, "Values below 0.20 should clamp to 0.20");

            setting.set(1.50f);
            assertEquals(1.00f, setting.value(), 0.001f, "Values above 1.00 should clamp to 1.00");
        } finally {
            setting.set(previous);
        }
    }

    @Test
    void newShaderFeatureEnumsAndSettings() {
        // GI Methods - All 6 variants
        assertEquals(6, SpectraRtConfig.GiMethod.values().length);
        assertEquals(SpectraRtConfig.GiMethod.RESTIR_HARDWARE, SpectraRtConfig.GiMethod.valueOf("RESTIR_HARDWARE"));
        assertEquals(SpectraRtConfig.GiMethod.VOGI, SpectraRtConfig.GiMethod.valueOf("VOGI"));
        assertEquals(SpectraRtConfig.GiMethod.SSGI, SpectraRtConfig.GiMethod.valueOf("SSGI"));
        assertEquals(SpectraRtConfig.GiMethod.VOXEL_GI, SpectraRtConfig.GiMethod.valueOf("VOXEL_GI"));
        assertEquals(SpectraRtConfig.GiMethod.LIGHT_PROBES, SpectraRtConfig.GiMethod.valueOf("LIGHT_PROBES"));
        assertEquals(SpectraRtConfig.GiMethod.OFF, SpectraRtConfig.GiMethod.valueOf("OFF"));

        // AO Methods - All 11 variants
        assertEquals(11, SpectraRtConfig.AoMethod.values().length);
        assertEquals(SpectraRtConfig.AoMethod.VANILLA_AO, SpectraRtConfig.AoMethod.valueOf("VANILLA_AO"));
        assertEquals(SpectraRtConfig.AoMethod.SSAO, SpectraRtConfig.AoMethod.valueOf("SSAO"));
        assertEquals(SpectraRtConfig.AoMethod.HQ_SSAO, SpectraRtConfig.AoMethod.valueOf("HQ_SSAO"));
        assertEquals(SpectraRtConfig.AoMethod.GTAO, SpectraRtConfig.AoMethod.valueOf("GTAO"));
        assertEquals(SpectraRtConfig.AoMethod.SSRT, SpectraRtConfig.AoMethod.valueOf("SSRT"));
        assertEquals(SpectraRtConfig.AoMethod.RTAO, SpectraRtConfig.AoMethod.valueOf("RTAO"));
        assertEquals(SpectraRtConfig.AoMethod.GTAO_SSAO, SpectraRtConfig.AoMethod.valueOf("GTAO_SSAO"));
        assertEquals(SpectraRtConfig.AoMethod.VXAO, SpectraRtConfig.AoMethod.valueOf("VXAO"));
        assertEquals(SpectraRtConfig.AoMethod.HYBRID, SpectraRtConfig.AoMethod.valueOf("HYBRID"));
        assertEquals(SpectraRtConfig.AoMethod.MATERIAL_ONLY, SpectraRtConfig.AoMethod.valueOf("MATERIAL_ONLY"));
        assertEquals(SpectraRtConfig.AoMethod.OFF, SpectraRtConfig.AoMethod.valueOf("OFF"));

        // Reflections - All 4 variants
        assertEquals(4, SpectraRtConfig.ReflectionMode.values().length);
        assertEquals(SpectraRtConfig.ReflectionMode.WORLD_SPACE_RT, SpectraRtConfig.ReflectionMode.valueOf("WORLD_SPACE_RT"));
        assertEquals(SpectraRtConfig.ReflectionMode.SCREEN_SPACE, SpectraRtConfig.ReflectionMode.valueOf("SCREEN_SPACE"));
        assertEquals(SpectraRtConfig.ReflectionMode.HYBRID_RT_SSR, SpectraRtConfig.ReflectionMode.valueOf("HYBRID_RT_SSR"));
        assertEquals(SpectraRtConfig.ReflectionMode.OFF, SpectraRtConfig.ReflectionMode.valueOf("OFF"));

        // Puddle Mode - All 3 variants
        assertEquals(3, SpectraRtConfig.PuddleMode.values().length);
        assertEquals(SpectraRtConfig.PuddleMode.PUDDLES, SpectraRtConfig.PuddleMode.valueOf("PUDDLES"));
        assertEquals(SpectraRtConfig.PuddleMode.FULL_WETNESS, SpectraRtConfig.PuddleMode.valueOf("FULL_WETNESS"));
        assertEquals(SpectraRtConfig.PuddleMode.OFF, SpectraRtConfig.PuddleMode.valueOf("OFF"));

        // Cloud Styles - 2 variants
        assertEquals(2, SpectraRtConfig.CloudStyle.values().length);
        assertEquals(SpectraRtConfig.CloudStyle.REALISTIC, SpectraRtConfig.CloudStyle.valueOf("REALISTIC"));
        assertEquals(SpectraRtConfig.CloudStyle.BLOCKY, SpectraRtConfig.CloudStyle.valueOf("BLOCKY"));

        // Cloud Mist & Blocky Tuning
        assertNotNull(SpectraRtConfig.Rt.Clouds.MIST_ENABLED);
        assertNotNull(SpectraRtConfig.Rt.Clouds.MIST_INTENSITY);
        assertNotNull(SpectraRtConfig.Rt.Clouds.FLUFFINESS);
        assertNotNull(SpectraRtConfig.Rt.Clouds.BLOCKY_VOXEL_SIZE);
        assertNotNull(SpectraRtConfig.Rt.Clouds.BLOCKY_POWDER);
        assertNotNull(SpectraRtConfig.Rt.Clouds.BLOCKY_EDGE_SOFTNESS);

        // Atmosphere & Celestial
        assertNotNull(SpectraRtConfig.Rt.Atmosphere.STARS_ENABLED);
        assertNotNull(SpectraRtConfig.Rt.Atmosphere.MILKY_WAY_ENABLED);
        assertNotNull(SpectraRtConfig.Rt.Atmosphere.GALAXY_INTENSITY);
        assertNotNull(SpectraRtConfig.Rt.Atmosphere.RAINBOW_ENABLED);
        assertNotNull(SpectraRtConfig.Rt.Atmosphere.RAINBOW_INTENSITY);
        assertNotNull(SpectraRtConfig.Rt.Atmosphere.AURORA_ENABLED);
        assertNotNull(SpectraRtConfig.Rt.Atmosphere.AURORA_INTENSITY);
        assertNotNull(SpectraRtConfig.Rt.Atmosphere.AURORA_SPEED);
        assertNotNull(SpectraRtConfig.Rt.Atmosphere.NEBULA_ENABLED);
        assertNotNull(SpectraRtConfig.Rt.Atmosphere.NEBULA_INTENSITY);

        // Light Shafts
        assertNotNull(SpectraRtConfig.Rt.Water.UNDERWATER_LIGHT_SHAFTS);
        assertNotNull(SpectraRtConfig.Rt.Fog.ATMOSPHERIC_GOD_RAYS_ENABLED);
        assertNotNull(SpectraRtConfig.Rt.Fog.ATMOSPHERIC_GOD_RAYS_INTENSITY);

        // Materials, PBR & Weather
        assertNotNull(SpectraRtConfig.Rt.Pbr.POM_ENABLED);
        assertNotNull(SpectraRtConfig.Rt.Pbr.POM_DEPTH);
        assertNotNull(SpectraRtConfig.Rt.Pbr.SSS_ENABLED);
        assertNotNull(SpectraRtConfig.Rt.Pbr.SSS_STRENGTH);
        assertNotNull(SpectraRtConfig.Rt.Weather.WAVING_PLANTS_ENABLED);
        assertNotNull(SpectraRtConfig.Rt.Gi.DYNAMIC_HANDHELD_LIGHTS);
        assertNotNull(SpectraRtConfig.Rt.Weather.CAMERA_DROPLETS_ENABLED);
        assertNotNull(SpectraRtConfig.Rt.Weather.DROPLETS_INTENSITY);

        // Tonemapper & Color Grading
        assertEquals(10, SpectraRtConfig.Tonemapper.values().length);
        assertEquals(SpectraRtConfig.Tonemapper.LOTTES_AMD, SpectraRtConfig.Tonemapper.valueOf("LOTTES_AMD"));
        assertNotNull(SpectraRtConfig.Rt.ColorGrading.TONEMAPPER);
    }
}
