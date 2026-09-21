package dev.comfyfluffy.spectrart.rt.pipeline;

import com.mojang.blaze3d.vulkan.VulkanCommandEncoder;
import dev.comfyfluffy.spectrart.SpectraRtConfig;
import dev.comfyfluffy.spectrart.SpectraRtMod;
import dev.comfyfluffy.spectrart.rt.RtContext;
import dev.comfyfluffy.spectrart.rt.RtDebugLabels;
import dev.comfyfluffy.spectrart.rt.RtGpuExecutor;
import dev.comfyfluffy.spectrart.rt.RtSceneUnits;
import dev.comfyfluffy.spectrart.rt.RtLookPackage;
import dev.comfyfluffy.spectrart.rt.accel.RtBuffer;
import dev.comfyfluffy.spectrart.rt.accel.RtImage;
import dev.comfyfluffy.spectrart.rt.gen.ExposureStateData;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkBufferCopy;
import org.lwjgl.vulkan.VkBufferMemoryBarrier;
import org.lwjgl.vulkan.VkClearColorValue;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkImageSubresourceRange;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Objects;

/** Owns the display exposure value shared by the RT compositor's display-mapping passes. */
public final class RtExposure {
    private RtImage image;
    private RtBuffer histogram;
    private RtBuffer state;
    private ReadbackSlot[] stateReadbacks;
    private int stateReadbackIndex = -1;
    private ReadbackSlot pendingStateReadback;
    private ExposureStateData completedState;
    private RtExposurePipeline pipeline;
    private boolean logged;
    private long lastFrameNanos;
    private long lastDiagLogNanos;
    private String cachedCurveSpec;
    private ExposureCurve cachedCurve;
    private boolean resetRequested = true;
    private int resetSequence;
    /** This frame's latched pre-exposure; see {@link #beginFrame(RtGpuExecutor.GraphicsUseWaiter)}. */
    private float framePreExposure = 1.0f;

    private static final long DIAG_LOG_INTERVAL_NANOS = 1_000_000_000L;
    private static final int STATE_READBACK_RING = 6;

    private static final class ReadbackSlot {
        final RtBuffer buffer;
        final RtGpuExecutor.TrackedGraphicsUse graphicsUse = new RtGpuExecutor.TrackedGraphicsUse();
        boolean valid;
        int resetSequence;

        ReadbackSlot(RtBuffer buffer) {
            this.buffer = buffer;
        }
    }

    public RtImage image() {
        return image;
    }

    public boolean ready() {
        return image != null;
    }

    public RtBuffer stateBuffer() {
        return state;
    }

    /** Immutable exposure values attached to a residual-exposed EXR capture. */
    public record CaptureMetadata(
            float preExposure,
            float residualExposure,
            float absoluteExposure,
            String mode,
            float evScene,
            float evTarget,
            float evApplied
    ) {
    }

    /**
     * Snapshot the controller after the capture copy has completed.
     *
     * <p>{@code residualExposure} is read from the same 1x1 GPU image that the display shader samples.
     * The absolute multiplier can therefore be reconstructed exactly as
     * {@code preExposure * residualExposure}, even when auto exposure corrected a stale prediction.
     */
    public CaptureMetadata captureMetadata(float residualExposure) {
        if (!Float.isFinite(residualExposure) || residualExposure <= 0.0f) {
            throw new IllegalArgumentException("Invalid residual exposure " + residualExposure);
        }
        Mode currentMode = mode();
        float pre = preExposure();
        float absolute = pre * residualExposure;
        if (currentMode != Mode.AUTO || state == null || state.mapped == 0L) {
            float ev = manualEv();
            return new CaptureMetadata(pre, residualExposure, absolute, currentMode.configName,
                    Float.NaN, ev, ev);
        }
        state.invalidate();
        ExposureStateData snapshot = readState();
        return new CaptureMetadata(pre, residualExposure, absolute, currentMode.configName,
                snapshot.evScene(), snapshot.evTarget(), snapshot.evApplied());
    }

