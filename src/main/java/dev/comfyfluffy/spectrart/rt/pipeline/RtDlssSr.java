package dev.comfyfluffy.spectrart.rt.pipeline;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vulkan.VulkanDevice;
import dev.comfyfluffy.spectrart.SpectraRtConfig;
import dev.comfyfluffy.spectrart.SpectraRtMod;
import dev.comfyfluffy.spectrart.mixin.GpuDeviceAccessor;
import dev.comfyfluffy.spectrart.ngx.NgxLibrary;
import dev.comfyfluffy.spectrart.ngx.NgxRuntime;
import dev.comfyfluffy.spectrart.rt.accel.RtImage;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import org.lwjgl.vulkan.VK10;

/**
 * DLSS Super Resolution (DLSS 2 / SR) backend for rasterized or hybrid rendering.
 * Runs standard DLSS upscaling using color, depth, and 2D motion vectors.
 */
public final class RtDlssSr {
    public static final RtDlssSr INSTANCE = new RtDlssSr();

    private static final int FEATURE_FLAG_IS_HDR = 1 << 0;
    private static final int FEATURE_FLAG_MV_LOW_RES = 1 << 1;
    private static final int FEATURE_FLAG_DEPTH_INVERTED = 1 << 3;
    private static final int FEATURE_FLAG_AUTO_EXPOSURE = 1 << 6;
    private static final int FEATURE_FLAGS = FEATURE_FLAG_MV_LOW_RES
            | FEATURE_FLAG_DEPTH_INVERTED | FEATURE_FLAG_AUTO_EXPOSURE;

    private NgxLibrary lib;
    private MemorySegment feature = MemorySegment.NULL;
    private boolean initialized;
    private boolean failed;
    private boolean loggedAvailable;

    private int featureRenderWidth = -1;
    private int featureRenderHeight = -1;
    private int featureDisplayWidth = -1;
    private int featureDisplayHeight = -1;
    private int featureQuality = Integer.MIN_VALUE;
    private int featurePreset = Integer.MIN_VALUE;

    private boolean resetHistory;
    private long lastFrameNanos;

    private RtDlssSr() {}

    public boolean isReady() {
        return initialized && !failed && !isNull(feature);
    }

    public void requestReset() {
        this.resetHistory = true;
    }

    public boolean isAvailable() {
        ensureInitialized();
        return initialized && !failed && lib != null && lib.dlssAvailable();
    }

    private void ensureInitialized() {
        if (initialized || failed) return;
        if (((GpuDeviceAccessor) RenderSystem.getDevice()).spectrart$getBackend() instanceof VulkanDevice device) {
            this.lib = NgxRuntime.INSTANCE.acquire(device);
            if (this.lib == null || !this.lib.dlssAvailable()) {
                return;
            }
            this.initialized = true;
            if (!loggedAvailable) {
                loggedAvailable = true;
                SpectraRtMod.LOGGER.info("DLSS Super Resolution (DLSS 2) available for rasterized rendering");
            }
        }
    }

    public boolean queryOptimalRenderSize(int displayWidth, int displayHeight, int quality, int[] outSize) {
        ensureInitialized();
        if (!isAvailable()) return false;
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment outW = arena.allocate(ValueLayout.JAVA_INT);
            MemorySegment outH = arena.allocate(ValueLayout.JAVA_INT);
            MemorySegment outSharp = arena.allocate(ValueLayout.JAVA_FLOAT);
            int ngxQuality = (quality <= 4) ? SpectraRtConfig.Rt.Upscale.toNgxQuality(quality) : quality;
            int res = lib.queryOptimal(displayWidth, displayHeight, ngxQuality, outW, outH, outSharp);
            if (res != 0) return false;
            outSize[0] = outW.get(ValueLayout.JAVA_INT, 0);
            outSize[1] = outH.get(ValueLayout.JAVA_INT, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public boolean ensureFeature(long cmd, int renderWidth, int renderHeight, int displayWidth, int displayHeight) {
        ensureInitialized();
        if (!isAvailable()) return false;
        int quality = SpectraRtConfig.Rt.Upscale.toNgxQuality(SpectraRtConfig.Rt.Upscale.QUALITY.value());
        if (renderWidth == displayWidth && renderHeight == displayHeight) {
            quality = 5; // NVSDK_NGX_PerfQuality_Value_DLAA
        }
        int preset = SpectraRtConfig.Rt.DlssRr.PRESET.value();
        if (!isNull(feature) && featureRenderWidth == renderWidth && featureRenderHeight == renderHeight
                && featureDisplayWidth == displayWidth && featureDisplayHeight == displayHeight
                && featureQuality == quality && featurePreset == preset) {
            return true;
        }
        destroyFeature();
        try {
            MemorySegment f = lib.createDlss(cmd, renderWidth, renderHeight, displayWidth, displayHeight, quality, FEATURE_FLAGS, preset);
            if (isNull(f)) {
                this.failed = true;
                return false;
            }
            this.feature = f;
            this.featureRenderWidth = renderWidth;
            this.featureRenderHeight = renderHeight;
            this.featureDisplayWidth = displayWidth;
            this.featureDisplayHeight = displayHeight;
            this.featureQuality = quality;
            this.featurePreset = preset;
            this.resetHistory = true;
            return true;
        } catch (Throwable t) {
            this.failed = true;
            return false;
        }
    }

    public boolean evaluate(long cmd, RtImage color, RtImage depth, RtImage motion, RtImage out,
                            int renderWidth, int renderHeight, int displayWidth, int displayHeight,
                            float jitterX, float jitterY) {
        return evaluate(cmd, color.view, color.image, VK10.VK_FORMAT_R16G16B16A16_SFLOAT,
                depth.view, depth.image, VK10.VK_FORMAT_R32_SFLOAT,
                motion.view, motion.image,
                out.view, out.image, VK10.VK_FORMAT_R16G16B16A16_SFLOAT,
                renderWidth, renderHeight, displayWidth, displayHeight,
                jitterX, jitterY);
    }

    public boolean evaluate(long cmd, long colorView, long colorImage, int colorFormat,
                            long depthView, long depthImage, int depthFormat,
                            long motionView, long motionImage,
                            long outView, long outImage, int outFormat,
                            int renderWidth, int renderHeight, int displayWidth, int displayHeight,
                            float jitterX, float jitterY) {
        if (!isReady()) return false;
        try {
            long now = System.nanoTime();
            float frameMs = lastFrameNanos == 0 ? 16.6f : Math.clamp((float) ((now - lastFrameNanos) / 1.0e6), 0.1f, 100.0f);
            lastFrameNanos = now;
            int reset = resetHistory ? 1 : 0;
            resetHistory = false;
            int res = lib.evaluate(cmd, feature,
                    colorView, colorImage, colorFormat,
                    depthView, depthImage, depthFormat,
                    motionView, motionImage, VK10.VK_FORMAT_R16G16_SFLOAT,
                    outView, outImage, outFormat,
                    renderWidth, renderHeight, displayWidth, displayHeight,
                    jitterX, jitterY, 1.0f, 1.0f, reset, frameMs);
            return res == 0;
        } catch (Throwable t) {
            return false;
        }
    }

    public void destroyFeature() {
        if (lib != null && !isNull(feature)) {
            try {
                lib.release(feature);
            } catch (Throwable ignored) {}
            feature = MemorySegment.NULL;
        }
    }

    private static boolean isNull(MemorySegment seg) {
        return seg == null || seg.equals(MemorySegment.NULL) || seg.address() == 0L;
    }
}
