package dev.comfyfluffy.spectrart.client;

import dev.comfyfluffy.spectrart.SpectraRtConfig;
import dev.comfyfluffy.spectrart.rt.RtComposite;
import dev.comfyfluffy.spectrart.rt.pipeline.RtExposure;
import net.minecraft.client.gui.components.debug.DebugScreenDisplayer;
import net.minecraft.client.gui.components.debug.DebugScreenEntries;
import net.minecraft.client.gui.components.debug.DebugScreenEntry;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jspecify.annotations.Nullable;

/**
 * F3 lines for SpectraRT Ray Tracing status, active GI method, Backend, Tonemapper, and auto-exposure.
 */
public final class RtExposureDebugEntry implements DebugScreenEntry {
    public static final Identifier ID = DebugScreenEntries.register(
            Identifier.fromNamespaceAndPath("spectrart", "rt_exposure"), new RtExposureDebugEntry());

    @Override
    public void display(DebugScreenDisplayer displayer, @Nullable Level serverOrClientLevel,
                        @Nullable LevelChunk clientChunk, @Nullable LevelChunk serverChunk) {
        RtComposite composite = RtComposite.INSTANCE;
        if (composite.hasFailed()) {
            displayer.addLine("[SpectraRT] Status: Fallback to Vanilla (RT inactive/failed)");
            return;
        }

        displayer.addLine(String.format(java.util.Locale.ROOT,
                "[SpectraRT] Backend: %s | GI Method: %s | Tonemapper: %s",
                SpectraRtConfig.Rt.Backend.MODE.get().name(),
                SpectraRtConfig.Rt.Gi.METHOD.get().name(),
                SpectraRtConfig.Rt.ColorGrading.TONEMAPPER.get().name()));

        displayer.addLine(String.format(java.util.Locale.ROOT,
                "[SpectraRT] Features: Caustics=%s | Bloom=%s | SSS=%s | Nebula=%s | MultiBounce=%s | Clouds=%s",
                SpectraRtConfig.Rt.Water.CAUSTICS_ENABLED.get() ? "ON" : "OFF",
                SpectraRtConfig.Rt.PostProcess.BLOOM_ENABLED.get() ? "ON" : "OFF",
                SpectraRtConfig.Rt.Gi.SSS_ENABLED.get() ? "ON" : "OFF",
                SpectraRtConfig.Rt.Atmosphere.NEBULA_ENABLED.get() ? "ON" : "OFF",
                SpectraRtConfig.Rt.Gi.MULTI_BOUNCE_COLORED.get() ? "ON" : "OFF",
                SpectraRtConfig.Rt.Clouds.ENABLED.get() ? "ON" : "OFF"));

        RtExposure exposure = composite.exposure();
        if (exposure != null && exposure.ready()) {
            String line = exposure.debugSummaryLine();
            if (line != null) {
                displayer.addLine("[SpectraRT] " + line);
            }
        }

        displayer.addLine(String.format(java.util.Locale.ROOT,
                "[SpectraRT] Lights: %d | RIS Candidates: %d | RIS Debug: %d",
                composite.lastLightCount(),
                SpectraRtConfig.Rt.Lights.RIS_CANDIDATES.get(),
                SpectraRtConfig.Rt.Lights.DEBUG_MODE.get()));
    }

    @Override
    public boolean isAllowed(boolean reducedDebugInfo) {
        return !reducedDebugInfo;
    }
}
