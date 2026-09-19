package dev.comfyfluffy.spectrart.rt;

import dev.comfyfluffy.spectrart.SpectraRtConfig;
import dev.comfyfluffy.spectrart.SpectraRtMod;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Opt-in render-frame timing and hitch detection. Gated by {@code -Dspectrart.rt.frameStats}; every method
 * is a cheap branch when disabled. The profile begins when RT client-tick work starts (or at
 * {@code GameRenderer.render} HEAD when there was no RT tick work) and ends at render TAIL, so the hitch
 * decision uses one frame envelope rather than one action/pass at a time. Every completed frame is appended
 * as one row to {@code <gameDir>/rt-frame-stats/frame.csv} (fresh file per session), and a log line is
 * emitted only when the frame exceeds {@value #HITCH_MULTIPLIER}x its rolling median. That hitch line
 * includes all detailed stage timings and counters recorded during the frame.
 */
public final class RtFrameStats {
    private static final int MEDIAN_WINDOW = 64;
    private static final double HITCH_MULTIPLIER = 1.5;

    // trackGc: per-frame GC deltas (collection count + reported pause ms) help distinguish JVM pauses from
    // uninstrumented render work when a hitch's unaccounted time is large.
    public static final Profile FRAME = new Profile("frame",
            new String[] {
                    "terrain.windowSync",
                    "terrain.dirtyDrain",
                    "terrain.drainCompletion",
                    "terrain.snapshotDispatch",
                    "terrain.publish",
                    "entity.capture",
                    "entity.capture.extract",
                    "entity.capture.submit",
                    "entity.capture.submit.material",
                    "entity.capture.submit.setupAnim",
                    "entity.capture.submit.modelDraw",
                    "entity.capture.submit.modelDraw.direct",
                    "entity.capture.submit.modelDraw.fallback",
                    "entity.capture.submit.bakedQuads",
                    "entity.capture.submit.metrics",
                    "entity.capture.submit.parity",
                    "entity.capture.motion",
                    "entity.capture.rigidReuse",
                    "entity.capture.rigidReuse.equal",
                    "entity.capture.rigidReuse.yaw",
                    "entity.capture.rigidReuse.shade",
                    "entity.capture.append.alloc",
                    "entity.capture.append.copy",
                    "entity.capture.append.blas",
                    "entity.uploadFlush",
                    "entity.blockEntities",
                    "entity.particles",
                    "entity.blasRecord",
                    "frame.prepareTlas",
                    "frame.recordTlas",
                    "frame.trace",
                    "frame.skyLut",
                    // Wavefront trace and downstream debug stages.
                    "frame.tracePrimary",
                    "frame.traceIndirect",
                    "frame.exposure",
                    "frame.dlssRr",
                    "frame.upscale",
                    "frame.bloom",
                    "frame.displayMap",
                    "frame.debugPresent",
                    "frame.copyOutput"
            },
            new String[] {"sectionsSnapshotted", "sectionCopies", "terrainBuildsCompleted",
                    "terrainMaterialEpochRejects", "entitiesCaptured", "blockEntitiesCaptured",
                    "particlesCaptured", "refits", "entityReuse", "entityRigidFitSuccesses",
                    "entityRigidFitFailures", "vmaBufferCreates",
                    "entityModelSubmissions", "entityCuboids",
                    "entityModelQuads", "entityModelVertices", "entityBakedQuads", "entityBakedVertices",
                    "entityDirectSubmissions", "entityDirectFallbacks", "entityDirectQuads", "entityDirectVertices",
                    "entitySpecializedCuboids", "entityGenericCuboids",
                    "entityParityChecks", "entityVmaBufferCreates", "entityGeometryBufferReuses",
                    "entityScratchBufferReuses", "entityUploadBytes", "entityMotionUploadBytes",
                    "entityPackedBytes", "entityPackedPaddingBytes", "entityRetainedGeometryBytes",
                    "entityFrameListsWaits", "entityTableWaits", "entitySlotWaits",
                    "entityGraphicsWaitNanos", "entityMotionFlushes", "entityTableFlushes",
                    "entityBlockEntityRetirements", "entitySlotRetirements", "entityTableRetirements"},
            true);

    private static final List<GarbageCollectorMXBean> GC_BEANS = ManagementFactory.getGarbageCollectorMXBeans();

    private static long gcCollections() {
        long total = 0;
        for (GarbageCollectorMXBean bean : GC_BEANS) {
            long count = bean.getCollectionCount();
            if (count > 0) {
                total += count;
            }
        }
        return total;
    }

    private static long gcMillis() {
        long total = 0;
        for (GarbageCollectorMXBean bean : GC_BEANS) {
            long time = bean.getCollectionTime();
            if (time > 0) {
                total += time;
            }
        }
        return total;
    }

    private RtFrameStats() {
    }

    public static boolean enabled() {
        return SpectraRtConfig.Rt.FrameStats.ENABLED.value();
    }

    public interface Scope extends AutoCloseable {
        Scope NOOP = () -> {};

        @Override
        void close();
    }

    /** A timed render frame: per-stage nanos + named counters, plus a rolling-median hitch log. */
    public static final class Profile {
        private final String name;
        private final String[] stageNames;
        private final String[] counterNames;
        private final Map<String, Integer> stageIndices;
        private final Map<String, Integer> counterIndices;
        private final boolean trackGc;
        private final long[] stageNanos;
        private final long[] counters;
        private final long[] history = new long[MEDIAN_WINDOW];
        private int historyCount;
        private int historyPos;
        private long frameStart;
        private long frameIndex;
        private long gcCountStart;
        private long gcMsStart;
        private PrintWriter csv;
        private boolean csvOpenAttempted;
        private boolean active;

        private Profile(String name, String[] stageNames, String[] counterNames) {
            this(name, stageNames, counterNames, false);
        }

        private Profile(String name, String[] stageNames, String[] counterNames, boolean trackGc) {
            this.name = name;
            this.stageNames = stageNames;
            this.counterNames = counterNames;
            this.trackGc = trackGc;
            this.stageNanos = new long[stageNames.length];
            this.counters = new long[counterNames.length];
            this.stageIndices = index(stageNames);
            this.counterIndices = index(counterNames);
        }

        /** Start timing a new frame; clears this frame's stage/counter accumulators. */
        public void begin() {
            active = false;
            if (!enabled()) {
                return;
            }
            active = true;
            frameStart = System.nanoTime();
            Arrays.fill(stageNanos, 0L);
            Arrays.fill(counters, 0L);
            if (trackGc) {
                gcCountStart = gcCollections();
                gcMsStart = gcMillis();
            }
        }

        /** Start a frame only when one is not already collecting RT tick details for this render. */
        public void beginIfInactive() {
            if (!active) {
                begin();
            }
        }

        /** Time one named stage of the current frame; close the returned scope when the stage completes. */
        public Scope stage(String stageName) {
            if (!enabled() || !active) {
                return Scope.NOOP;
            }
            int idx = indexOf(stageIndices, stageName);
            if (idx < 0) {
                return Scope.NOOP;
            }
            long start = System.nanoTime();
            return () -> stageNanos[idx] += System.nanoTime() - start;
        }

        /**
         * Start a hot-path stage without allocating a {@link Scope}. Returns zero while profiling is inactive;
         * pass the value unchanged to {@link #endStage(String, long)}.
         */
        public long startStage() {
            return enabled() && active ? System.nanoTime() : 0L;
        }

        /** Finish a stage started by {@link #startStage()}. */
        public void endStage(String stageName, long startNanos) {
            if (startNanos == 0L) {
                return;
            }
            int idx = indexOf(stageIndices, stageName);
            if (idx >= 0) {
                stageNanos[idx] += System.nanoTime() - startNanos;
            }
        }

        /** Add to a named counter for the current frame. */
        public void count(String counterName, long delta) {
            if (!enabled() || !active || delta == 0) {
                return;
            }
            int idx = indexOf(counterIndices, counterName);
            if (idx >= 0) {
                counters[idx] += delta;
            }
        }

        private double latestTotalMs;
        private double latestMedianMs;
        private double[] latestStageMs = new double[0];

        public String getLatestSummary() {
            if (!enabled()) return "";
            StringBuilder sb = new StringBuilder();
            sb.append(String.format("RT Frame: %.2f ms (median %.2f ms) | FPS: %.0f\n",
                    latestTotalMs, latestMedianMs, latestTotalMs > 0.001 ? 1000.0 / latestTotalMs : 0.0));
            if (latestStageMs.length == stageNames.length) {
                for (int i = 0; i < stageNames.length; i++) {
                    if (latestStageMs[i] > 0.05) {
                        sb.append(String.format("  - %s: %.2f ms\n", stageNames[i], latestStageMs[i]));
                    }
                }
            }
            return sb.toString();
        }

        /** Finish the current frame: record it into the rolling median and log a hitch line if it's slow. */
        public void end() {
            if (!active) {
                return;
            }
            active = false;
            if (!enabled()) {
                return;
            }
            long total = System.nanoTime() - frameStart;
            long gcCount = trackGc ? gcCollections() - gcCountStart : 0;
            long gcMs = trackGc ? gcMillis() - gcMsStart : 0;
            long median = median();
            history[historyPos] = total;
            historyPos = (historyPos + 1) % MEDIAN_WINDOW;
            if (historyCount < MEDIAN_WINDOW) {
                historyCount++;
            }
            latestTotalMs = ms(total);
            latestMedianMs = ms(median);
            if (latestStageMs.length != stageNames.length) {
                latestStageMs = new double[stageNames.length];
            }
            for (int i = 0; i < stageNames.length; i++) {
                latestStageMs[i] = ms(stageNanos[i]);
            }
            boolean hitch = median > 0 && total > (long) (median * HITCH_MULTIPLIER);
            writeCsvRow(total, median, hitch, gcCount, gcMs);
            if (hitch && Boolean.getBoolean("spectrart.rt.logHitches")) {
                logHitch(total, median, gcCount, gcMs);
            }
        }

        private long median() {
            if (historyCount == 0) {
                return 0L;
            }
            long[] sorted = Arrays.copyOf(history, historyCount);
            Arrays.sort(sorted);
            return sorted[historyCount / 2];
        }

        private void writeCsvRow(long total, long median, boolean hitch, long gcCount, long gcMs) {
            ensureCsv();
            if (csv == null) {
                return;
            }
            StringBuilder row = new StringBuilder();
            row.append(frameIndex++).append(',').append(ms(total)).append(',').append(ms(median)).append(',').append(hitch ? 1 : 0);
            for (long stageNano : stageNanos) {
                row.append(',').append(ms(stageNano));
            }
            for (long counter : counters) {
                row.append(',').append(counter);
            }
            if (trackGc) {
                row.append(',').append(gcCount).append(',').append(gcMs);
            }
            csv.println(row);
        }

        /** Opens (or gives up on) this profile's CSV file at most once per session. */
        private void ensureCsv() {
            if (csvOpenAttempted) {
                return;
            }
            csvOpenAttempted = true;
            Path dir = FabricLoader.getInstance().getGameDir().resolve("rt-frame-stats");
            Path file = dir.resolve(name + ".csv");
            try {
                Files.createDirectories(dir);
                csv = new PrintWriter(new BufferedWriter(Files.newBufferedWriter(file, StandardCharsets.UTF_8)));
                StringBuilder header = new StringBuilder("frame,totalMs,medianMs,hitch");
                for (String stageName : stageNames) {
                    header.append(',').append(stageName).append("Ms");
                }
                for (String counterName : counterNames) {
                    header.append(',').append(counterName);
                }
                if (trackGc) {
                    header.append(",gcCount,gcPauseMs");
                }
                csv.println(header);
            } catch (IOException e) {
                SpectraRtMod.LOGGER.warn("RtFrameStats: failed to open CSV {} for profile {}: {}", file, name, e.toString());
                csv = null;
            }
        }

        private void logHitch(long total, long median, long gcCount, long gcMs) {
            StringBuilder sb = new StringBuilder("RT hitch [").append(name).append("] ")
                    .append(ms(total)).append("ms (median ").append(ms(median)).append("ms):");
            long staged = 0;
            for (int i = 0; i < stageNames.length; i++) {
                // entity.capture.* is a detailed subdivision nested inside the top-level entity.capture
                // envelope. Report it, but do not double-count it when deriving unaccounted frame time.
                if (!stageNames[i].startsWith("entity.capture.")) {
                    staged += stageNanos[i];
                }
                sb.append(' ').append(stageNames[i]).append('=').append(ms(stageNanos[i])).append("ms");
            }
            // Time inside this frame not covered by any stage timer — a big value here with gcPause>0 means
            // a GC pause landed mid-frame; with gcPause=0 it points at an uninstrumented stage.
            sb.append(" unaccounted=").append(ms(Math.max(0, total - staged))).append("ms");
            for (int i = 0; i < counterNames.length; i++) {
                sb.append(' ').append(counterNames[i]).append('=').append(counters[i]);
            }
            if (trackGc) {
                sb.append(" gcCount=").append(gcCount).append(" gcPauseMs=").append(gcMs);
            }
            SpectraRtMod.LOGGER.info(sb.toString());
        }

        private static double ms(long nanos) {
            return Math.round(nanos / 1000.0) / 1000.0;
        }

        private static Map<String, Integer> index(String[] names) {
            Map<String, Integer> result = new HashMap<>(names.length * 2);
            for (int i = 0; i < names.length; i++) {
                if (result.put(names[i], i) != null) {
                    throw new IllegalArgumentException("Duplicate RtFrameStats name: " + names[i]);
                }
            }
            return result;
        }

        private static int indexOf(Map<String, Integer> indices, String name) {
            Integer index = indices.get(name);
            return index != null ? index : -1;
        }
    }

    public static final float[] RECENT_FRAME_TIMES_MS = new float[60];
    public static int RECENT_FRAME_INDEX = 0;
    public static float LAST_FRAME_TIME_MS = 16.6f;
    public static float ROLLING_FPS = 60.0f;

    public static void recordFrame(float frameTimeMs) {
        LAST_FRAME_TIME_MS = frameTimeMs;
        RECENT_FRAME_TIMES_MS[RECENT_FRAME_INDEX] = frameTimeMs;
        RECENT_FRAME_INDEX = (RECENT_FRAME_INDEX + 1) % RECENT_FRAME_TIMES_MS.length;
        if (frameTimeMs > 0.001f) {
            ROLLING_FPS = (ROLLING_FPS * 0.92f) + (1000.0f / frameTimeMs * 0.08f);
        }
    }

    public static void renderHud(net.minecraft.client.gui.GuiGraphicsExtractor g, net.minecraft.client.gui.Font font) {
        if (font == null || g == null) return;
        int x = 10;
        int y = 10;
        int w = 210;
        int h = 105;

        // Dark glass background
        g.fill(x, y, x + w, y + h, 0xDD0B0E14);
        g.outline(x, y, w, h, 0xFF00E5FF);

        // Header bar
        g.fill(x + 1, y + 1, x + w - 1, y + 18, 0xFF111722);
        g.text(font, "SPECTRART PROFILER", x + 6, y + 5, 0xFF00E5FF, false);

        // FPS and Frametime text
        int fps = (int) Math.round(ROLLING_FPS);
        String fpsStr = String.format("FPS: %d | Frametime: %.1f ms", fps, LAST_FRAME_TIME_MS);
        g.text(font, fpsStr, x + 6, y + 23, 0xFFFFFFFF, false);

        // Frametime Rolling Graph
        int graphX = x + 6;
        int graphY = y + 36;
        int graphW = w - 12;
        int graphH = 32;
        g.fill(graphX, graphY, graphX + graphW, graphY + graphH, 0xFF06080C);
        g.outline(graphX, graphY, graphW, graphH, 0xFF1E283D);

        // 16.6ms (60 FPS) and 33.3ms (30 FPS) target lines
        int y60 = graphY + graphH - (int) ((16.6f / 50.0f) * graphH);
        g.fill(graphX, y60, graphX + graphW, y60 + 1, 0x4400F59B);
        int y30 = graphY + graphH - (int) ((33.3f / 50.0f) * graphH);
        g.fill(graphX, y30, graphX + graphW, y30 + 1, 0x44FFB800);

        int barW = Math.max(1, graphW / RECENT_FRAME_TIMES_MS.length);
        for (int i = 0; i < RECENT_FRAME_TIMES_MS.length; i++) {
            int idx = (RECENT_FRAME_INDEX + i) % RECENT_FRAME_TIMES_MS.length;
            float ft = RECENT_FRAME_TIMES_MS[idx];
            int barH = Math.clamp((int) ((ft / 50.0f) * graphH), 1, graphH);
            int barColor = (ft <= 16.7f) ? 0xFF00F59B : ((ft <= 33.4f) ? 0xFFFFB800 : 0xFFFF3366);
            g.fill(graphX + i * barW, graphY + graphH - barH, graphX + (i + 1) * barW - 1, graphY + graphH, barColor);
        }

        // Pipeline summary footer
        String tier = SpectraRtConfig.Rt.RENDER_TIER.value().name();
        String summary = String.format("Tier: %s | SPP: %d", tier, SpectraRtConfig.Rt.Composite.SPP.get());
        g.text(font, summary, x + 6, y + 74, 0xFF94A3B8, false);

        String upscaler = SpectraRtConfig.Rt.Upscale.MODE.value().name();
        g.text(font, "Upscale: " + upscaler, x + 6, y + 88, 0xFF38BDF8, false);
    }
}
