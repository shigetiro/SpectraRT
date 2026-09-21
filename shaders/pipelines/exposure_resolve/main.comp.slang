// Single-invocation exposure controller: percentile-trimmed mean of log2 luminance -> key -> clamp ->
// exponential smoothing in EV space. ExposureState keeps temporal state and read-only diagnostics
// (evScene/evTarget/evApplied/clipLowFrac/clipHighFrac) on the GPU. The CPU advances resetSeq when
// scene continuity breaks; a mismatch snaps to this frame's target without a host write or fence.

import display_common;
import bindings;

[[vk::push_constant]] ExposureResolvePush pc;

static const float LOG_MIN = -12.0;
static const float LOG_MAX = 18.0;
static const float LOG_STEP = (LOG_MAX - LOG_MIN) / 256.0;

float binCenter(uint bin) {
    return LOG_MIN + (float(bin) + 0.5) * LOG_STEP;
}

float curveSegment(float x, float x0, float y0, float x1, float y1) {
    return lerp(y0, y1, (x - x0) / (x1 - x0));
}

float curveCompensation(float sceneEv) {
    if (sceneEv <= pc.curveScene0) return pc.curveCompensation0;
    if (sceneEv < pc.curveScene1) {
        return curveSegment(sceneEv, pc.curveScene0, pc.curveCompensation0,
                pc.curveScene1, pc.curveCompensation1);
    }
    if (sceneEv < pc.curveScene2) {
        return curveSegment(sceneEv, pc.curveScene1, pc.curveCompensation1,
                pc.curveScene2, pc.curveCompensation2);
    }
    if (sceneEv < pc.curveScene3) {
        return curveSegment(sceneEv, pc.curveScene2, pc.curveCompensation2,
                pc.curveScene3, pc.curveCompensation3);
    }
    return pc.curveCompensation3;
}

float curveEffectiveSlope(float sceneEv) {
    if (sceneEv <= pc.curveScene0 || sceneEv >= pc.curveScene3) return 1.0;
    float compensationSlope;
    if (sceneEv < pc.curveScene1) {
        compensationSlope = (pc.curveCompensation1 - pc.curveCompensation0)
                / (pc.curveScene1 - pc.curveScene0);
    } else if (sceneEv < pc.curveScene2) {
        compensationSlope = (pc.curveCompensation2 - pc.curveCompensation1)
                / (pc.curveScene2 - pc.curveScene1);
    } else {
        compensationSlope = (pc.curveCompensation3 - pc.curveCompensation2)
                / (pc.curveScene3 - pc.curveScene2);
    }
    return 1.0 - compensationSlope;
}