    public void ensureResources(RtContext ctx) {
        if (image == null) {
            image = ctx.createStorageImage(1, 1, VK10.VK_FORMAT_R32_SFLOAT, "display exposure");
        }
        if (state == null) {
            state = ctx.createBuffer(ExposureStateData.BYTE_SIZE,
                    VK10.VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK10.VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
                    true, "exposure state");
            resetAutoHistory();
        }
        if (stateReadbacks == null) {
            ReadbackSlot[] created = new ReadbackSlot[STATE_READBACK_RING];
            try {
                for (int i = 0; i < created.length; i++) {
                    created[i] = new ReadbackSlot(ctx.createReadbackBuffer(
                            ExposureStateData.BYTE_SIZE, "exposure state readback " + i));
                }
            } catch (Throwable t) {
                for (ReadbackSlot slot : created) {
                    if (slot != null) {
                        slot.buffer.destroy();
                    }
                }
                throw t;
            }
            stateReadbacks = created;
        }
        if (histogram == null) {
            histogram = ctx.createBuffer(768L * Integer.BYTES,
                    VK10.VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK10.VK_BUFFER_USAGE_TRANSFER_DST_BIT, false,
                    "exposure histogram");
        }
        if (pipeline == null) {
            pipeline = RtExposurePipeline.create(ctx);
        }
        logOnce();
    }

    public void record(RtContext ctx, VkCommandBuffer cmd, MemoryStack stack,
                       RtImage traceColor, RtImage guideDepth, RtImage guideAlbedo) {
        if (image == null) {
            throw new IllegalStateException("RT exposure image not created");
        }
        recordAuto(ctx, cmd, stack, traceColor, guideDepth, guideAlbedo);
    }

    public void destroy() {
        if (pipeline != null) {
            pipeline.destroy();
            pipeline = null;
        }
        if (histogram != null) {
            histogram.destroy();
            histogram = null;
        }
        if (state != null) {
            state.destroy();
            state = null;
        }
        if (stateReadbacks != null) {
            for (ReadbackSlot slot : stateReadbacks) {
                slot.buffer.destroy();
            }
            stateReadbacks = null;
        }
        if (image != null) {
            image.destroy();
            image = null;
        }
        resetRequested = true;
        resetSequence = 0;
        stateReadbackIndex = -1;
        pendingStateReadback = null;
        completedState = null;
        framePreExposure = 1.0f;
    }

    // Manual mode's exposure scale: converts dialed-in scene EV into absolute exposure multiplier
    // (0.18 * 2^-EV) so the user gets a constant, static target without dynamic adaptation.
    private float manualExposureScale() {
        float ev = (mode() == Mode.NATURAL) ? naturalEv() : manualEv();
        if (ev < 2.0f && mode() == Mode.MANUAL) {
            ev = 13.5f; // Unmigrated legacy 0.0 EV default safeguard
        }
        return SpectraRtConfig.Rt.Exposure.clampScale(0.18f * (float) Math.pow(2.0, -(ev - evBias())));
    }

