package dev.comfyfluffy.spectrart.rt.pipeline;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vulkan.VulkanDevice;
import dev.comfyfluffy.spectrart.SpectraRtConfig;
import dev.comfyfluffy.spectrart.SpectraRtMod;
import dev.comfyfluffy.spectrart.fsr.FsrLibrary;
import dev.comfyfluffy.spectrart.fsr.FsrRuntime;
import dev.comfyfluffy.spectrart.mixin.GpuDeviceAccessor;
import dev.comfyfluffy.spectrart.rt.RtContext;
import dev.comfyfluffy.spectrart.rt.accel.RtImage;
import org.lwjgl.vulkan.VK10;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * AMD FidelityFX Super Resolution 2 / 3 temporal upscaler pipeline.
 *
 * <p>Interfaces with {@code fsrshim.dll} and {@code amd_fidelityfx_vk.dll} to perform
 * temporal super-resolution reconstruction using color, linear depth, and motion vectors.
 */
public final class RtFsrUpscaler {
    public static final RtFsrUpscaler INSTANCE = new RtFsrUpscaler();

    private static final int FLAG_HIGH_DYNAMIC_RANGE = 1;
    private static final int FLAG_DEPTH_INVERTED = 8;
    private static final int FLAG_DEPTH_INFINITE = 16;
    private static final int FLAG_AUTO_EXPOSURE = 32;
    // bit0 HDR | bit3 DEPTH_INVERTED | bit4 DEPTH_INFINITE | bit5 AUTO_EXPOSURE = 57
    private static final int CONTEXT_FLAGS = 57;
    private static final float CAMERA_NEAR = 0.08f;

    private FsrLibrary lib;
    private MemorySegment context = MemorySegment.NULL;
    private boolean initialized;
    private boolean failed;
    private boolean resetAccumulation = true;
    private long lastFrameNanos;
    private int contextDisplayWidth = -1;
    private int contextDisplayHeight = -1;

    private RtFsrUpscaler() {
    }

    public static boolean enabled() {
        SpectraRtConfig.UpscalerMode mode = SpectraRtConfig.Rt.Upscale.MODE.value();
        return (mode == SpectraRtConfig.UpscalerMode.FSR2
                || mode == SpectraRtConfig.UpscalerMode.TAAU
                || SpectraRtConfig.Rt.Fsr.ENABLED.value()
                || (mode == SpectraRtConfig.UpscalerMode.AUTO && !RtDlssSr.INSTANCE.isAvailable() && FsrRuntime.platformSupported()))
                && FsrRuntime.platformSupported();
    }

    public static int quality() {
        int q = SpectraRtConfig.Rt.Upscale.QUALITY.value();
        return switch (q) {
            case 0 -> 1; // Native / Quality -> FSR Quality (1.5x)
            case 1 -> 1; // Quality
            case 2 -> 2; // Balanced
            case 3 -> 3; // Performance
            case 4 -> 4; // Ultra Performance
            default -> 1;
        };
    }

    public void requestReset() {
        this.resetAccumulation = true;
    }

    public boolean isReady() {
        return this.initialized && !this.failed && !isNull(this.context);
    }