[shader("compute")]
[numthreads(1, 1, 1)]
void main() {
    if (pc.key <= 0.0) {
        // Manual Fixed Exposure mode: exact constant multiplier 0.18 * 2^-ev
        float exposure = exp2(pc.evBias);
        exposure = clamp(exposure, 1.0e-8, 1.0e4);

        stateBuf[0].previous = exposure;
        stateBuf[0].initialized = 1u;
        stateBuf[0].evScene = -pc.evBias;
        stateBuf[0].evTarget = -pc.evBias;
        stateBuf[0].evApplied = -pc.evBias;
        exposureImage[int2(0, 0)] = exposure;
        return;
    }

    float surfacePopulation = 0.0;
    float skyPopulation = 0.0;
    float emissivePopulation = 0.0;
    for (uint i = 0u; i < 256u; ++i) {
        surfacePopulation += float(histBins[i]);
        skyPopulation += float(histBins[256u + i]);
        emissivePopulation += float(histBins[512u + i]);
    }
    float rawTotal = surfacePopulation + skyPopulation + emissivePopulation;
    float skyShare = rawTotal > 0.0 ? (skyPopulation / rawTotal) : 0.0;
    float surfaceShare = rawTotal > 0.0 ? (surfacePopulation / rawTotal) : 0.0;
    // When looking at terrain, strictly cap sky to prevent bright sky from over-darkening terrain.
    // Only when almost the entire screen is sky (>92%) does sky metering smoothly take over.
    float effectiveSkyCap = clamp(pc.skyWeightCap, 0.0, 0.05);
    float skyCap = (surfaceShare > 0.02)
            ? effectiveSkyCap
            : lerp(effectiveSkyCap, 1.0, smoothstep(0.92, 0.99, skyShare));
    float emissiveCap = clamp(pc.emissiveWeightCap, 0.0, 1.0);
    float skyScale = 1.0;
    float emissiveScale = 1.0;
    // Preserve the previous behavior for views containing no ordinary surface: with no neutral
    // population to meter against, suppressing a sky-only or lava-only frame would leave no signal.
    // Otherwise solve the two final-share constraints exactly. If both raw populations exceed their
    // caps, both constraints are active and ordinary surfaces occupy the remaining share.
    if (surfacePopulation > 0.0) {
        bool capSky = skyPopulation > skyCap * rawTotal;
        bool capEmissive = emissivePopulation > emissiveCap * rawTotal;
        float weightedSky = skyPopulation;
        float weightedEmissive = emissivePopulation;
        if (capSky && capEmissive) {
            float ordinaryShare = max(1.0 - skyCap - emissiveCap, 1.0e-6);
            float cappedTotal = surfacePopulation / ordinaryShare;
            weightedSky = skyCap * cappedTotal;
            weightedEmissive = emissiveCap * cappedTotal;
        } else if (capSky) {
            weightedSky = skyCap <= 0.0 ? 0.0
                    : skyCap * (surfacePopulation + emissivePopulation) / max(1.0 - skyCap, 1.0e-6);
        } else if (capEmissive) {
            weightedEmissive = emissiveCap <= 0.0 ? 0.0
                    : emissiveCap * (surfacePopulation + skyPopulation) / max(1.0 - emissiveCap, 1.0e-6);
        }
        skyScale = skyPopulation > 0.0 ? min(1.0, weightedSky / skyPopulation) : 1.0;
        emissiveScale = emissivePopulation > 0.0
                ? min(1.0, weightedEmissive / emissivePopulation) : 1.0;
    }
    float population = surfacePopulation + skyPopulation * skyScale
            + emissivePopulation * emissiveScale;
    float total = max(population, 1.0);
    float lowPercentile = clamp(min(pc.lowPercentile, pc.highPercentile), 0.05, 0.20);
    float highPercentile = clamp(max(pc.lowPercentile, pc.highPercentile), 0.75, 0.90);
    float lowCount = min(floor(total * lowPercentile), total - 1.0);
    float highCount = clamp(ceil(total * highPercentile), lowCount + 1.0, total);

    float cumulative = 0.0;
    float weightedLogLum = 0.0;
    float weightedCount = 0.0;
    for (uint i = 0u; i < 256u; ++i) {
        float count = float(histBins[i]) + float(histBins[256u + i]) * skyScale
                + float(histBins[512u + i]) * emissiveScale;
        float start = cumulative;
        float end = cumulative + count;
        float takeStart = max(start, lowCount);
        float takeEnd = min(end, highCount);
        if (takeEnd > takeStart) {
            float take = takeEnd - takeStart;
            weightedLogLum += binCenter(i) * take;
            weightedCount += take;
        }
        cumulative = end;
    }

    float avgLogLum = weightedCount > 0.0 ? weightedLogLum / weightedCount : 0.0;
    // avgLogLum is log2 of scene luminance. evScene is the absolute scene value on EV100 scale.
    float evScene = avgLogLum + 3.0; // EV100 offset (ISO 100, K = 12.5)
    float compensation = curveCompensation(evScene);
    float effectiveSlope = curveEffectiveSlope(evScene);

    // Target absolute exposure multiplier: L_scene * target = key * 2^(evBias + compensation)
    float target = pc.key * exp2(pc.evBias - avgLogLum + compensation);
    target = clamp(target, exp2(pc.minEv), exp2(pc.maxEv));

    bool initialized = stateBuf[0].initialized != 0u;
    bool reset = !initialized || stateBuf[0].resetSeq != pc.resetSeq;
    float targetEv = log2(max(target, 1.0e-12));
    if (reset) {
        stateBuf[0].resetSeq = pc.resetSeq;
    }
    float prevEv = reset ? targetEv : log2(max(stateBuf[0].previous, 1.0e-12));

    // Smooth in EV space: rate depends on whether scene got darker (targetEv > prevEv) or brighter
    float exposureEv = prevEv;
    if (!reset) {
        float deltaEv = targetEv - prevEv;
        float rate = deltaEv > 0.0 ? pc.adaptDarken : pc.adaptBrighten;
        float alpha = 1.0 - exp(-pc.frameTimeSeconds / max(rate, 1.0e-4));
        exposureEv = prevEv + deltaEv * clamp(alpha, 0.0, 1.0);
    }
    float exposure = exp2(exposureEv);

    stateBuf[0].previous = exposure;
    stateBuf[0].initialized = 1u;
    stateBuf[0].evScene = evScene;
    stateBuf[0].evTarget = targetEv;
    stateBuf[0].evApplied = exposureEv;
    stateBuf[0].clipLowFrac = (float(histBins[0]) + float(histBins[256]) * skyScale
            + float(histBins[512]) * emissiveScale) / total;
    stateBuf[0].clipHighFrac = (float(histBins[255]) + float(histBins[511]) * skyScale
            + float(histBins[767]) * emissiveScale) / total;
    stateBuf[0].meteringSkyScale = skyScale;
    stateBuf[0].meteringSkyFrac = skyPopulation * skyScale / total;
    stateBuf[0].curveCompensation = compensation;
    stateBuf[0].effectiveSlope = effectiveSlope;
    stateBuf[0].meteringEmissiveScale = emissiveScale;
    stateBuf[0].meteringEmissiveFrac = emissivePopulation * emissiveScale / total;

    exposureImage[int2(0, 0)] = exposure;
}