    private void recordAuto(RtContext ctx, VkCommandBuffer cmd, MemoryStack stack,
                            RtImage traceColor, RtImage guideDepth, RtImage guideAlbedo) {
        if (pipeline == null || histogram == null || state == null) {
            throw new IllegalStateException("RT auto exposure resources not created");
        }
        pipeline.setResources(traceColor.view, guideDepth.view, guideAlbedo.view,
                histogram, image.view, state);
        try (RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, "exposure histogram clear")) {
            VK10.vkCmdFillBuffer(cmd, histogram.handle, 0, histogram.size, 0);
        }
        VulkanCommandEncoder.memoryBarrier(cmd, stack);
        AutoConfig config = autoConfig();
        pipeline.dispatchHistogram(cmd, traceColor.width, traceColor.height, config);
        VulkanCommandEncoder.memoryBarrier(cmd, stack);
        pipeline.dispatchResolve(cmd, config, frameTimeSeconds());
        logDiagnosticsIfDue();
    }

    /**
     * Copies the GPU-owned controller state into this frame's guarded host-readback slot. The slot is not
     * consumed until its graphics timeline value completes, so the host never races the live storage buffer.
     */
    public void recordStateReadback(VkCommandBuffer cmd, MemoryStack stack) {
        if (mode() != Mode.AUTO || pendingStateReadback == null) {
            return;
        }
        VkBufferMemoryBarrier.Buffer toTransfer = VkBufferMemoryBarrier.calloc(1, stack);
        toTransfer.get(0).sType$Default()
                .srcAccessMask(VK10.VK_ACCESS_SHADER_WRITE_BIT)
                .dstAccessMask(VK10.VK_ACCESS_TRANSFER_READ_BIT)
                .srcQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED)
                .dstQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED)
                .buffer(state.handle)
                .offset(0L)
                .size(ExposureStateData.BYTE_SIZE);
        VK10.vkCmdPipelineBarrier(cmd, VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                VK10.VK_PIPELINE_STAGE_TRANSFER_BIT, 0, null, toTransfer, null);

        VkBufferCopy.Buffer copy = VkBufferCopy.calloc(1, stack)
                .srcOffset(0L).dstOffset(0L).size(ExposureStateData.BYTE_SIZE);
        VK10.vkCmdCopyBuffer(cmd, state.handle, pendingStateReadback.buffer.handle, copy);
    }

    /** Attach the readback copy only after the command buffer has been accepted for frame submission. */
    public void markStateReadbackUse(RtGpuExecutor.GraphicsUse graphicsUse) {
        if (pendingStateReadback == null) {
            return;
        }
        pendingStateReadback.resetSequence = resetSequence;
        pendingStateReadback.valid = true;
        pendingStateReadback.graphicsUse.mark(graphicsUse);
        pendingStateReadback = null;
    }

    /**
     * Throttled log of the controller's internal EVs, gated
     * behind the frame-stats toggle since that's the existing "I want renderer internals" switch.
     * Uses the latest completed timeline-guarded readback. It can be a few frames stale without racing
     * the GPU, which is sufficient for diagnostics.
     */
    private void logDiagnosticsIfDue() {
        if (!SpectraRtConfig.Rt.FrameStats.ENABLED.value() || completedState == null) {
            return;
        }
        long now = System.nanoTime();
        if (lastDiagLogNanos != 0L && now - lastDiagLogNanos < DIAG_LOG_INTERVAL_NANOS) {
            return;
        }
        lastDiagLogNanos = now;
        ExposureStateData snapshot = completedState;
        float evScene = snapshot.evScene();
        float evTarget = snapshot.evTarget();
        float evApplied = snapshot.evApplied();
        float clipLowFrac = snapshot.clipLowFrac();
        float clipHighFrac = snapshot.clipHighFrac();
        float skyScale = snapshot.meteringSkyScale();
        float skyFrac = snapshot.meteringSkyFrac();
        float curveCompensation = snapshot.curveCompensation();
        float effectiveSlope = snapshot.effectiveSlope();
        float emissiveScale = snapshot.meteringEmissiveScale();
        float emissiveFrac = snapshot.meteringEmissiveFrac();
        AutoConfig cfg = autoConfig();
        boolean pinnedLow = evTarget <= cfg.minEv() + 0.01f;
        boolean pinnedHigh = evTarget >= cfg.maxEv() - 0.01f;
        // evScene is EV100; evTarget/evApplied are log2 of the absolute
        // exposure multiplier, i.e. pre-exposure already divided back out, so they stay comparable
        // across frames regardless of what preExposure happened to be.
        SpectraRtMod.LOGGER.info(
                "RT exposure diag: evScene(EV100)={} evTarget={}{} evApplied={} preExposure={} "
                        + "clipLow={}% clipHigh={}% skyScale={} skyWeight={}% emissiveScale={} "
                        + "emissiveWeight={}% curveComp={} effectiveSlope={}",
                fmt(evScene), fmt(evTarget), pinnedLow ? " (at minEv clamp)" : pinnedHigh ? " (at maxEv clamp)" : "",
                fmt(evApplied), fmt(preExposure()), fmt(clipLowFrac * 100.0f), fmt(clipHighFrac * 100.0f),
                fmt(skyScale), fmt(skyFrac * 100.0f), fmt(emissiveScale),
                fmt(emissiveFrac * 100.0f), fmt(curveCompensation), fmt(effectiveSlope));
    }

    private static String fmt(float v) {
        return String.format(java.util.Locale.ROOT, "%.2f", v);
    }

    /**
     * One-line summary for the F3 debug screen ({@code RtExposureDebugEntry}). Unlike
     * {@link #logDiagnosticsIfDue()} this is not throttled and not gated on
     * {@code SpectraRtConfig.Rt.FrameStats.ENABLED} -- F3 only calls it once the player has enabled
     * that entry, and the game's own render cadence is throttle enough. Returns {@code null} when
     * there is nothing meaningful to show yet (state buffer not created).
     */
    public String debugSummaryLine() {
        if (state == null) {
            return null;
        }
        if (mode() != Mode.AUTO) {
            float ev = (mode() == Mode.NATURAL) ? naturalEv() : manualEv();
            return String.format(java.util.Locale.ROOT, "Exposure: %s %s EV", mode().configName, fmt(ev));
        }
        ExposureStateData snapshot = completedState;
        if (snapshot == null) {
            return null;
        }
        float evScene = snapshot.evScene();
        float evTarget = snapshot.evTarget();
        float evApplied = snapshot.evApplied();
        AutoConfig cfg = autoConfig();
        String clamp = evTarget <= cfg.minEv() + 0.01f ? " (min clamp)"
                : evTarget >= cfg.maxEv() - 0.01f ? " (max clamp)" : "";
        return String.format(java.util.Locale.ROOT, "Exposure: EV100 %s, applied %s EV%s",
                fmt(evScene), fmt(evApplied), clamp);
    }

    private float frameTimeSeconds() {
        long now = System.nanoTime();
        float dt = lastFrameNanos == 0L ? 1.0f / 60.0f
                : Math.clamp((now - lastFrameNanos) / 1_000_000_000.0f, 1.0f / 240.0f, 0.25f);
        lastFrameNanos = now;
        return dt;
    }

    private void resetAutoHistory() {
        if (state == null || state.mapped == 0L) {
            return;
        }
        // Under physical units this seed can be ~15 EV off for an auto-mode daylight scene, since
        // manual-ev defaults to 0. That is a two-frame transient, not a bug: initialized == 0 makes the
        // resolve snap to its computed target rather than smooth toward it, and the frame after that
        // meters against a preExposure derived from it. Deliberately not special-cased -- a seed that
        // guessed at scene brightness would be a second, unowned exposure model.
        new ExposureStateData(
                manualExposureScale(), 0,
                0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0,
                1.0f, 0.0f, 0.0f, 0.0f, 1.0f, 0.0f
        ).write(stateDataBuffer());
        state.flush(0L, ExposureStateData.BYTE_SIZE);
        lastFrameNanos = 0L;
        lastDiagLogNanos = 0L;
    }

    private void logOnce() {
        if (logged) {
            return;
        }
        logged = true;
        Mode mode = mode();
        AutoConfig autoConfig = autoConfig();
        String exposureText = mode == Mode.AUTO
                ? "auto(key=" + autoConfig.key + ", minEv=" + autoConfig.minEv + ", maxEv=" + autoConfig.maxEv
                + ", adaptDarken=" + autoConfig.adaptDarken + ", adaptBrighten=" + autoConfig.adaptBrighten
                + ", evBias=" + autoConfig.evBias + ", percentiles=" + autoConfig.lowPercentile
                + ".." + autoConfig.highPercentile + ", stride=" + autoConfig.stride
                + ", centerWeight=" + autoConfig.centerWeightSigma + "/" + autoConfig.centerWeightFloor
                + ", skyCap=" + autoConfig.skyWeightCap
                + ", emissiveCap=" + autoConfig.emissiveWeightCap
                + ", curve=" + SpectraRtConfig.Rt.Exposure.curve() + ")"
                : Float.toString(manualExposureScale());
        SpectraRtMod.LOGGER.info("RT display exposure: mode={}, exposure={}, "
                        + "tonemap=aces2.0(lookPackage={},gamma={}), DLSS-RR exposure=NGX auto",
                mode.configName, exposureText, RtLookPackage.current().id(),
                SpectraRtConfig.Rt.Tonemap.GAMMA.value());
    }

    private static Mode mode() {
        if (!SpectraRtConfig.Rt.Exposure.AUTO_ENABLED.value()) {
            String m = SpectraRtConfig.Rt.Exposure.MODE.get();
            if ("manual".equalsIgnoreCase(m)) {
                return Mode.MANUAL;
            }
            return Mode.NATURAL;
        }
        return Mode.parse(SpectraRtConfig.Rt.Exposure.MODE.get());
    }

    private static float lerp(float a, float b, float t) {
        return a + t * (b - a);
    }

    private static float smoothedNaturalEv = 12.5f;
    private static long lastNaturalTimeNanos = 0L;

    private static float naturalEv() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        var level = mc.level;
        if (level == null) return 12.5f;

        var dimKey = level.dimension();
        if (dimKey == net.minecraft.world.level.Level.NETHER) {
            return 6.0f;
        }
        if (dimKey == net.minecraft.world.level.Level.END) {
            return 6.5f;
        }

        // Overworld:
        var player = mc.player;
        float skyLight = 15.0f;
        if (player != null) {
            net.minecraft.core.BlockPos pos = player.blockPosition();
            skyLight = level.getBrightness(net.minecraft.world.level.LightLayer.SKY, pos);
        }

        // Celestial angle: sunAngle = 0.0 at noon, PI at midnight
        float sunAngle = 0.0f;
        try {
            if (mc.gameRenderer != null && mc.gameRenderer.mainCamera() != null) {
                var probe = mc.gameRenderer.mainCamera().attributeProbe();
                if (probe != null) {
                    float toRadians = (float) (Math.PI / 180.0);
                    float partial = mc.getDeltaTracker() != null ? mc.getDeltaTracker().getGameTimeDeltaPartialTick(false) : 0.0f;
                    sunAngle = probe.getValue(net.minecraft.world.attribute.EnvironmentAttributes.SUN_ANGLE, partial) * toRadians;
                }
            }
        } catch (Throwable ignored) {
            // Fallback if camera probe is unavailable
        }
        float sunElev = (float) Math.cos(sunAngle);
        float dayFactor = Math.clamp(sunElev * 2.0f + 0.5f, 0.0f, 1.0f);

        // Outdoor noon EV = 12.5, Outdoor night EV = 4.5
        float outdoorEv = lerp(4.5f, 12.5f, dayFactor);

        // Cave / interior attenuation: if sky light is low, transition smoothly to cave interior EV (~4.2 EV)
        float skyLightFactor = Math.clamp(skyLight / 15.0f, 0.0f, 1.0f);
        float caveEv = 4.2f;

        float targetEv = lerp(caveEv, outdoorEv, skyLightFactor);
        long now = System.nanoTime();
        if (lastNaturalTimeNanos == 0L) {
            smoothedNaturalEv = targetEv;
        } else {
            float dt = Math.clamp((now - lastNaturalTimeNanos) / 1.0e9f, 0.001f, 0.1f);
            float alpha = 1.0f - (float) Math.exp(-dt / 0.75f);
            smoothedNaturalEv = lerp(smoothedNaturalEv, targetEv, alpha);
        }
        lastNaturalTimeNanos = now;
        return smoothedNaturalEv;
    }

    private static float manualEv() {
        return SpectraRtConfig.Rt.Exposure.MANUAL_EV.value();
    }

    private static float evBias() {
        return SpectraRtConfig.Rt.Exposure.EV_BIAS.value();
    }

    private static float adaptDarken() {
        float speed = SpectraRtConfig.Rt.Exposure.ADAPT_SPEED.value();
        return SpectraRtConfig.Rt.Exposure.ADAPT_DARKEN.value() / Math.max(speed, 0.1f);
    }

    private static float adaptBrighten() {
        float speed = SpectraRtConfig.Rt.Exposure.ADAPT_SPEED.value();
        return SpectraRtConfig.Rt.Exposure.ADAPT_BRIGHTEN.value() / Math.max(speed, 0.1f);
    }

    private AutoConfig autoConfig() {
        if (mode() != Mode.AUTO) {
            float ev = (mode() == Mode.NATURAL) ? naturalEv() : manualEv();
            if (ev < 2.0f && mode() == Mode.MANUAL) ev = 13.5f;
            float fixedEvBias = (float) (Math.log(0.18) / Math.log(2.0)) - (ev - evBias());
            return new AutoConfig(
                    -1.0f,
                    -25.0f,
                    25.0f,
                    0.001f,
                    0.001f,
                    fixedEvBias,
                    0.5f,
                    0.95f,
                    2,
                    0.35f,
                    0.15f,
                    0.25f,
                    0.10f,
                    curveConfig(),
                    1.0f,
                    resetSequence);
        }
        return new AutoConfig(
                SpectraRtConfig.Rt.Exposure.KEY.value(),
                SpectraRtConfig.Rt.Exposure.minEv(),
                SpectraRtConfig.Rt.Exposure.maxEv(),
                adaptDarken(),
                adaptBrighten(),
                evBias(),
                SpectraRtConfig.Rt.Exposure.LOW_PERCENTILE.value(),
                SpectraRtConfig.Rt.Exposure.HIGH_PERCENTILE.value(),
                SpectraRtConfig.Rt.Exposure.STRIDE.value(),
                SpectraRtConfig.Rt.Exposure.CENTER_WEIGHT_SIGMA.value(),
                SpectraRtConfig.Rt.Exposure.CENTER_WEIGHT_FLOOR.value(),
                SpectraRtConfig.Rt.Exposure.SKY_WEIGHT_CAP.value(),
                SpectraRtConfig.Rt.Exposure.EMISSIVE_WEIGHT_CAP.value(),
                curveConfig(),
                preExposure(),
                resetSequence);
    }

    /**
     * Latches this frame's pre-exposure. MUST be called once per frame before the world push
     * constants are written, and must not be re-latched afterwards.
     *
     * <p>The raygen multiply and the resolve's divide have to use the <em>same</em> value or they
     * stop cancelling and the frame comes out mis-scaled. Both read {@link #preExposure()}, but at
     * different points in CPU time. The completed readback can be several frames old, so latching once
     * ensures both consumers use one prediction; the residual absorbs whatever it failed to predict.
     */
    public void beginFrame(RtGpuExecutor.GraphicsUseWaiter graphicsUseWaiter) {
        Mode currentMode = mode();
        boolean reset = currentMode == Mode.AUTO && resetRequested;
        if (reset) {
            resetSequence++;
            lastFrameNanos = 0L;
            completedState = null;
            resetRequested = false;
        }

        pendingStateReadback = null;
        if (currentMode == Mode.AUTO && stateReadbacks != null) {
            stateReadbackIndex = (stateReadbackIndex + 1) % stateReadbacks.length;
            ReadbackSlot slot = stateReadbacks[stateReadbackIndex];
            graphicsUseWaiter.await(slot.graphicsUse);
            if (slot.valid && slot.resetSequence == resetSequence) {
                slot.buffer.invalidate();
                completedState = ExposureStateData.read(MemoryUtil.memByteBuffer(
                        slot.buffer.mapped, ExposureStateData.BYTE_SIZE).order(ByteOrder.nativeOrder()));
            }
            pendingStateReadback = slot;
        }

        // On a reset frame the previous world's exposure is a poor storage-scale prediction. Unity is
        // neutral and the resolve removes it exactly; subsequent frames resume last-frame prediction.
        framePreExposure = reset ? 1.0f : computePreExposure();
    }

    /** Request a GPU-side history reset on the next auto-exposure frame. */
    public void requestReset() {
        resetRequested = true;
    }

    /**
     * The scalar raygen multiplies into scene radiance before the fp16 write, so stored values sit near
     * {@code key} at any absolute
     * scene brightness instead of spanning the ~26 EV that physical units require.
     *
     * <p>Correctness does not depend on this being <em>current</em> — the display pass divides by
     * exactly the same latched value, so any pre-exposure cancels algebraically. Staleness only
     * affects how well-centred the stored values are, which is why last frame's readback is fine and
     * no fence is needed. 1.0 disables the mechanism.
     */
    public float preExposure() {
        return framePreExposure;
    }

    private float computePreExposure() {
        if (!SpectraRtConfig.Rt.Exposure.PRE_EXPOSURE.value()) {
            return 1.0f;
        }
        // Manual mode has a known fixed absolute exposure, so pre-exposing by it makes the residual
        // exactly 1.0 -- the best-centred choice available, and it needs no readback.
        if (mode() != Mode.AUTO) {
            return manualExposureScale();
        }
        if (completedState == null) {
            return 1.0f;
        }
        // Deliberately NOT Exposure.clampScale: its 1e-4 floor is a bound on the artistic exposure
        // multiplier, and physical units put noon at ~3e-5 absolute, which that floor would
        // truncate -- silently de-centring exactly the case pre-exposure exists to handle. The
        // controller's own minEv/maxEv already bound this value; here we only reject garbage.
        float previous = completedState.previous();
        return Float.isFinite(previous) && previous > 0.0f ? previous : 1.0f;
    }

    private ByteBuffer stateDataBuffer() {
        return MemoryUtil.memByteBuffer(state.mapped, ExposureStateData.BYTE_SIZE).order(ByteOrder.nativeOrder());
    }

    private ExposureStateData readState() {
        return ExposureStateData.read(stateDataBuffer());
    }

    record AutoConfig(float key, float minEv, float maxEv, float adaptDarken, float adaptBrighten,
                      float evBias,
                      float lowPercentile, float highPercentile, int stride,
                      float centerWeightSigma, float centerWeightFloor, float skyWeightCap,
                      float emissiveWeightCap,
                      ExposureCurve curve, float preExposure, int resetSequence) {
        /**
         * Offset taking the resolve's {@code log2(metered stored luminance)} to EV100. The metered
         * buffer holds {@code L * preExposure}, so the pre-exposure has to come back out before the
         * unit convention's offset applies.
         */
        float evOffset() {
            return RtSceneUnits.EV100_OFFSET - (float) (Math.log(Math.max(preExposure, 1.0e-12f)) / Math.log(2.0));
        }
    }

    private ExposureCurve curveConfig() {
        String spec = SpectraRtConfig.Rt.Exposure.curve();
        if (cachedCurve != null && Objects.equals(cachedCurveSpec, spec)) {
            return cachedCurve;
        }
        ExposureCurve parsed;
        try {
            parsed = parseCurve(spec);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Invalid exposure curve in look package '"
                    + RtLookPackage.current().id() + "': " + spec, e);
        }
        cachedCurveSpec = spec;
        cachedCurve = parsed;
        return parsed;
    }

    static ExposureCurve parseCurve(String spec) {
        if (spec == null) {
            throw new IllegalArgumentException("curve is null");
        }
        if ("full".equalsIgnoreCase(spec.trim())) {
            return new ExposureCurve(-6.0f, 0.0f, -3.0f, 0.0f, 0.0f, 0.0f, 4.0f, 0.0f);
        }
        String[] encodedPoints = spec.split(",");
        if (encodedPoints.length != 4) {
            throw new IllegalArgumentException("expected exactly four scene:compensation points");
        }
        float[] scene = new float[4];
        float[] compensation = new float[4];
        for (int i = 0; i < encodedPoints.length; i++) {
            String[] pair = encodedPoints[i].trim().split(":", -1);
            if (pair.length != 2) {
                throw new IllegalArgumentException("point " + (i + 1) + " is not scene:compensation");
            }
            try {
                scene[i] = Float.parseFloat(pair[0].trim());
                compensation[i] = Float.parseFloat(pair[1].trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("point " + (i + 1) + " contains a non-number", e);
            }
            if (!Float.isFinite(scene[i]) || !Float.isFinite(compensation[i])) {
                throw new IllegalArgumentException("point " + (i + 1) + " is not finite");
            }
        }
        // Four elements: insertion sort avoids a temporary point-object list.
        for (int i = 1; i < 4; i++) {
            float sceneValue = scene[i];
            float compensationValue = compensation[i];
            int j = i - 1;
            while (j >= 0 && scene[j] > sceneValue) {
                scene[j + 1] = scene[j];
                compensation[j + 1] = compensation[j];
                j--;
            }
            scene[j + 1] = sceneValue;
            compensation[j + 1] = compensationValue;
        }
        for (int i = 1; i < 4; i++) {
            if (scene[i] - scene[i - 1] < 1.0e-4f) {
                throw new IllegalArgumentException("scene EV points must be distinct");
            }
        }
        return new ExposureCurve(scene[0], compensation[0], scene[1], compensation[1],
                scene[2], compensation[2], scene[3], compensation[3]);
    }

    record ExposureCurve(float scene0, float compensation0, float scene1, float compensation1,
                         float scene2, float compensation2, float scene3, float compensation3) {
        float compensationAt(float sceneEv) {
            if (sceneEv <= scene0) {
                return compensation0;
            }
            if (sceneEv < scene1) {
                return interpolate(sceneEv, scene0, compensation0, scene1, compensation1);
            }
            if (sceneEv < scene2) {
                return interpolate(sceneEv, scene1, compensation1, scene2, compensation2);
            }
            if (sceneEv < scene3) {
                return interpolate(sceneEv, scene2, compensation2, scene3, compensation3);
            }
            return compensation3;
        }

        float effectiveSlopeAt(float sceneEv) {
            if (sceneEv <= scene0 || sceneEv >= scene3) {
                return 1.0f;
            }
            if (sceneEv < scene1) {
                return 1.0f - slope(scene0, compensation0, scene1, compensation1);
            }
            if (sceneEv < scene2) {
                return 1.0f - slope(scene1, compensation1, scene2, compensation2);
            }
            return 1.0f - slope(scene2, compensation2, scene3, compensation3);
        }

        private static float interpolate(float x, float x0, float y0, float x1, float y1) {
            float t = (x - x0) / (x1 - x0);
            return y0 + t * (y1 - y0);
        }

        private static float slope(float x0, float y0, float x1, float y1) {
            return (y1 - y0) / (x1 - x0);
        }
    }

    private enum Mode {
        MANUAL("manual"),
        NATURAL("natural"),
        AUTO("auto");

        private final String configName;

        Mode(String configName) {
            this.configName = configName;
        }

        static Mode parse(String value) {
            if (value != null) {
                for (Mode mode : values()) {
                    if (mode.configName.equalsIgnoreCase(value)) {
                        return mode;
                    }
                }
            }
            return NATURAL;
        }
    }
}
