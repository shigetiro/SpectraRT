package dev.comfyfluffy.spectrart.rt.pipeline;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vulkan.VulkanDevice;
import dev.comfyfluffy.spectrart.SpectraRtConfig;
import dev.comfyfluffy.spectrart.SpectraRtMod;
import dev.comfyfluffy.spectrart.fsr.FsrLibrary;
import dev.comfyfluffy.spectrart.fsr.FsrRuntime;
import dev.comfyfluffy.spectrart.mixin.GpuDeviceAccessor;
import dev.comfyfluffy.spectrart.rt.RtContext;
import org.lwjgl.vulkan.VK10;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * AMD FidelityFX Super Resolution 3 (FSR 3) optical flow frame interpolation pipeline.
 *
 * <p>Interfaces with {@code fsrshim.dll} to synthesize intermediate frames using depth,
 * motion vectors, and camera transformation vectors.
 */
public final class RtFsrFrameGen {
    public static final RtFsrFrameGen INSTANCE = new RtFsrFrameGen();
    public static final int MAX_GENERATED_FRAMES = 1;

    private static final int FLAG_DEPTH_INVERTED = 8;
    private static final int FLAG_DEPTH_INFINITE = 16;
    private static final int FLAG_HIGH_DYNAMIC_RANGE = 32;
    private static final int CONTEXT_FLAGS_SDR = 24; // DEPTH_INVERTED | DEPTH_INFINITE
    private static final int CONTEXT_FLAGS_HDR = 56; // DEPTH_INVERTED | DEPTH_INFINITE | HDR
    private static final float CAMERA_NEAR = 0.05f;

    private FsrLibrary lib;
    private MemorySegment context = MemorySegment.NULL;
    private boolean initialized;
    private boolean failed;
    private boolean resetRequested = true;
    private long frameId;
    private long lastFrameNanos;
    private float smoothedFrameMs;
    private int lastNumGenerated = -1;
    private int contextDisplayWidth = -1;
    private int contextDisplayHeight = -1;
    private int contextRenderWidth = -1;
    private int contextRenderHeight = -1;
    private int contextFormat = Integer.MIN_VALUE;

    public static boolean enabled() {
        return SpectraRtConfig.Rt.Fg.ENABLED.value()
                && SpectraRtConfig.Rt.Fg.MODE.value() == SpectraRtConfig.FrameGenerator.AMD_FSR3;
    }

    private RtFsrFrameGen() {
    }

    public int effectiveGeneratedCount() {
        return Math.clamp(SpectraRtConfig.Rt.Fg.MULTI_FRAME_COUNT.value(), 1, 1);
    }

    public boolean isReady() {
        return this.initialized && !this.failed && !isNull(this.context);
    }

    public boolean featureReadyFor(int displayWidth, int displayHeight, int renderWidth, int renderHeight, int format) {
        return this.isReady()
                && this.contextDisplayWidth == displayWidth
                && this.contextDisplayHeight == displayHeight
                && this.contextRenderWidth == renderWidth
                && this.contextRenderHeight == renderHeight
                && this.contextFormat == format;
    }

    public boolean ensureFeature(int displayWidth, int displayHeight, int renderWidth, int renderHeight, int backbufferFormat) {
        if (!enabled() || this.failed) {
            return false;
        }
        if (!(((GpuDeviceAccessor) RenderSystem.getDevice()).spectrart$getBackend() instanceof VulkanDevice device)) {
            return false;
        }

        try {
            if (!this.initialized) {
                this.lib = FsrRuntime.INSTANCE.acquire(device);
                if (this.lib == null) {
                    throw new IllegalStateException("FSR runtime unavailable; FSR FG cannot initialize");
                }
                this.initialized = true;
            }

            if (!this.featureReadyFor(displayWidth, displayHeight, renderWidth, renderHeight, backbufferFormat)) {
                this.releaseContext(device);
                boolean hdr = backbufferFormat == VK10.VK_FORMAT_R16G16B16A16_SFLOAT;
                this.context = this.lib.createFg(renderWidth, renderHeight, displayWidth, displayHeight, backbufferFormat, hdr ? CONTEXT_FLAGS_HDR : CONTEXT_FLAGS_SDR);
                if (isNull(this.context)) {
                    throw new IllegalStateException("fsrshim_create_fg failed: last=" + this.lib.lastResult());
                }

                this.contextDisplayWidth = displayWidth;
                this.contextDisplayHeight = displayHeight;
                this.contextRenderWidth = renderWidth;
                this.contextRenderHeight = renderHeight;
                this.contextFormat = backbufferFormat;
                this.resetRequested = true;
                this.frameId = 0L;
                SpectraRtMod.LOGGER.info("FSR FG context created: {}x{} (render {}x{}, backbuffer format {})",
                        displayWidth, displayHeight, renderWidth, renderHeight, backbufferFormat);
            }

            return true;
        } catch (Throwable t) {
            this.failed = true;
            SpectraRtMod.LOGGER.error("FSR FG setup failed; frame generation disabled", t);
            return false;
        }
    }