    public int[] queryRenderSize(int displayWidth, int displayHeight) {
        if (!enabled() || this.failed || !FsrRuntime.platformSupported()) {
            return null;
        }
        if (!(((GpuDeviceAccessor) RenderSystem.getDevice()).spectrart$getBackend() instanceof VulkanDevice device)) {
            return null;
        }

        try {
            this.ensureInitialized(device);
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment outWidth = arena.allocate(ValueLayout.JAVA_INT);
                MemorySegment outHeight = arena.allocate(ValueLayout.JAVA_INT);
                int rc = this.lib.queryRenderSize(quality(), displayWidth, displayHeight, outWidth, outHeight);
                if (rc != 0) {
                    throw new IllegalStateException("fsrshim_query_render_size failed: " + rc + " last=" + this.lib.lastResult());
                }

                int renderWidth = outWidth.get(ValueLayout.JAVA_INT, 0L);
                int renderHeight = outHeight.get(ValueLayout.JAVA_INT, 0L);
                if (renderWidth <= 0 || renderHeight <= 0) {
                    throw new IllegalStateException("fsrshim_query_render_size returned invalid size " + renderWidth + "x" + renderHeight);
                }

                return new int[]{renderWidth, renderHeight};
            }
        } catch (Throwable t) {
            this.failed = true;
            SpectraRtMod.LOGGER.error("FSR render-size query failed; falling back to native scale", t);
            return null;
        }
    }

    public boolean ensureFeature(int displayWidth, int displayHeight) {
        if (!enabled() || this.failed) {
            return false;
        }
        if (!(((GpuDeviceAccessor) RenderSystem.getDevice()).spectrart$getBackend() instanceof VulkanDevice device)) {
            return false;
        }

        try {
            this.ensureInitialized(device);
            if (this.contextDisplayWidth != displayWidth || this.contextDisplayHeight != displayHeight || isNull(this.context)) {
                this.releaseContext(device);
                this.context = this.lib.createUpscaler(displayWidth, displayHeight, displayWidth, displayHeight, CONTEXT_FLAGS);
                if (isNull(this.context)) {
                    throw new IllegalStateException("fsrshim_create_upscaler failed: last=" + this.lib.lastResult());
                }

                this.contextDisplayWidth = displayWidth;
                this.contextDisplayHeight = displayHeight;
                this.resetAccumulation = true;
                SpectraRtMod.LOGGER.info("AMD FSR upscaler context created for {}x{}", displayWidth, displayHeight);
            }
            return true;
        } catch (Throwable t) {
            this.failed = true;
            SpectraRtMod.LOGGER.error("FSR setup failed; RT composite continues without it", t);
            return false;
        }
    }

    public boolean evaluate(long cmd,
                            RtImage color,
                            RtImage depth,
                            RtImage motion,
                            RtImage reactive,
                            RtImage out,
                            int renderWidth,
                            int renderHeight,
                            int displayWidth,
                            int displayHeight,
                            float jitterX,
                            float jitterY,
                            float fovY) {
        if (!this.isReady()) {
            return false;
        }
        try {
            long now = System.nanoTime();
            float frameMs = this.lastFrameNanos == 0L ? 16.6f : Math.clamp((float) (now - this.lastFrameNanos) / 1_000_000.0f, 0.1f, 200.0f);
            this.lastFrameNanos = now;

            // VK formats:
            // R16G16B16A16_SFLOAT = 97
            // R32_SFLOAT = 100
            // R16G16_SFLOAT = 83
            // R8G8B8A8_UNORM = 37
            // R8_UNORM = 9
            int rc = this.lib.dispatchUpscale(
                    this.context,
                    cmd,
                    color.image,
                    VK10.VK_FORMAT_R16G16B16A16_SFLOAT,
                    depth.image,
                    VK10.VK_FORMAT_R32_SFLOAT,
                    motion.image,
                    VK10.VK_FORMAT_R16G16_SFLOAT,
                    reactive == null ? 0L : reactive.image,
                    reactive == null ? 0 : VK10.VK_FORMAT_R8_UNORM,
                    out.image,
                    VK10.VK_FORMAT_R16G16B16A16_SFLOAT,
                    renderWidth,
                    renderHeight,
                    displayWidth,
                    displayHeight,
                    jitterX,
                    jitterY,
                    frameMs,
                    this.resetAccumulation ? 1 : 0,
                    Float.MAX_VALUE,
                    CAMERA_NEAR,
                    fovY
            );
            this.resetAccumulation = false;
            if (rc != 0) {
                throw new IllegalStateException("fsrshim_dispatch_upscale failed: " + rc + " last=" + this.lib.lastResult());
            }
            return true;
        } catch (Throwable t) {
            this.failed = true;
            SpectraRtMod.LOGGER.error("FSR dispatch failed; RT composite continues without it", t);
            return false;
        }
    }

    public boolean releaseIfDisabled() {
        if (!enabled() && !isNull(this.context)) {
            if (((GpuDeviceAccessor) RenderSystem.getDevice()).spectrart$getBackend() instanceof VulkanDevice device) {
                this.releaseContext(device);
                SpectraRtMod.LOGGER.info("FSR upscaler context released: FSR turned off");
                return true;
            }
        }
        return false;
    }

    public void destroy() {
        if (((GpuDeviceAccessor) RenderSystem.getDevice()).spectrart$getBackend() instanceof VulkanDevice device) {
            this.releaseContext(device);
        }
        this.initialized = false;
        this.lib = null;
    }

    private void ensureInitialized(VulkanDevice device) {
        if (!this.initialized) {
            this.lib = FsrRuntime.INSTANCE.acquire(device);
            if (this.lib == null) {
                throw new IllegalStateException("FSR runtime unavailable; FSR upscaling cannot initialize");
            }
            this.initialized = true;
        }
    }

    private void releaseContext(VulkanDevice device) {
        if (!isNull(this.context)) {
            RtContext ctx = RtContext.currentOrNull();
            if (ctx != null && ctx.device() == device) {
                ctx.waitIdle();
            } else {
                VK10.vkDeviceWaitIdle(device.vkDevice());
            }
            this.lib.destroyUpscaler(this.context);
            this.context = MemorySegment.NULL;
        }
        this.contextDisplayWidth = -1;
        this.contextDisplayHeight = -1;
        this.lastFrameNanos = 0L;
    }

    private static boolean isNull(MemorySegment segment) {
        return segment == null || segment.equals(MemorySegment.NULL);
    }
}
