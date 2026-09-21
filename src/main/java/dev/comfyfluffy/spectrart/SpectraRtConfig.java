package dev.comfyfluffy.spectrart;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.electronwill.nightconfig.core.file.FileNotFoundAction;
import com.electronwill.nightconfig.toml.TomlFormat;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.DoubleUnaryOperator;
import java.util.function.IntUnaryOperator;
import java.util.function.UnaryOperator;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Central mutable runtime configuration. Each setting resolves its value, in order of precedence, from a
 * {@code -Dspectrart.*} system property, then the {@code config/spectrart.toml} file, then a hardcoded
 * default. The settings UI and any other code call the same {@code set(...)} methods, and {@link #save()}
 * writes the current values back to the TOML file.
 */
public final class SpectraRtConfig {
    public enum Upscaler { OFF, FSR_1, FSR_2, FSR_3, DLSS }
    public enum UpscalerMode {
        OFF("off"),
        AUTO("auto"),
        TAAU("taau"),
        FSR2("fsr2"),
        DLSS_SR("dlss-sr"),
        FSR1("fsr1");

        final String key;
        UpscalerMode(String key) { this.key = key; }
        public String key() { return key; }

        public static UpscalerMode fromKey(String s) {
            if (s == null) return AUTO;
            for (UpscalerMode m : values()) {
                if (m.key.equalsIgnoreCase(s) || m.name().equalsIgnoreCase(s)) return m;
            }
            if (s.equalsIgnoreCase("fsr-3") || s.equalsIgnoreCase("fsr3") || s.equalsIgnoreCase("fsr-2") || s.equalsIgnoreCase("fsr")) {
                return FSR2;
            }
            if (s.equalsIgnoreCase("dlss") || s.equalsIgnoreCase("dlss-rr") || s.equalsIgnoreCase("dlss-sr")) {
                return DLSS_SR;
            }
            return AUTO;
        }
    }

    public enum DenoiserKind {
        OFF("off"),
        AUTO("auto"),
        DLSS_RR("dlss-rr"),
        NRD("nrd"),
        RELAX("relax"),
        FFX("ffx"),
        HYBRID("hybrid"),
        BILATERAL("bilateral");

        final String key;
        DenoiserKind(String key) { this.key = key; }
        public String key() { return key; }

        public static DenoiserKind fromKey(String s) {
            if (s == null) return AUTO;
            String t = s.trim().toLowerCase();
            for (DenoiserKind k : values()) {
                if (k.key.equals(t) || k.name().equalsIgnoreCase(s)) return k;
            }
            if (t.equals("dlss-rr") || t.equals("dlss_rr") || t.equals("dlss")) return DLSS_RR;
            if (t.equals("on") || t.equals("ffx-official") || t.equals("svgf")) return FFX;
            if (t.equals("relax") || t.equals("nrd-relax") || t.equals("relax-diffuse-specular")) return RELAX;
            if (t.equals("ffx-nrd") || t.equals("hybrid-ffx-nrd")) return HYBRID;
            if (t.equals("bilateral") || t.equals("cross-bilateral")) return BILATERAL;
            return AUTO;
        }
    }
    public enum RenderTier { VANILLA_RASTER, SOFTWARE_RT, HYBRID_RT, FULL_PATH_TRACING }
    public enum FrameGenerator { OFF, AMD_FSR3, NVIDIA_DLSSG }
    public enum CloudStyle { REALISTIC, BLOCKY }
    public enum GiMethod { RESTIR_HARDWARE, VOGI, SSGI, VOXEL_GI, LIGHT_PROBES, OFF }
    public enum AoMethod { VANILLA_AO, SSAO, HQ_SSAO, GTAO, SSRT, RTAO, GTAO_SSAO, VXAO, HYBRID, MATERIAL_ONLY, OFF }
    public enum ReflectionMode { WORLD_SPACE_RT, SCREEN_SPACE, HYBRID_RT_SSR, OFF }
    public enum PuddleMode { PUDDLES, FULL_WETNESS, OFF }
    public enum Tonemapper { AGX_PUNCHY, AGX_BASE, ACES_FULL, ACES_LITE, REINHARD, UNREAL_ENGINE, SEUS, KHRONOS_NEUTRAL, FILMIC_HABLE, LOTTES_AMD }
    public enum BackendMode { HARDWARE_RT, SOFTWARE_COMPUTE }
    public enum ExposureMode { AUTO, NATURAL, MANUAL }
    public enum PbrMode { INTEGRATED_AUTO, RESOURCE_PACK, DISABLED }
    public enum PbrFormat { AUTO_DETECT, LAB_PBR_1_3, OLD_PBR_SEUS }
    public enum TextureResolution {
        RES_512(512, "512"),
        RES_1024(1024, "1024"),
        RES_2048(2048, "2048"),
        RES_4096(4096, "4096"),
        RES_8192(8192, "8192 (8K)");

        public final int size;
        public final String label;
        TextureResolution(int size, String label) {
            this.size = size;
            this.label = label;
        }

        public static TextureResolution fromSize(int size) {
            for (TextureResolution r : values()) {
                if (r.size == size) return r;
            }
            return RES_2048;
        }
    }
    public enum ScaleResolution {
        FULL(1.0f, "Full (1.0x)"),
        HALF(0.5f, "Half (0.5x)"),
        QUARTER(0.25f, "Quarter (0.25x)");

        public final float scale;
        public final String label;
        ScaleResolution(float scale, String label) {
            this.scale = scale;
            this.label = label;
        }
    }

    private static final Logger LOGGER = LoggerFactory.getLogger("SpectraRT");
    private static final List<RuntimeSetting<?>> SETTINGS = new CopyOnWriteArrayList<>();

    private static final Path CONFIG_PATH = resolveConfigPath();
    private static final CommentedFileConfig FILE = loadFile(CONFIG_PATH);

    private SpectraRtConfig() {
    }

    public static List<RuntimeSetting<?>> settings() {
        return List.copyOf(SETTINGS);
    }

    public static Path configPath() {
        return CONFIG_PATH;
    }

    public static void reloadFromSystemProperties() {
        for (RuntimeSetting<?> setting : SETTINGS) {
            setting.reloadFromSystemProperties();
        }
    }

    public static void ensureRegistered() {
        @SuppressWarnings("unused")
        Object[] touch = {
            Rt.ENABLED, Rt.Backend.MODE, Rt.Composite.SPP, Rt.Composite.MAX_BOUNCES, Rt.Terrain.ASYNC_DISPATCH_PER_PASS, Rt.Omm.ENABLED,
            Rt.Entities.ENABLED, Rt.Entities.GLOW_ENABLED, Rt.EntityTextures.MAX_TEXTURES, Rt.DlssRr.MODE, Rt.Fg.MODE,
            Rt.Reflex.ENABLED, Rt.Exposure.MODE, Rt.Tonemap.GAMMA, Rt.FrameStats.ENABLED,
            Rt.Screenshots.EXR_ENABLED, Rt.Hdr.ENABLED, Ngx.PATH,
            Rt.Pbr.MODE, Rt.Pbr.FORMAT, Rt.Pbr.ROUGHNESS_SCALE, Rt.Pbr.SPECULAR_STRENGTH, Rt.Pbr.METALLIC_BOOST, Rt.Pbr.NORMAL_MAP_INTENSITY, Rt.Pbr.INTEGRATED_NORMALS, Rt.Pbr.POM_ENABLED, Rt.Pbr.POM_DEPTH, Rt.Pbr.POM_QUALITY, Rt.Pbr.EMISSION_STRENGTH, Rt.Pbr.SSS_ENABLED, Rt.Pbr.SSS_STRENGTH,
            Rt.Gi.METHOD, Rt.Gi.RESOLUTION, Rt.Gi.NRC_ENABLED, Rt.Gi.MULTI_BOUNCE_COLORED, Rt.Gi.COLORED_LIGHTS_ENABLED, Rt.Gi.DYNAMIC_HANDHELD_LIGHTS, Rt.Gi.COLORED_EMISSIVE_LIGHTS, Rt.Gi.SSS_ENABLED,
            Rt.Lights.DEBUG_MODE, Rt.HybridRt.SHADOW_RESOLUTION,
            Rt.Ao.METHOD, Rt.Ao.RADIUS, Rt.Ao.SAMPLES, Rt.Ao.INTENSITY,
            Rt.Reflections.MODE, Rt.Reflections.RESOLUTION, Rt.Reflections.WSR_ENABLED, Rt.Reflections.SSR_ENABLED, Rt.Reflections.ROUGHNESS_SCALE,
            Rt.Atmosphere.RAYLEIGH_STRENGTH, Rt.Atmosphere.MIE_STRENGTH, Rt.Atmosphere.SUN_LIMB_DARKENING, Rt.Atmosphere.MOON_PHASE_3D, Rt.Atmosphere.NEBULA_ENABLED, Rt.Atmosphere.NEBULA_INTENSITY, Rt.Atmosphere.AURORA_ENABLED, Rt.Atmosphere.AURORA_INTENSITY, Rt.Atmosphere.AURORA_SPEED, Rt.Atmosphere.STARS_ENABLED, Rt.Atmosphere.STAR_DENSITY, Rt.Atmosphere.STAR_BRIGHTNESS, Rt.Atmosphere.MILKY_WAY_ENABLED, Rt.Atmosphere.GALAXY_INTENSITY, Rt.Atmosphere.RAINBOW_ENABLED, Rt.Atmosphere.RAINBOW_INTENSITY,
            Rt.CaveDetection.HORIZONTAL_RADIUS, Rt.CaveDetection.VERTICAL_RADIUS, Rt.CaveDetection.ENCLOSURE_THRESHOLD, Rt.CaveDetection.MAX_SKY_LIGHT, Rt.CaveDetection.ENTER_THRESHOLD, Rt.CaveDetection.EXIT_THRESHOLD, Rt.CaveDetection.TEMPORAL_SMOOTHING,
            Rt.Water.WAVES_ENABLED, Rt.Water.CLARITY, Rt.Water.REFRACTION_ENABLED, Rt.Water.CAUSTICS_ENABLED, Rt.Water.CAUSTICS_BRIGHTNESS, Rt.Water.CAUSTIC_INTENSITY, Rt.Water.LARGE_SCALE_FREQ, Rt.Water.MEDIUM_SCALE_FREQ, Rt.Water.SMALL_SCALE_FREQ, Rt.Water.WAVE_INFLUENCE, Rt.Water.DISTORTION_STRENGTH, Rt.Water.DEPTH_ATTENUATION, Rt.Water.CONCENTRATION_SHARPNESS, Rt.Water.BRIGHTNESS_THRESHOLD, Rt.Water.UNDERWATER_LIGHT_SHAFTS, Rt.Water.UNDERWATER_SHAFTS_INTENSITY,
            Rt.PostProcess.BLOOM_ENABLED, Rt.PostProcess.LENS_FLARE_ENABLED, Rt.PostProcess.GOD_RAYS_ENABLED, Rt.PostProcess.DOF_ENABLED,
            Rt.ColorGrading.TONEMAPPER, Rt.ColorGrading.CONTRAST, Rt.ColorGrading.SATURATION, Rt.ColorGrading.BRIGHTNESS,
            Rt.Clouds.ENABLED, Rt.Clouds.STYLE, Rt.Clouds.RESOLUTION, Rt.Clouds.SUNSET_COLORING, Rt.Clouds.STORM_DARKENING, Rt.Clouds.TERRAIN_SHADOWS,
            Rt.Clouds.BLOCKY_VOXEL_SIZE, Rt.Clouds.BLOCKY_POWDER, Rt.Clouds.BLOCKY_EDGE_SOFTNESS,
            Rt.Fog.ENABLED, Rt.Fog.GOD_RAYS_ENABLED, Rt.Fog.ATMOSPHERIC_GOD_RAYS_ENABLED, Rt.Fog.ATMOSPHERIC_GOD_RAYS_INTENSITY,
            Rt.Weather.PUDDLE_MODE, Rt.Weather.PUDDLES_ENABLED, Rt.Weather.PUDDLE_COVERAGE, Rt.Weather.CAMERA_DROPLETS_ENABLED, Rt.Weather.DROPLETS_INTENSITY, Rt.Weather.WAVING_PLANTS_ENABLED, Rt.Weather.WAVING_LEAVES, Rt.Weather.WIND_SPEED,
            Rt.Ui.GUI_OPACITY, Rt.Ui.BLURRY_BACKGROUND, Rt.Overlay.BLOCK_OUTLINE_ENABLED
        };
    }

    public static void saveIfMissing() {
        ensureRegistered();
        if (FILE.valueMap().isEmpty()) {
            save();
        }
    }

    public static synchronized void save() {
        ensureRegistered();
        writeComments();
        for (RuntimeSetting<?> setting : SETTINGS) {
            setting.writeToFile(FILE);
        }
        FILE.save();
        LOGGER.info("[SpectraRT] Configuration successfully saved to {}", CONFIG_PATH);
    }

    private static void writeComments() {
        FILE.setComment("enabled", " SpectraRT ray-tracing settings.");
        FILE.setComment("backend", " Rendering backend selection: Hardware RT vs Software/Compute.");
        FILE.setComment("pbr", " Physical Based Rendering (PBR), LabPBR 1.3, OldPBR/SEUS, and Integrated PBR for vanilla blocks.");
        FILE.setComment("gi", " Global Illumination methods (ReSTIR GI, SSGI, Voxel GI, Light Probes, Neural Radiance Cache).");
        FILE.setComment("atmosphere", " Rayleigh & Mie atmospheric scattering, Solar limb darkening, 3D Moon, and Deep Space Nebula.");
        FILE.setComment("water", " Physical water waves, refraction, underwater fog, and dynamic caustics.");
        FILE.setComment("post-processing", " Bloom (Dual-Filter), Lens Flare, God Rays, DoF Bokeh, Motion Blur.");
        FILE.setComment("color-grading", " 9-Tonemapper suite, Contrast, Saturation, Brightness, White Balance.");
        FILE.setComment("clouds", " Volumetric Clouds (Realistic Multi-Layer & SEUS PTGI Blocky), dynamic wind, sunset color shift, terrain shadows.");
        FILE.setComment("fog", " Height-bounded volumetric fog and atmospheric god rays.");
    }

    private static Path resolveConfigPath() {
        try {
            return FabricLoader.getInstance().getConfigDir().resolve("spectrart.toml");
        } catch (Throwable t) {
            return Path.of("config", "spectrart.toml");
        }
    }

    private static CommentedFileConfig loadFile(Path path) {
        CommentedFileConfig config = CommentedFileConfig.builder(path, TomlFormat.instance())
                .onFileNotFound(FileNotFoundAction.CREATE_EMPTY)
                .preserveInsertionOrder()
                .sync()
                .build();
        try {
            config.load();
        } catch (Exception e) {
            LOGGER.warn("Failed to read SpectraRT config {}: {}", path, e.toString());
        }
        return config;
    }

    private static Boolean fileBoolean(String tomlPath) {
        return FILE.contains(tomlPath) ? FILE.<Boolean>get(tomlPath) : null;
    }

    private static Number fileNumber(String tomlPath) {
        return FILE.contains(tomlPath) ? FILE.<Number>get(tomlPath) : null;
    }

    private static String fileString(String tomlPath) {
        return FILE.contains(tomlPath) ? FILE.<String>get(tomlPath) : null;
    }

    public interface RuntimeSetting<T> {
        String key();
        String tomlPath();
        T defaultValue();
        T get();
        void set(T value);
        void reloadFromSystemProperties();
        void writeToFile(CommentedConfig config);
    }

    public static final class BooleanSetting implements RuntimeSetting<Boolean> {
        private final String key;
        private final String tomlPath;
        private final boolean defaultValue;
        private volatile boolean value;

        private BooleanSetting(String key, String tomlPath, boolean defaultValue) {
            this.key = key;
            this.tomlPath = tomlPath;
            this.defaultValue = defaultValue;
            this.value = resolveInitial();
            SETTINGS.add(this);
        }

        @Override public String key() { return key; }
        @Override public String tomlPath() { return tomlPath; }
        @Override public Boolean defaultValue() { return defaultValue; }
        @Override public Boolean get() { return value; }
        public boolean value() { return value; }
        @Override public void set(Boolean value) {
            boolean newVal = value != null && value;
            if (this.value != newVal) {
                LOGGER.info("[SpectraRT] Setting changed: {} = {}", tomlPath, newVal);
            }
            this.value = newVal;
        }
        @Override public void reloadFromSystemProperties() {
            String prop = System.getProperty(key);
            this.value = prop != null ? Boolean.parseBoolean(prop) : defaultValue;
        }
        @Override public void writeToFile(CommentedConfig config) { config.set(tomlPath, value); }

        private boolean resolveInitial() {
            String prop = System.getProperty(key);
            if (prop != null) return Boolean.parseBoolean(prop);
            Boolean fromFile = fileBoolean(tomlPath);
            return fromFile != null ? fromFile : defaultValue;
        }
    }

    public static final class IntSetting implements RuntimeSetting<Integer> {
        private final String key;
        private final String tomlPath;
        private final int defaultValue;
        private final IntUnaryOperator clamp;
        private volatile int value;

        private IntSetting(String key, String tomlPath, int defaultValue, IntUnaryOperator clamp) {
            this.key = key;
            this.tomlPath = tomlPath;
            this.defaultValue = clamp.applyAsInt(defaultValue);
            this.clamp = clamp;
            this.value = resolveInitial();
            SETTINGS.add(this);
        }

        @Override public String key() { return key; }
        @Override public String tomlPath() { return tomlPath; }
        @Override public Integer defaultValue() { return defaultValue; }
        @Override public Integer get() { return value; }
        public int value() { return value; }
        @Override public void set(Integer value) {
            int newVal = clamp.applyAsInt(value != null ? value : defaultValue);
            if (this.value != newVal) {
                LOGGER.info("[SpectraRT] Setting changed: {} = {}", tomlPath, newVal);
            }
            this.value = newVal;
        }
        @Override public void reloadFromSystemProperties() {
            String prop = System.getProperty(key);
            if (prop != null) {
                try { this.value = clamp.applyAsInt(Integer.parseInt(prop)); } catch (NumberFormatException ignored) {}
            }
        }
        @Override public void writeToFile(CommentedConfig config) { config.set(tomlPath, value); }

        private int resolveInitial() {
            String prop = System.getProperty(key);
            if (prop != null) {
                try { return clamp.applyAsInt(Integer.parseInt(prop)); } catch (NumberFormatException ignored) {}
            }
            Number fromFile = fileNumber(tomlPath);
            return fromFile != null ? clamp.applyAsInt(fromFile.intValue()) : defaultValue;
        }
    }

    public static final class FloatSetting implements RuntimeSetting<Float> {
        private final String key;
        private final String tomlPath;
        private final float defaultValue;
        private final DoubleUnaryOperator toEngine;
        private final DoubleUnaryOperator fromEngine;
        private final DoubleUnaryOperator clamp;
        private volatile float value;

        private FloatSetting(String key, String tomlPath, float defaultValue, DoubleUnaryOperator toEngine, DoubleUnaryOperator fromEngine, DoubleUnaryOperator clamp) {
            this.key = key;
            this.tomlPath = tomlPath;
            this.defaultValue = (float) clamp.applyAsDouble(defaultValue);
            this.toEngine = toEngine;
            this.fromEngine = fromEngine;
            this.clamp = clamp;
            this.value = (float) toEngine.applyAsDouble(resolveInitial());
            SETTINGS.add(this);
        }

        @Override public String key() { return key; }
        @Override public String tomlPath() { return tomlPath; }
        @Override public Float defaultValue() { return defaultValue; }
        @Override public Float get() { return (float) fromEngine.applyAsDouble(value); }
        public float value() { return value; }
        @Override public void set(Float value) {
            double v = value != null ? value : defaultValue;
            float newVal = (float) toEngine.applyAsDouble(clamp.applyAsDouble(v));
            if (Math.abs(this.value - newVal) > 1.0e-5f) {
                LOGGER.info("[SpectraRT] Setting changed: {} = {}", tomlPath, (float) fromEngine.applyAsDouble(newVal));
            }
            this.value = newVal;
        }
        @Override public void reloadFromSystemProperties() {
            String prop = System.getProperty(key);
            if (prop != null) {
                try { this.value = (float) toEngine.applyAsDouble(clamp.applyAsDouble(Double.parseDouble(prop))); } catch (NumberFormatException ignored) {}
            }
        }
        @Override public void writeToFile(CommentedConfig config) { config.set(tomlPath, (double) fromEngine.applyAsDouble(value)); }

        private double resolveInitial() {
            String prop = System.getProperty(key);
            if (prop != null) {
                try { return clamp.applyAsDouble(Double.parseDouble(prop)); } catch (NumberFormatException ignored) {}
            }
            Number fromFile = fileNumber(tomlPath);
            return fromFile != null ? clamp.applyAsDouble(fromFile.doubleValue()) : defaultValue;
        }
    }

    public static final class StringSetting implements RuntimeSetting<String> {
        private final String key;
        private final String tomlPath;
        private final String defaultValue;
        private final UnaryOperator<String> sanitize;
        private volatile String value;

        private StringSetting(String key, String tomlPath, String defaultValue, UnaryOperator<String> sanitize) {
            this.key = key;
            this.tomlPath = tomlPath;
            this.defaultValue = sanitize.apply(defaultValue);
            this.sanitize = sanitize;
            this.value = resolveInitial();
            SETTINGS.add(this);
        }

        @Override public String key() { return key; }
        @Override public String tomlPath() { return tomlPath; }
        @Override public String defaultValue() { return defaultValue; }
        @Override public String get() { return value; }
        public String value() { return value; }
        @Override public void set(String value) {
            String newVal = sanitize.apply(value != null ? value : defaultValue);
            if (!newVal.equals(this.value)) {
                LOGGER.info("[SpectraRT] Setting changed: {} = {}", tomlPath, newVal);
            }
            this.value = newVal;
        }
        @Override public void reloadFromSystemProperties() {
            String prop = System.getProperty(key);
            this.value = sanitize.apply(prop != null ? prop : defaultValue);
        }
        @Override public void writeToFile(CommentedConfig config) { config.set(tomlPath, value); }

        private String resolveInitial() {
            String prop = System.getProperty(key);
            if (prop != null) return sanitize.apply(prop);
            String fromFile = fileString(tomlPath);
            return fromFile != null ? sanitize.apply(fromFile) : defaultValue;
        }
    }

    public static final class OptionalStringSetting implements RuntimeSetting<String> {
        private final String key;
        private final String tomlPath;
        private volatile String value;

        private OptionalStringSetting(String key, String tomlPath) {
            this.key = key;
            this.tomlPath = tomlPath;
            this.value = resolveInitial();
            SETTINGS.add(this);
        }

        @Override public String key() { return key; }
        @Override public String tomlPath() { return tomlPath; }
        @Override public String defaultValue() { return null; }
        @Override public String get() { return value; }
        public String value() { return value; }
        @Override public void set(String value) { this.value = value; }
        @Override public void reloadFromSystemProperties() { this.value = System.getProperty(key); }
        @Override public void writeToFile(CommentedConfig config) {
            if (value != null) config.set(tomlPath, value);
            else config.remove(tomlPath);
        }
        private String resolveInitial() {
            String prop = System.getProperty(key);
            return prop != null ? prop : fileString(tomlPath);
        }
    }

    public static final class EnumSetting<E extends Enum<E>> implements RuntimeSetting<E> {
        private final String key;
        private final String tomlPath;
        private final E defaultValue;
        private final Class<E> enumClass;
        private final java.util.function.Function<String, E> fromKey;
        private volatile E value;

        private EnumSetting(String key, String tomlPath, E defaultValue, Class<E> enumClass) {
            this(key, tomlPath, defaultValue, enumClass, null);
        }

        private EnumSetting(String key, String tomlPath, E defaultValue, Class<E> enumClass, java.util.function.Function<String, E> fromKey) {
            this.key = key;
            this.tomlPath = tomlPath;
            this.defaultValue = defaultValue;
            this.enumClass = enumClass;
            this.fromKey = fromKey;
            this.value = resolveInitial();
            SETTINGS.add(this);
        }

        @Override public String key() { return key; }
        @Override public String tomlPath() { return tomlPath; }
        @Override public E defaultValue() { return defaultValue; }
        @Override public E get() { return value; }
        public E value() { return value; }
        @Override public void set(E value) {
            E newVal = value != null ? value : defaultValue;
            if (this.value != newVal) {
                LOGGER.info("[SpectraRT] Setting changed: {} = {}", tomlPath, newVal.name());
            }
            this.value = newVal;
        }
        @Override public void reloadFromSystemProperties() {
            String prop = System.getProperty(key);
            if (prop != null) {
                if (fromKey != null) {
                    E mapped = fromKey.apply(prop);
                    if (mapped != null) {
                        this.value = mapped;
                        return;
                    }
                }
                try { this.value = Enum.valueOf(enumClass, prop); } catch (IllegalArgumentException ignored) {}
            }
        }
        @Override public void writeToFile(CommentedConfig config) {
            if (value != null) config.set(tomlPath, value.name());
            else config.remove(tomlPath);
        }
        private E resolveInitial() {
            String prop = System.getProperty(key);
            if (prop != null) {
                if (fromKey != null) {
                    E mapped = fromKey.apply(prop);
                    if (mapped != null) return mapped;
                }
                try { return Enum.valueOf(enumClass, prop); } catch (IllegalArgumentException ignored) {}
            }
            String fromFile = fileString(tomlPath);
            if (fromFile != null) {
                if (fromKey != null) {
                    E mapped = fromKey.apply(fromFile);
                    if (mapped != null) return mapped;
                }
                try { return Enum.valueOf(enumClass, fromFile); } catch (IllegalArgumentException ignored) {}
            }
            return defaultValue;
        }
    }

    public static final class Rt {
        public static final BooleanSetting ENABLED = bool("spectrart.rt", "enabled", true);
        public static final EnumSetting<RenderTier> RENDER_TIER = enumValue("spectrart.rt.renderTier", "render-tier", RenderTier.FULL_PATH_TRACING, RenderTier.class);
        public static final IntSetting WORKER_THREADS = intAtLeast("spectrart.rt.workerThreads", "worker-threads", defaultWorkerThreads(), 1);
        public static final StringSetting ACTIVE_PACK = string("spectrart.rt.activePack", "active-pack", "(Internal)", UnaryOperator.identity());

        private Rt() {}

        public static final class HybridRt {
            public static final BooleanSetting RT_SHADOWS = bool("spectrart.rt.hybrid.shadows", "hybrid.rt-shadows", true);
            public static final BooleanSetting RT_REFLECTIONS = bool("spectrart.rt.hybrid.reflections", "hybrid.rt-reflections", true);
            public static final BooleanSetting RT_AO = bool("spectrart.rt.hybrid.ao", "hybrid.rt-ao", true);
            public static final BooleanSetting REFRACTIONS = bool("spectrart.rt.hybrid.refractions", "hybrid.refractions", true);
            public static final EnumSetting<TextureResolution> SHADOW_RESOLUTION = enumValue("spectrart.rt.shadows.resolution", "shadows.resolution", TextureResolution.RES_2048, TextureResolution.class);
            private HybridRt() {}
        }

        public static final class Backend {
            public static final EnumSetting<BackendMode> MODE = enumValue("spectrart.rt.backend.mode", "backend.mode", BackendMode.HARDWARE_RT, BackendMode.class);
            private Backend() {}
        }

        public static final class Gi {
            public static final EnumSetting<GiMethod> METHOD = enumValue("spectrart.rt.gi.method", "gi.method", GiMethod.RESTIR_HARDWARE, GiMethod.class);
            public static final EnumSetting<ScaleResolution> RESOLUTION = enumValue("spectrart.rt.gi.resolution", "gi.resolution", ScaleResolution.FULL, ScaleResolution.class);
            public static final BooleanSetting NRC_ENABLED = bool("spectrart.rt.gi.nrcEnabled", "gi.nrc-enabled", false);
            public static final BooleanSetting MULTI_BOUNCE_COLORED = bool("spectrart.rt.gi.multiBounceColored", "gi.multi-bounce-colored", true);
            public static final BooleanSetting COLORED_LIGHTS_ENABLED = bool("spectrart.rt.gi.coloredLightsEnabled", "gi.colored-lights-enabled", true);
            public static final BooleanSetting DYNAMIC_HANDHELD_LIGHTS = bool("spectrart.rt.gi.dynamicHandheldLights", "gi.dynamic-handheld-lights", true);
            public static final BooleanSetting COLORED_EMISSIVE_LIGHTS = bool("spectrart.rt.gi.coloredEmissiveLights", "gi.colored-emissive-lights", true);
            public static final BooleanSetting STAINED_GLASS_TRANSMISSION = bool("spectrart.rt.gi.stainedGlassTransmission", "gi.stained-glass-transmission", true);
            public static final FloatSetting STAINED_GLASS_INTENSITY = clampedFloat("spectrart.rt.gi.stainedGlassIntensity", "gi.stained-glass-intensity", 1.0f, 0.0f, 3.0f);
            public static final BooleanSetting EMISSIVE_REDSTONE = bool("spectrart.rt.gi.emissiveRedstone", "gi.emissive-redstone", true);
            public static final BooleanSetting EMISSIVE_LAPIS = bool("spectrart.rt.gi.emissiveLapis", "gi.emissive-lapis", true);
            public static final BooleanSetting EMISSIVE_AMETHYST = bool("spectrart.rt.gi.emissiveAmethyst", "gi.emissive-amethyst", true);
            public static final BooleanSetting SSS_ENABLED = bool("spectrart.rt.gi.sssEnabled", "gi.sss-enabled", true);
            public static final FloatSetting SSS_STRENGTH = clampedFloat("spectrart.rt.gi.sssStrength", "gi.sss-strength", 1.0f, 0.0f, 3.0f);
            public static final FloatSetting FOLIAGE_TRANSLUCENCY = clampedFloat("spectrart.rt.gi.foliageTranslucency", "gi.foliage-translucency", 0.7f, 0.0f, 1.0f);
            public static final IntSetting SSGI_RAY_COUNT = clampedInt("spectrart.rt.gi.ssgiRayCount", "gi.ssgi-ray-count", 8, 1, 32);
            private Gi() {}
        }

        public static final class Ao {
            public static final EnumSetting<AoMethod> METHOD = enumValue("spectrart.rt.ao.method", "ao.method", AoMethod.HYBRID, AoMethod.class);
            public static final FloatSetting RADIUS = clampedFloat("spectrart.rt.ao.radius", "ao.radius", 1.5f, 0.2f, 5.0f);
            public static final IntSetting SAMPLES = clampedInt("spectrart.rt.ao.samples", "ao.samples", 2, 1, 8);
            public static final FloatSetting INTENSITY = clampedFloat("spectrart.rt.ao.intensity", "ao.intensity", 1.0f, 0.0f, 2.0f);
            private Ao() {}
        }

        public static final class Reflections {
            public static final EnumSetting<ReflectionMode> MODE = enumValue("spectrart.rt.reflections.mode", "reflections.mode", ReflectionMode.WORLD_SPACE_RT, ReflectionMode.class);
            public static final EnumSetting<ScaleResolution> RESOLUTION = enumValue("spectrart.rt.reflections.resolution", "reflections.resolution", ScaleResolution.FULL, ScaleResolution.class);
            public static final BooleanSetting WSR_ENABLED = bool("spectrart.rt.reflections.wsrEnabled", "reflections.wsr-enabled", true);
            public static final BooleanSetting SSR_ENABLED = bool("spectrart.rt.reflections.ssrEnabled", "reflections.ssr-enabled", true);
            public static final FloatSetting ROUGHNESS_SCALE = clampedFloat("spectrart.rt.reflections.roughnessScale", "reflections.roughness-scale", 1.0f, 0.0f, 2.0f);
            private Reflections() {}
        }

        public static final class Atmosphere {
            public static final FloatSetting RAYLEIGH_STRENGTH = clampedFloat("spectrart.rt.atmosphere.rayleighStrength", "atmosphere.rayleigh-strength", 1.0f, 0.0f, 3.0f);
            public static final FloatSetting MIE_STRENGTH = clampedFloat("spectrart.rt.atmosphere.mieStrength", "atmosphere.mie-strength", 1.0f, 0.0f, 3.0f);
            public static final BooleanSetting SUN_LIMB_DARKENING = bool("spectrart.rt.atmosphere.sunLimbDarkening", "atmosphere.sun-limb-darkening", true);
            public static final BooleanSetting MOON_PHASE_3D = bool("spectrart.rt.atmosphere.moonPhase3d", "atmosphere.moon-phase-3d", true);
            public static final BooleanSetting NEBULA_ENABLED = bool("spectrart.rt.atmosphere.nebulaEnabled", "atmosphere.nebula-enabled", true);
            public static final FloatSetting NEBULA_INTENSITY = clampedFloat("spectrart.rt.atmosphere.nebulaIntensity", "atmosphere.nebula-intensity", 1.0f, 0.0f, 3.0f);
            public static final BooleanSetting AURORA_ENABLED = bool("spectrart.rt.atmosphere.auroraEnabled", "atmosphere.aurora-enabled", true);
            public static final FloatSetting AURORA_INTENSITY = clampedFloat("spectrart.rt.atmosphere.auroraIntensity", "atmosphere.aurora-intensity", 1.0f, 0.0f, 3.0f);
            public static final FloatSetting AURORA_SPEED = clampedFloat("spectrart.rt.atmosphere.auroraSpeed", "atmosphere.aurora-speed", 1.0f, 0.1f, 3.0f);
            public static final BooleanSetting STARS_ENABLED = bool("spectrart.rt.atmosphere.starsEnabled", "atmosphere.stars-enabled", true);
            public static final FloatSetting STAR_DENSITY = clampedFloat("spectrart.rt.atmosphere.starDensity", "atmosphere.star-density", 1.0f, 0.1f, 3.0f);
            public static final FloatSetting STAR_BRIGHTNESS = clampedFloat("spectrart.rt.atmosphere.starBrightness", "atmosphere.star-brightness", 1.0f, 0.0f, 3.0f);
            public static final BooleanSetting MILKY_WAY_ENABLED = bool("spectrart.rt.atmosphere.milkyWayEnabled", "atmosphere.milky-way-enabled", true);
            public static final FloatSetting GALAXY_INTENSITY = clampedFloat("spectrart.rt.atmosphere.galaxyIntensity", "atmosphere.galaxy-intensity", 1.0f, 0.0f, 3.0f);
            public static final BooleanSetting RAINBOW_ENABLED = bool("spectrart.rt.atmosphere.rainbowEnabled", "atmosphere.rainbow-enabled", true);
            public static final FloatSetting RAINBOW_INTENSITY = clampedFloat("spectrart.rt.atmosphere.rainbowIntensity", "atmosphere.rainbow-intensity", 1.0f, 0.0f, 2.0f);
            private Atmosphere() {}
        }

                public static final class Weather {
            public static final EnumSetting<PuddleMode> PUDDLE_MODE = enumValue("spectrart.rt.weather.puddleMode", "weather.puddle-mode", PuddleMode.PUDDLES, PuddleMode.class);
            public static final BooleanSetting PUDDLES_ENABLED = bool("spectrart.rt.weather.puddlesEnabled", "weather.puddles-enabled", true);
            public static final FloatSetting PUDDLE_COVERAGE = clampedFloat("spectrart.rt.weather.puddleCoverage", "weather.puddle-coverage", 0.75f, 0.0f, 1.0f);
            public static final BooleanSetting CAMERA_DROPLETS_ENABLED = bool("spectrart.rt.weather.cameraDropletsEnabled", "weather.camera-droplets-enabled", true);
            public static final FloatSetting DROPLETS_INTENSITY = clampedFloat("spectrart.rt.weather.dropletsIntensity", "weather.droplets-intensity", 1.0f, 0.0f, 2.0f);
            public static final BooleanSetting WAVING_PLANTS_ENABLED = bool("spectrart.rt.weather.wavingPlantsEnabled", "weather.waving-plants-enabled", true);
            public static final BooleanSetting WAVING_LEAVES = bool("spectrart.rt.weather.wavingLeaves", "weather.waving-leaves", true);
            public static final FloatSetting WIND_SPEED = finiteFloat("spectrart.rt.weather.windSpeed", "weather.wind-speed", 1.0f);
            private Weather() {}
        }
        public static final class CaveDetection {
            public static final IntSetting HORIZONTAL_RADIUS = clampedInt("spectrart.rt.cave.horizontalRadius", "cave.horizontal-radius", 3, 1, 6);
            public static final IntSetting VERTICAL_RADIUS = clampedInt("spectrart.rt.cave.verticalRadius", "cave.vertical-radius", 2, 1, 4);
            public static final FloatSetting ENCLOSURE_THRESHOLD = clampedFloat("spectrart.rt.cave.enclosureThreshold", "cave.enclosure-threshold", 0.60f, 0.2f, 0.95f);
            public static final IntSetting MAX_SKY_LIGHT = clampedInt("spectrart.rt.cave.maxSkyLight", "cave.max-sky-light", 11, 0, 15);
            public static final FloatSetting ENTER_THRESHOLD = clampedFloat("spectrart.rt.cave.enterThreshold", "cave.enter-threshold", 0.65f, 0.3f, 0.95f);
            public static final FloatSetting EXIT_THRESHOLD = clampedFloat("spectrart.rt.cave.exitThreshold", "cave.exit-threshold", 0.35f, 0.05f, 0.60f);
            public static final FloatSetting TEMPORAL_SMOOTHING = clampedFloat("spectrart.rt.cave.temporalSmoothing", "cave.temporal-smoothing", 0.85f, 0.0f, 0.98f);
            private CaveDetection() {}
        }

        public static final class Water {
            public static final BooleanSetting WAVES_ENABLED = bool("spectrart.rt.water.wavesEnabled", "water.waves-enabled", true);
            public static final FloatSetting WAVE_HEIGHT = clampedFloat("spectrart.rt.water.waveHeight", "water.wave-height", 1.0f, 0.1f, 3.0f);
            public static final FloatSetting WAVE_SPEED = clampedFloat("spectrart.rt.water.waveSpeed", "water.wave-speed", 1.0f, 0.1f, 3.0f);
            public static final FloatSetting CLARITY = clampedFloat("spectrart.rt.water.clarity", "water.clarity", 0.85f, 0.1f, 1.0f);
            public static final BooleanSetting REFRACTION_ENABLED = bool("spectrart.rt.water.refractionEnabled", "water.refraction-enabled", true);
            public static final FloatSetting UNDERWATER_FOG_DENSITY = clampedFloat("spectrart.rt.water.underwaterFogDensity", "water.underwater-fog-density", 0.08f, 0.0f, 0.5f);
            public static final BooleanSetting CAUSTICS_ENABLED = bool("spectrart.rt.water.causticsEnabled", "water.caustics-enabled", true);
            public static final FloatSetting CAUSTICS_BRIGHTNESS = clampedFloat("spectrart.rt.water.causticsBrightness", "water.caustics-brightness", 1.0f, 0.0f, 3.0f);
            public static final FloatSetting CAUSTIC_INTENSITY = clampedFloat("spectrart.rt.water.causticIntensity", "water.caustic-intensity", 1.0f, 0.0f, 3.0f);
            public static final FloatSetting LARGE_SCALE_FREQ = clampedFloat("spectrart.rt.water.largeScaleFreq", "water.large-scale-freq", 0.25f, 0.05f, 1.0f);
            public static final FloatSetting MEDIUM_SCALE_FREQ = clampedFloat("spectrart.rt.water.mediumScaleFreq", "water.medium-scale-freq", 1.0f, 0.2f, 3.0f);
            public static final FloatSetting SMALL_SCALE_FREQ = clampedFloat("spectrart.rt.water.smallScaleFreq", "water.small-scale-freq", 2.5f, 0.5f, 6.0f);
            public static final FloatSetting WAVE_INFLUENCE = clampedFloat("spectrart.rt.water.waveInfluence", "water.wave-influence", 1.0f, 0.0f, 3.0f);
            public static final FloatSetting DISTORTION_STRENGTH = clampedFloat("spectrart.rt.water.distortionStrength", "water.distortion-strength", 0.85f, 0.0f, 2.0f);
            public static final FloatSetting DEPTH_ATTENUATION = clampedFloat("spectrart.rt.water.depthAttenuation", "water.depth-attenuation", 0.025f, 0.001f, 0.1f);
            public static final FloatSetting CONCENTRATION_SHARPNESS = clampedFloat("spectrart.rt.water.concentrationSharpness", "water.concentration-sharpness", 3.0f, 1.0f, 6.0f);
            public static final FloatSetting BRIGHTNESS_THRESHOLD = clampedFloat("spectrart.rt.water.brightnessThreshold", "water.brightness-threshold", 0.15f, 0.0f, 1.0f);
            public static final BooleanSetting UNDERWATER_GODRAYS = bool("spectrart.rt.water.underwaterGodRays", "water.underwater-god-rays", true);
            public static final BooleanSetting UNDERWATER_LIGHT_SHAFTS = bool("spectrart.rt.water.underwaterLightShafts", "water.underwater-light-shafts", true);
            public static final FloatSetting UNDERWATER_SHAFTS_INTENSITY = clampedFloat("spectrart.rt.water.underwaterShaftsIntensity", "water.underwater-shafts-intensity", 1.0f, 0.0f, 3.0f);
            private Water() {}
        }

        public static final class PostProcess {
            public static final BooleanSetting BLOOM_ENABLED = bool("spectrart.rt.post.bloomEnabled", "post.bloom-enabled", true);
            public static final FloatSetting BLOOM_THRESHOLD = clampedFloat("spectrart.rt.post.bloomThreshold", "post.bloom-threshold", 1.0f, 0.5f, 3.0f);
            public static final FloatSetting BLOOM_INTENSITY = clampedFloat("spectrart.rt.post.bloomIntensity", "post.bloom-intensity", 0.15f, 0.0f, 1.0f);
            public static final FloatSetting BLOOM_RADIUS = clampedFloat("spectrart.rt.post.bloomRadius", "post.bloom-radius", 1.0f, 0.1f, 3.0f);

            public static final BooleanSetting LENS_FLARE_ENABLED = bool("spectrart.rt.post.lensFlareEnabled", "post.lens-flare-enabled", true);
            public static final FloatSetting LENS_FLARE_INTENSITY = clampedFloat("spectrart.rt.post.lensFlareIntensity", "post.lens-flare-intensity", 0.5f, 0.0f, 2.0f);

            public static final BooleanSetting GOD_RAYS_ENABLED = bool("spectrart.rt.post.godRaysEnabled", "post.god-rays-enabled", true);
            public static final FloatSetting GOD_RAYS_INTENSITY = clampedFloat("spectrart.rt.post.godRaysIntensity", "post.god-rays-intensity", 1.0f, 0.0f, 3.0f);

            public static final BooleanSetting DOF_ENABLED = bool("spectrart.rt.post.dofEnabled", "post.dof-enabled", false);
            public static final BooleanSetting DOF_AUTO_FOCUS = bool("spectrart.rt.post.dofAutoFocus", "post.dof-auto-focus", true);
            public static final FloatSetting DOF_FOCUS_DISTANCE = clampedFloat("spectrart.rt.post.dofFocusDistance", "post.dof-focus-distance", 5.0f, 0.5f, 50.0f);
            public static final FloatSetting DOF_FOCAL_LENGTH = clampedFloat("spectrart.rt.post.dofFocalLength", "post.dof-focal-length", 50.0f, 10.0f, 200.0f);

            public static final BooleanSetting MOTION_BLUR_ENABLED = bool("spectrart.rt.post.motionBlurEnabled", "post.motion-blur-enabled", false);
            public static final FloatSetting MOTION_BLUR_STRENGTH = clampedFloat("spectrart.rt.post.motionBlurStrength", "post.motion-blur-strength", 0.5f, 0.0f, 1.0f);
            public static final IntSetting MOTION_BLUR_SAMPLES = clampedInt("spectrart.rt.post.motionBlurSamples", "post.motion-blur-samples", 8, 4, 16);

            public static final BooleanSetting VIGNETTE_ENABLED = bool("spectrart.rt.post.vignetteEnabled", "post.vignette-enabled", true);
            public static final BooleanSetting CHROMATIC_ABERRATION_ENABLED = bool("spectrart.rt.post.chromaticAberrationEnabled", "post.chromatic-aberration-enabled", false);
            private PostProcess() {}
        }

        public static final class ColorGrading {
            public static final EnumSetting<Tonemapper> TONEMAPPER = enumValue("spectrart.rt.color.tonemapper", "color.tonemapper", Tonemapper.AGX_PUNCHY, Tonemapper.class);
            public static final FloatSetting CONTRAST = clampedFloat("spectrart.rt.color.contrast", "color.contrast", 1.0f, 0.5f, 2.0f);
            public static final FloatSetting SATURATION = clampedFloat("spectrart.rt.color.saturation", "color.saturation", 1.0f, 0.0f, 2.0f);
            public static final FloatSetting BRIGHTNESS = clampedFloat("spectrart.rt.color.brightness", "color.brightness", 1.0f, 0.5f, 2.0f);
            public static final FloatSetting COLOR_TEMPERATURE = clampedFloat("spectrart.rt.color.temperature", "color.temperature", 6500.0f, 2000.0f, 12000.0f);
            private ColorGrading() {}
        }

        public static final class Ui {
            public static final FloatSetting GUI_OPACITY = clampedFloat("spectrart.rt.ui.guiOpacity", "ui.gui-opacity", 0.70f, 0.20f, 1.0f);
            public static final BooleanSetting BLURRY_BACKGROUND = bool("spectrart.rt.ui.blurryBackground", "ui.blurry-background", true);
            private Ui() {}
        }

        public static final class Overlay {
            public static final BooleanSetting BLOCK_OUTLINE_ENABLED = bool("spectrart.rt.overlay.blockOutline", "overlay.block-outline-enabled", true);
            private Overlay() {}
        }

        public static final class Composite {
            public static final IntSetting DEBUG_VIEW = intValue("spectrart.rt.debugView", "composite.debug-view", 0);
            public static final IntSetting SPP = intAtLeast("spectrart.rt.spp", "composite.spp", 1, 1);
            public static final IntSetting MAX_BOUNCES = clampedInt("spectrart.rt.maxBounces", "composite.max-bounces", 2, 1, 8);
            public static final BooleanSetting WATER_WAVES = bool("spectrart.rt.waterWaves", "composite.water-waves", true);
            public static final FloatSetting JITTER_SIGN_X = finiteFloat("spectrart.rt.jitterSignX", "composite.jitter-sign-x", 1.0f);
            public static final FloatSetting JITTER_SIGN_Y = finiteFloat("spectrart.rt.jitterSignY", "composite.jitter-sign-y", -1.0f);
            public static final FloatSetting TEMPORAL_ALPHA = clampedFloat("spectrart.rt.composite.temporalAlpha", "composite.temporal-alpha", 0.9f, 0.0f, 1.0f);
            public static final FloatSetting TEMPORAL_DISOCCLUSION = clampedFloat("spectrart.rt.composite.temporalDisocclusion", "composite.temporal-disocclusion", 0.1f, 0.0f, 1.0f);
            public static final BooleanSetting TEMPORAL_ACCUM = bool("spectrart.rt.composite.temporalAccum", "composite.temporal-accum", true);
            public static final FloatSetting MAX_RAY_DISTANCE = clampedFloat("spectrart.rt.composite.maxRayDistance", "composite.max-ray-distance", 512.0f, 16.0f, 2048.0f);
            public static final BooleanSetting TILE_JITTER = bool("spectrart.rt.tileJitter", "composite.tile-jitter", false);

            private Composite() {}
        }

        public static final class Pbr {
            public static final EnumSetting<PbrMode> MODE = enumValue("spectrart.rt.pbr.mode", "pbr.mode", PbrMode.INTEGRATED_AUTO, PbrMode.class);
            public static final EnumSetting<PbrFormat> FORMAT = enumValue("spectrart.rt.pbr.format", "pbr.format", PbrFormat.AUTO_DETECT, PbrFormat.class);
            public static final FloatSetting ROUGHNESS_SCALE = clampedFloat("spectrart.rt.pbr.roughnessScale", "pbr.roughness-scale", 1.0f, 0.0f, 2.0f);
            public static final FloatSetting SPECULAR_STRENGTH = clampedFloat("spectrart.rt.pbr.specularStrength", "pbr.specular-strength", 1.0f, 0.0f, 2.0f);
            public static final FloatSetting METALLIC_BOOST = clampedFloat("spectrart.rt.pbr.metallicBoost", "pbr.metallic-boost", 1.0f, 0.5f, 2.0f);
            public static final FloatSetting NORMAL_MAP_INTENSITY = clampedFloat("spectrart.rt.pbr.normalIntensity", "pbr.normal-intensity", 1.0f, 0.0f, 2.0f);
            public static final BooleanSetting INTEGRATED_NORMALS = bool("spectrart.rt.pbr.integratedNormals", "pbr.integrated-normals", true);
            public static final BooleanSetting POM_ENABLED = bool("spectrart.rt.pbr.pomEnabled", "pbr.pom-enabled", true);
            public static final FloatSetting POM_DEPTH = clampedFloat("spectrart.rt.pbr.pomDepth", "pbr.pom-depth", 0.25f, 0.0f, 1.0f);
            public static final IntSetting POM_QUALITY = clampedInt("spectrart.rt.pbr.pomQuality", "pbr.pom-quality", 32, 8, 128);
            public static final FloatSetting EMISSION_STRENGTH = clampedFloat("spectrart.rt.pbr.emissionStrength", "pbr.emission-strength", 1.0f, 0.0f, 5.0f);
            public static final BooleanSetting SSS_ENABLED = bool("spectrart.rt.pbr.sssEnabled", "pbr.sss-enabled", true);
            public static final FloatSetting SSS_STRENGTH = clampedFloat("spectrart.rt.pbr.sssStrength", "pbr.sss-strength", 1.0f, 0.0f, 3.0f);
            public static final IntSetting MAX_MATERIAL_RESOLUTION = clampedInt("spectrart.rt.pbr.maxMaterialResolution", "pbr.max-material-resolution", 256, 128, 1024);

            private Pbr() {}
        }

        public static final class Terrain {
            public static final IntSetting ASYNC_DISPATCH_PER_PASS = intAtLeast("spectrart.rt.asyncDispatchPerTick", "terrain.async-dispatch-per-tick", 32, 0);
            public static final IntSetting COMPLETION_RESULTS_PER_PASS = intAtLeast("spectrart.rt.sectionResultsPerTick", "terrain.section-results-per-tick", 32, 0);
            public static final IntSetting MAX_INFLIGHT_SECTIONS = intAtLeast("spectrart.rt.maxInflightSections", "terrain.max-inflight-sections", 32, 0);
            public static final IntSetting SECTION_TABLE_INITIAL_CAPACITY = intAtLeast("spectrart.rt.sectionTableInitialCapacity", "terrain.section-table-initial-capacity", 512, 1);
            public static final IntSetting REBASE_DISTANCE_BLOCKS = intAtLeast("spectrart.rt.rebaseDistanceBlocks", "terrain.rebase-distance-blocks", 128, 0);
            public static final BooleanSetting BLAS_COMPACTION = bool("spectrart.rt.blasCompaction", "terrain.blas-compaction", true);

            private Terrain() {}
        }

        public static final class Omm {
            public static final BooleanSetting ENABLED = bool("spectrart.rt.omm", "omm.enabled", true);
            public static final IntSetting SUBDIVISION = clampedInt("spectrart.rt.omm.subdivision", "omm.subdivision", 2, 0, 4);
            public static final FloatSetting REBUILD_BUDGET_US = clampedFloat("spectrart.rt.omm.rebuildBudgetUs", "omm.rebuild-budget-us", 500.0f, 0.0f, 5000.0f);
            public static final BooleanSetting STATS = bool("spectrart.rt.omm.stats", "omm.stats", false);
            private Omm() {}
        }

        public static final class Entities {
            public static final BooleanSetting ENABLED = bool("spectrart.rt.entities", "entities.enabled", true);
            public static final BooleanSetting GLOW_ENABLED = bool("spectrart.rt.entities.glow", "entities.glow-enabled", true);
            public static final FloatSetting GLOW_THRESHOLD = clampedFloat("spectrart.rt.entities.glowThreshold", "entities.glow-threshold", 0.50f, 0.0f, 1.0f);
            public static final BooleanSetting PARTICLES_ENABLED = bool("spectrart.rt.entities.particles", "entities.particles-enabled", true);
            public static final BooleanSetting NAME_TAGS_ENABLED = bool("spectrart.rt.entities.nameTags", "entities.name-tags-enabled", true);
            public static final IntSetting MAX_ORDINARY_ENTITIES = clampedInt("spectrart.rt.entities.maxOrdinaryEntities", "entities.max-ordinary-entities", 512, 16, 4096);
            public static final IntSetting MAX_BLOCK_ENTITIES = clampedInt("spectrart.rt.entities.maxBlockEntities", "entities.max-block-entities", 1024, 16, 8192);
            public static final IntSetting MAX_PARTICLES = clampedInt("spectrart.rt.entities.maxParticles", "entities.max-particles", 4096, 64, 32768);
            public static final IntSetting BE_VIEW_CHUNKS = clampedInt("spectrart.rt.entities.beViewChunks", "entities.be-view-chunks", 8, 1, 32);
            public static final IntSetting BE_BUILDS_PER_FRAME = clampedInt("spectrart.rt.entities.beBuildsPerFrame", "entities.be-builds-per-frame", 16, 1, 128);
            public static final BooleanSetting REFIT_ENABLED = bool("spectrart.rt.entities.refitEnabled", "entities.refit-enabled", true);
            public static final BooleanSetting CAPTURE_PARITY = bool("spectrart.rt.entities.captureParity", "entities.capture-parity", false);

            public static int maxEntities() { return MAX_ORDINARY_ENTITIES.value() + MAX_BLOCK_ENTITIES.value(); }
            public static int entityListCapacity() { return maxEntities() * 2; }
            public static int entityMapCapacity() { return maxEntities() * 4; }
            private Entities() {}
        }

        public static final class EntityTextures {
            public static final IntSetting MAX_TEXTURES = clampedInt("spectrart.rt.entityTextures.maxTextures", "entity-textures.max-textures", 2048, 64, 16384);
            public static final BooleanSetting PBR = bool("spectrart.rt.entityTextures.pbr", "entity-textures.pbr", true);
            private EntityTextures() {}
        }

        public static final class Lights {
            public static final IntSetting RIS_CANDIDATES = clampedInt("spectrart.rt.lights.risCandidates", "lights.ris-candidates", 8, 0, 64);
            public static final IntSetting DEBUG_MODE = clampedInt("spectrart.rt.lights.debugMode", "lights.debug-mode", 0, 0, 17);
            public static final BooleanSetting STATS = bool("spectrart.rt.lights.stats", "lights.stats", false);
            public static final BooleanSetting DUMP = bool("spectrart.rt.lights.dump", "lights.dump", false);
            public static final IntSetting DUMP_RADIUS = clampedInt("spectrart.rt.lights.dumpRadius", "lights.dump-radius", 64, 8, 256);
            public static final FloatSetting MIN_FILL_RATIO = clampedFloat("spectrart.rt.lights.minFillRatio", "lights.min-fill-ratio", 0.02f, 0.0f, 1.0f);
            private Lights() {}
        }

        public static final class DlssRr {
            public static final EnumSetting<SpectraRtConfig.Upscaler> MODE = enumValue("spectrart.rt.dlssRr.mode", "dlss-rr.mode", SpectraRtConfig.Upscaler.DLSS, SpectraRtConfig.Upscaler.class);
            public static final IntSetting PRESET = clampedInt("spectrart.rt.dlssRr.preset", "dlss-rr.preset", 0, 0, 11);
            public static final List<Integer> QUALITY_STEPS = List.of(3, 0, 1, 2, 5);
            public static final IntSetting QUALITY = intChoice("spectrart.rt.dlssRr.quality", "dlss-rr.quality", 0, QUALITY_STEPS);
            private DlssRr() {}
        }

        public static final class Denoise {
            public static final EnumSetting<DenoiserKind> MODE =
                    enumSetting("spectrart.rt.denoise.mode", "denoise.mode", DenoiserKind.AUTO,
                            DenoiserKind.class, DenoiserKind::fromKey);
            public static final FloatSetting FFX_TEMPORAL_WEIGHT_MAX =
                    clampedFloat("spectrart.rt.denoise.ffxTemporalWeightMax", "denoise.ffx-temporal-weight-max",
                            0.82f, 0.0f, 1.0f);
            public static final BooleanSetting FFX_REFLECTION_COMPOSITE =
                    bool("spectrart.rt.denoise.ffxReflectionComposite", "denoise.ffx-reflection-composite", true);
            public static final BooleanSetting AMD_FIDELITY_FX_RESIDUAL =
                    bool("spectrart.rt.denoise.amdFidelityFxResidual", "denoise.amd-fidelity-fx-residual", true);
            public static final IntSetting NRD_MAX_ACCUMULATED_FRAMES =
                    clampedInt("spectrart.rt.denoise.nrdMaxAccumulatedFrames", "denoise.nrd-max-accumulated-frames", 32, 1, 63);
            public static final BooleanSetting NRD_RESIDUAL_BILATERAL =
                    bool("spectrart.rt.denoise.nrdResidualBilateral", "denoise.nrd-residual-bilateral", false);
            private Denoise() {}
        }

        public static final class Upscale {
            public static final EnumSetting<UpscalerMode> MODE =
                    enumSetting("spectrart.rt.upscaler.mode", "upscaler.mode", UpscalerMode.AUTO,
                            UpscalerMode.class, UpscalerMode::fromKey);
            public static final IntSetting QUALITY =
                    clampedInt("spectrart.rt.upscaler.quality", "upscaler.quality", 1, 0, 4);
            public static final BooleanSetting SHARPEN =
                    bool("spectrart.rt.upscaler.sharpen", "upscaler.sharpen", true);
            public static final FloatSetting SHARPNESS =
                    clampedFloat("spectrart.rt.upscaler.sharpness", "upscaler.sharpness", 0.5f, 0.0f, 1.0f);

            /**
             * Maps SpectraRT quality index (0=Native, 1=Quality, 2=Balanced, 3=Performance, 4=UltraPerformance)
             * to NVIDIA NGX NVSDK_NGX_PerfQuality_Value enum:
             * 0 -> 5 (DLAA)
             * 1 -> 2 (MaxQuality)
             * 2 -> 1 (Balanced)
             * 3 -> 0 (MaxPerf)
             * 4 -> 3 (UltraPerformance)
             */
            public static int toNgxQuality(int spectraRtQuality) {
                return switch (spectraRtQuality) {
                    case 0 -> 5; // Native / DLAA -> NVSDK_NGX_PerfQuality_Value_DLAA
                    case 1 -> 2; // Quality -> NVSDK_NGX_PerfQuality_Value_MaxQuality
                    case 2 -> 1; // Balanced -> NVSDK_NGX_PerfQuality_Value_Balanced
                    case 3 -> 0; // Performance -> NVSDK_NGX_PerfQuality_Value_MaxPerf
                    case 4 -> 3; // Ultra Performance -> NVSDK_NGX_PerfQuality_Value_UltraPerformance
                    case 5 -> 5; // Direct DLAA pass-through
                    default -> 2;
                };
            }

            public static int fromNgxQuality(int ngxQuality) {
                return switch (ngxQuality) {
                    case 5 -> 0; // DLAA -> Native
                    case 2 -> 1; // MaxQuality -> Quality
                    case 1 -> 2; // Balanced -> Balanced
                    case 0 -> 3; // MaxPerf -> Performance
                    case 3 -> 4; // UltraPerformance -> Ultra Performance
                    default -> 1;
                };
            }

            private Upscale() {}
        }

        public static final class Fsr1 {
            public static final FloatSetting RENDER_SCALE = finiteFloat("spectrart.rt.fsr1.renderScale", "fsr1.render-scale", 0.77f);
            public static final IntSetting SHARPNESS = clampedInt("spectrart.rt.fsr1.sharpness", "fsr1.sharpness", 2, 0, 10);
            private Fsr1() {}
        }

        public static final class Fsr {
            public static final BooleanSetting ENABLED = bool("spectrart.rt.fsr.enabled", "fsr.enabled", false);
            public static final StringSetting PATH = string("spectrart.rt.fsr.path", "fsr.path", "", UnaryOperator.identity());
            public static final List<Integer> QUALITY_STEPS = List.of(0, 1, 2, 3);
            public static final IntSetting QUALITY = intChoice("spectrart.rt.fsr.quality", "fsr.quality", 0, QUALITY_STEPS);
            private Fsr() {}
        }

        public static final class Fg {
            public static final BooleanSetting ENABLED = bool("spectrart.rt.fg.enabled", "frame-generation.enabled", false);
            public static final EnumSetting<FrameGenerator> MODE = enumValue("spectrart.rt.fg.mode", "frame-generation.mode", FrameGenerator.OFF, FrameGenerator.class);
            public static final IntSetting MULTI_FRAME_COUNT = intAtLeast("spectrart.rt.fg.multiFrameCount", "frame-generation.multi-frame-count", 1, 1);
            private Fg() {}
        }

        public static final class Clouds {
            public static final BooleanSetting ENABLED = bool("spectrart.rt.clouds.enabled", "clouds.enabled", true);
            public static final EnumSetting<CloudStyle> STYLE = enumValue("spectrart.rt.clouds.style", "clouds.style", CloudStyle.REALISTIC, CloudStyle.class);
            public static final EnumSetting<TextureResolution> RESOLUTION = enumValue("spectrart.rt.clouds.resolution", "clouds.resolution", TextureResolution.RES_2048, TextureResolution.class);
            public static final IntSetting QUALITY = clampedInt("spectrart.rt.clouds.quality", "clouds.quality", 1, 0, 2); // 0=Low, 1=Medium, 2=High
            public static final FloatSetting COVERAGE = clampedFloat("spectrart.rt.clouds.coverage", "clouds.coverage", 0.48f, 0.0f, 1.0f);
            public static final FloatSetting DENSITY = clampedFloat("spectrart.rt.clouds.density", "clouds.density", 0.95f, 0.1f, 3.0f);
            public static final IntSetting HEIGHT = clampedInt("spectrart.rt.clouds.height", "clouds.height", 192, 64, 512);
            public static final IntSetting THICKNESS = clampedInt("spectrart.rt.clouds.thickness", "clouds.thickness", 176, 16, 384);
            public static final BooleanSetting MIST_ENABLED = bool("spectrart.rt.clouds.mistEnabled", "clouds.mist-enabled", true);
            public static final FloatSetting MIST_INTENSITY = clampedFloat("spectrart.rt.clouds.mistIntensity", "clouds.mist-intensity", 1.2f, 0.0f, 3.0f);

            public static final FloatSetting SHAPE = clampedFloat("spectrart.rt.clouds.shape", "clouds.shape", 0.15f, 0.0f, 2.0f);
            public static final FloatSetting BOTTOM_VARIATION = clampedFloat("spectrart.rt.clouds.bottomVariation", "clouds.bottom-variation", 0.43f, 0.0f, 2.0f);
            public static final FloatSetting DETAIL_STRENGTH = clampedFloat("spectrart.rt.clouds.detailStrength", "clouds.detail-strength", 1.65f, 0.0f, 2.0f);
            public static final FloatSetting EDGE_EROSION = clampedFloat("spectrart.rt.clouds.edgeErosion", "clouds.edge-erosion", 1.34f, 0.0f, 2.0f);

            public static final BooleanSetting SUNSET_COLORING = bool("spectrart.rt.clouds.sunsetColoring", "clouds.sunset-coloring", true);
            public static final BooleanSetting STORM_DARKENING = bool("spectrart.rt.clouds.stormDarkening", "clouds.storm-darkening", true);
            public static final BooleanSetting TERRAIN_SHADOWS = bool("spectrart.rt.clouds.terrainShadows", "clouds.terrain-shadows", true);
            public static final FloatSetting FLUFFINESS = clampedFloat("spectrart.rt.clouds.fluffiness", "clouds.fluffiness", 2.8f, 0.0f, 10.0f);

            // Blocky (SEUS PTGI-style 3D Block Formations) specific settings
            public static final FloatSetting BLOCKY_VOXEL_SIZE = clampedFloat("spectrart.rt.clouds.blockyVoxelSize", "clouds.blocky-voxel-size", 16.0f, 6.0f, 64.0f);
            public static final FloatSetting BLOCKY_POWDER = clampedFloat("spectrart.rt.clouds.blockyPowder", "clouds.blocky-powder", 1.2f, 0.0f, 3.0f);
            public static final FloatSetting BLOCKY_EDGE_SOFTNESS = clampedFloat("spectrart.rt.clouds.blockyEdgeSoftness", "clouds.blocky-edge-softness", 0.10f, 0.01f, 0.35f);

            public static final FloatSetting MACRO_SCALE = clampedFloat("spectrart.rt.clouds.macroScale", "clouds.macro-scale", 1.0f, 0.5f, 2.0f);
            public static final FloatSetting VERTICAL_SCALE = clampedFloat("spectrart.rt.clouds.verticalScale", "clouds.vertical-scale", 1.0f, 0.5f, 2.0f);
            public static final FloatSetting DISTANCE_FADE = clampedFloat("spectrart.rt.clouds.distanceFade", "clouds.distance-fade", 0.90f, 0.70f, 1.0f);

            public static final FloatSetting SHADOW_STRENGTH = clampedFloat("spectrart.rt.clouds.shadowStrength", "clouds.shadow-strength", 1.0f, 0.0f, 2.0f);
            public static final FloatSetting SUN_SCATTERING = clampedFloat("spectrart.rt.clouds.sunScattering", "clouds.sun-scattering", 1.0f, 0.5f, 2.0f);
            public static final FloatSetting AMBIENT_LIGHT = clampedFloat("spectrart.rt.clouds.ambientLight", "clouds.ambient-light", 1.0f, 0.5f, 2.0f);
            public static final FloatSetting AERIAL_STRENGTH = clampedFloat("spectrart.rt.clouds.aerialStrength", "clouds.aerial-strength", 1.0f, 0.5f, 2.0f);

            private Clouds() {}
        }

        public static final class Fog {
            public static final BooleanSetting ENABLED = bool("spectrart.rt.fog", "fog.enabled", true);
            public static final FloatSetting DENSITY = clampedFloat("spectrart.rt.fog.density", "fog.density", 9.856799e-4f, 0.0f, 0.02f);
            public static final FloatSetting AMBIENT_DENSITY_FLOOR = clampedFloat("spectrart.rt.fog.ambientDensityFloor", "fog.ambient-density-floor", 0.04f, 0.0f, 1.0f);
            public static final FloatSetting AMBIENT_LIGHT_COUPLING = clampedFloat("spectrart.rt.fog.ambientLightCoupling", "fog.ambient-light-coupling", 0.01f, 0.0f, 0.25f);
            public static final FloatSetting HEIGHT_FALLOFF = clampedFloat("spectrart.rt.fog.heightFalloff", "fog.height-falloff", 0.04f, 0.0f, 0.1f);
            public static final FloatSetting VERTICAL_OPTICAL_DEPTH = clampedFloat("spectrart.rt.fog.verticalOpticalDepth", "fog.vertical-optical-depth", 2.0f, 1.0f, 12.0f);
            public static final FloatSetting NOISE_STRENGTH = clampedFloat("spectrart.rt.fog.noiseStrength", "fog.noise-strength", 0.94f, 0.0f, 1.0f);
            public static final FloatSetting NOISE_SCALE = clampedFloat("spectrart.rt.fog.noiseScale", "fog.noise-scale", 0.04f, 0.002f, 0.04f);
            public static final IntSetting BASE_HEIGHT = clampedInt("spectrart.rt.fog.baseHeight", "fog.base-height", 56, -64, 320);

            public static final BooleanSetting GOD_RAYS_ENABLED = bool("spectrart.rt.fog.godRaysEnabled", "fog.god-rays-enabled", true);
            public static final FloatSetting GOD_RAYS_INTENSITY = clampedFloat("spectrart.rt.fog.godRaysIntensity", "fog.god-rays-intensity", 1.0f, 0.0f, 3.0f);
            public static final BooleanSetting ATMOSPHERIC_GOD_RAYS_ENABLED = bool("spectrart.rt.fog.atmosphericGodRaysEnabled", "fog.atmospheric-god-rays-enabled", true);
            public static final FloatSetting ATMOSPHERIC_GOD_RAYS_INTENSITY = clampedFloat("spectrart.rt.fog.atmosphericGodRaysIntensity", "fog.atmospheric-god-rays-intensity", 1.0f, 0.0f, 3.0f);

            private Fog() {}
        }

        public static final class Reflex {
            public static final BooleanSetting ENABLED = bool("spectrart.rt.reflex", "reflex.enabled", false);
            public static final BooleanSetting LOW_LATENCY_BOOST = bool("spectrart.rt.reflex.boost", "reflex.low-latency-boost", false);
            public static final IntSetting MINIMUM_INTERVAL_US = intAtLeast("spectrart.rt.reflex.minIntervalUs", "reflex.minimum-interval-us", 0, 0);

            private Reflex() {}
        }

        public static final class Exposure {
            public static final BooleanSetting AUTO_ENABLED = bool("spectrart.rt.exposure.autoEnabled", "exposure.auto-enabled", false);
            public static final StringSetting MODE = string("spectrart.rt.exposure.mode", "exposure.mode", "natural", Exposure::sanitizeMode);
            public static final FloatSetting MANUAL_EV = clampedFloat("spectrart.rt.exposure.manualEv", "exposure.manual-ev", 12.5f, -5.0f, 20.0f);
            public static final FloatSetting EV_BIAS = clampedFloat("spectrart.rt.exposure.evBias", "exposure.ev-bias", 0.0f, -5.0f, 5.0f);
            public static final FloatSetting ADAPT_SPEED = clampedFloat("spectrart.rt.exposure.adaptSpeed", "exposure.adapt-speed", 1.5f, 0.1f, 10.0f);
            public static final FloatSetting KEY = exposureScale("spectrart.rt.exposure.key", "exposure.key", 0.18f);
            public static final FloatSetting ADAPT_DARKEN = exposureScale("spectrart.rt.exposure.adaptDarken", "exposure.adapt-darken", 0.8f);
            public static final FloatSetting ADAPT_BRIGHTEN = exposureScale("spectrart.rt.exposure.adaptBrighten", "exposure.adapt-brighten", 0.4f);
            public static final FloatSetting LOW_PERCENTILE = clampedFloat("spectrart.rt.exposure.lowPercentile", "exposure.low-percentile", 0.15f, 0.0f, 1.0f);
            public static final FloatSetting HIGH_PERCENTILE = clampedFloat("spectrart.rt.exposure.highPercentile", "exposure.high-percentile", 0.85f, 0.0f, 1.0f);
            public static final IntSetting STRIDE = clampedInt("spectrart.rt.exposure.stride", "exposure.stride", 2, 1, 8);
            public static final FloatSetting CENTER_WEIGHT_SIGMA = clampedFloat("spectrart.rt.exposure.centerWeightSigma", "exposure.center-weight-sigma", 0.35f, 0.01f, 2.0f);
            public static final FloatSetting CENTER_WEIGHT_FLOOR = clampedFloat("spectrart.rt.exposure.centerWeightFloor", "exposure.center-weight-floor", 0.15f, 0.0f, 1.0f);
            public static final FloatSetting SKY_WEIGHT_CAP = clampedFloat("spectrart.rt.exposure.skyWeightCap", "exposure.sky-weight-cap", 0.05f, 0.0f, 1.0f);
            public static final FloatSetting EMISSIVE_WEIGHT_CAP = clampedFloat("spectrart.rt.exposure.emissiveWeightCap", "exposure.emissive-weight-cap", 0.10f, 0.0f, 1.0f);
            public static final BooleanSetting PRE_EXPOSURE = bool("spectrart.rt.exposure.preExposure", "exposure.pre-exposure", false);

            private Exposure() {}

            public static float minEv() {
                return dev.comfyfluffy.spectrart.rt.RtLookPackage.current().exposure().minEv();
            }
            public static float maxEv() {
                return dev.comfyfluffy.spectrart.rt.RtLookPackage.current().exposure().maxEv();
            }
            public static String curve() {
                return dev.comfyfluffy.spectrart.rt.RtLookPackage.current().exposure().curve();
            }
            public static float clampScale(float value) {
                return Math.clamp(value, 1.0e-8f, 1.0e8f);
            }
            private static String sanitizeMode(String value) {
                if ("auto".equalsIgnoreCase(value)) return "auto";
                if ("natural".equalsIgnoreCase(value)) return "natural";
                if ("manual".equalsIgnoreCase(value)) return "manual";
                return "natural";
            }

            public static ExposureMode getExposureMode() {
                if (!AUTO_ENABLED.value()) {
                    String m = MODE.get();
                    if ("manual".equalsIgnoreCase(m)) return ExposureMode.MANUAL;
                    return ExposureMode.NATURAL;
                }
                return ExposureMode.AUTO;
            }

            public static void setExposureMode(ExposureMode mode) {
                if (mode == ExposureMode.AUTO) {
                    AUTO_ENABLED.set(true);
                    MODE.set("auto");
                } else if (mode == ExposureMode.NATURAL) {
                    AUTO_ENABLED.set(false);
                    MODE.set("natural");
                } else {
                    AUTO_ENABLED.set(false);
                    MODE.set("manual");
                }
            }
        }

        public static final class Tonemap {
            public static final FloatSetting GAMMA = clampedFloat("spectrart.rt.tonemap.gamma", "tonemap.gamma", 1.0f, 0.1f, 5.0f);
            private Tonemap() {}
        }

        public static final class FrameStats {
            public static final BooleanSetting ENABLED = bool("spectrart.rt.frameStats", "frame-stats.enabled", false);
            private FrameStats() {}
        }

        public static final class Screenshots {
            public static final BooleanSetting EXR_ENABLED = bool("spectrart.rt.screenshots.exr", "screenshots.exr-enabled", false);
            private Screenshots() {}
        }

        public static final class Diagnostics {
            public static final BooleanSetting HEAVY_CRASH_DIAGNOSTICS = bool("spectrart.rt.heavyCrashDiagnostics", "diagnostics.heavy-crash-diagnostics", false);
            private Diagnostics() {}
        }

        public static final class Hdr {
            public static final BooleanSetting ENABLED = bool("spectrart.rt.hdr", "hdr.enabled", false);
            public static final FloatSetting UI_NITS = clampedFloat("spectrart.rt.hdr.uiNits", "hdr.ui-nits", 200.0f, 80.0f, 500.0f);
            public static final List<Integer> PEAK_NITS_STEPS = List.of(500, 1000, 2000, 4000);
            public static final IntSetting PEAK_NITS = clampedInt("spectrart.rt.hdr.peakNits", "hdr.peak-nits", 1000, 80, 4000);

            private static volatile boolean SWAPCHAIN_PQ_AVAILABLE = false;
            private static volatile boolean SWAPCHAIN_PQ_ACTIVE = false;

            private Hdr() {}

            public static void setSwapchainPqAvailable(boolean available) { SWAPCHAIN_PQ_AVAILABLE = available; }
            public static void setSwapchainPqActive(boolean active) { SWAPCHAIN_PQ_ACTIVE = active; }
            public static boolean swapchainPqAvailable() { return SWAPCHAIN_PQ_AVAILABLE; }
            public static boolean swapchainPqActive() { return SWAPCHAIN_PQ_ACTIVE; }
            public static boolean enabled() { return SWAPCHAIN_PQ_ACTIVE && ENABLED.value(); }
            public static float uiNits() { return UI_NITS.value(); }
        }
    }

    public static final class Ngx {
        public static final OptionalStringSetting PATH = optionalString("spectrart.ngx.path", "ngx.path");
        private Ngx() {}
    }



    private static <T extends Enum<T>> EnumSetting<T> enumSetting(String key, String tomlPath, T fallback,
                                                                  Class<T> enumClass,
                                                                  java.util.function.Function<String, T> fromKey) {
        return new EnumSetting<>(key, tomlPath, fallback, enumClass, fromKey);
    }

    private static <T extends Enum<T>> EnumSetting<T> enumValue(String key, String tomlPath, T fallback, Class<T> enumClass) {
        return new EnumSetting<>(key, tomlPath, fallback, enumClass, s -> {
            try {
                return Enum.valueOf(enumClass, s.toUpperCase(java.util.Locale.ROOT));
            } catch (Exception e) {
                return fallback;
            }
        });
    }

    

    private static BooleanSetting bool(String key, String tomlPath, boolean fallback) {
        return new BooleanSetting(key, tomlPath, fallback);
    }

    private static StringSetting string(String key, String tomlPath, String fallback, UnaryOperator<String> sanitize) {
        return new StringSetting(key, tomlPath, fallback, sanitize);
    }

    private static OptionalStringSetting optionalString(String key, String tomlPath) {
        return new OptionalStringSetting(key, tomlPath);
    }

    private static IntSetting intValue(String key, String tomlPath, int fallback) {
        return new IntSetting(key, tomlPath, fallback, v -> v);
    }

    private static IntSetting intAtLeast(String key, String tomlPath, int fallback, int min) {
        return new IntSetting(key, tomlPath, fallback, v -> Math.max(min, v));
    }

    private static IntSetting intChoice(String key, String tomlPath, int fallback, List<Integer> choices) {
        return new IntSetting(key, tomlPath, fallback, v -> choices.contains(v) ? v : fallback);
    }

    private static IntSetting clampedInt(String key, String tomlPath, int fallback, int min, int max) {
        return new IntSetting(key, tomlPath, fallback, v -> Math.clamp(v, min, max));
    }

    private static FloatSetting finiteFloat(String key, String tomlPath, float fallback) {
        return new FloatSetting(key, tomlPath, fallback, v -> v, v -> v, v -> Double.isFinite(v) ? v : fallback);
    }

    private static FloatSetting exposureScale(String key, String tomlPath, float fallback) {
        return new FloatSetting(key, tomlPath, fallback, v -> v, v -> v, v -> Math.clamp(v, 1.0e-4, 1.0e4));
    }

    private static FloatSetting clampedFloat(String key, String tomlPath, float fallback, float min, float max) {
        return new FloatSetting(key, tomlPath, fallback, v -> v, v -> v, v -> Math.clamp(v, min, max));
    }

    private static FloatSetting radians(String key, String tomlPath, float fallbackDegrees) {
        return new FloatSetting(key, tomlPath, fallbackDegrees, Math::toRadians, Math::toDegrees, v -> Double.isFinite(v) ? v : 0.0);
    }

    private static int defaultWorkerThreads() {
        return Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 1, 4);
    }
}