    public boolean prepareAndGenerate(
            long cmd,
            long depthImage,
            long mvImage,
            int renderWidth,
            int renderHeight,
            float jitterX,
            float jitterY,
            float fovY,
            float[] camPos,
            float[] camUp,
            float[] camRight,
            float[] camForward,
            long presentImage,
            int presentFormat,
            long[] outputs,
            int numGenerated,
            int width,
            int height,
            boolean hdr
    ) {
        if (!this.isReady() || numGenerated < 1 || numGenerated > 1) {
            return false;
        }
        try {
            long now = System.nanoTime();
            float rawFrameMs = this.lastFrameNanos == 0L ? 16.6f : Math.clamp((float) (now - this.lastFrameNanos) / 1_000_000.0f, 0.1f, 200.0f);
            this.lastFrameNanos = now;
            this.smoothedFrameMs = this.smoothedFrameMs <= 0.0f ? rawFrameMs : 0.75f * this.smoothedFrameMs + 0.25f * rawFrameMs;
            float frameMs = this.smoothedFrameMs;
            this.frameId++;

            try (Arena arena = Arena.ofConfined()) {
                MemorySegment pos = vec3(arena, camPos);
                MemorySegment up = vec3(arena, camUp);
                MemorySegment right = vec3(arena, camRight);
                MemorySegment forward = vec3(arena, camForward);
                int rc = this.lib.fgPrepare(
                        this.context,
                        cmd,
                        depthImage,
                        VK10.VK_FORMAT_R32_SFLOAT,
                        mvImage,
                        VK10.VK_FORMAT_R16G16_SFLOAT,
                        renderWidth,
                        renderHeight,
                        jitterX,
                        jitterY,
                        frameMs,
                        Float.MAX_VALUE,
                        CAMERA_NEAR,
                        fovY,
                        this.frameId,
                        pos,
                        up,
                        right,
                        forward
                );
                if (rc != 0) {
                    throw new IllegalStateException("fsrshim_fg_prepare failed: " + rc + " last=" + this.lib.lastResult());
                }

                boolean multiplierChanged = this.lastNumGenerated > 0 && this.lastNumGenerated != numGenerated;
                this.lastNumGenerated = numGenerated;
                MemorySegment outArray = arena.allocate(ValueLayout.JAVA_LONG, (long) numGenerated);

                for (int i = 0; i < numGenerated; i++) {
                    outArray.setAtIndex(ValueLayout.JAVA_LONG, (long) i, outputs[i]);
                }

                rc = this.lib.fgGenerate(
                        this.context,
                        cmd,
                        presentImage,
                        presentFormat,
                        outArray,
                        presentFormat,
                        numGenerated,
                        width,
                        height,
                        this.frameId,
                        hdr ? 1 : 0,
                        (!this.resetRequested && !multiplierChanged) ? 0 : 1
                );
                if (rc != 0) {
                    throw new IllegalStateException("fsrshim_fg_generate failed: " + rc + " last=" + this.lib.lastResult());
                }
            }

            this.resetRequested = false;
            return true;
        } catch (Throwable t) {
            this.failed = true;
            SpectraRtMod.LOGGER.error("FSR FG dispatch failed; frame generation disabled", t);
            return false;
        }
    }

    private static MemorySegment vec3(Arena arena, float[] v) {
        MemorySegment seg = arena.allocate(ValueLayout.JAVA_FLOAT, 3L);
        seg.setAtIndex(ValueLayout.JAVA_FLOAT, 0L, v[0]);
        seg.setAtIndex(ValueLayout.JAVA_FLOAT, 1L, v[1]);
        seg.setAtIndex(ValueLayout.JAVA_FLOAT, 2L, v[2]);
        return seg;
    }

    public void requestReset() {
        this.resetRequested = true;
    }

    public void destroy() {
        if (((GpuDeviceAccessor) RenderSystem.getDevice()).spectrart$getBackend() instanceof VulkanDevice device) {
            this.releaseContext(device);
        }
        this.initialized = false;
        this.lib = null;
    }

    private void releaseContext(VulkanDevice device) {
        if (!isNull(this.context)) {
            RtContext ctx = RtContext.currentOrNull();
            if (ctx != null && ctx.device() == device) {
                ctx.waitIdle();
            } else {
                VK10.vkDeviceWaitIdle(device.vkDevice());
            }

            this.lib.destroyFg(this.context);
            this.context = MemorySegment.NULL;
        }

        this.contextDisplayWidth = -1;
        this.contextDisplayHeight = -1;
        this.contextRenderWidth = -1;
        this.contextRenderHeight = -1;
        this.contextFormat = Integer.MIN_VALUE;
        this.lastFrameNanos = 0L;
        this.smoothedFrameMs = 0.0f;
    }

    private static boolean isNull(MemorySegment segment) {
        return segment == null || segment.equals(MemorySegment.NULL);
    }
}
