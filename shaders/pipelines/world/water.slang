// Water surface: wave spectrum, normal perturbation, anti-aliased dynamic Voronoi caustics.
module water;

import world_common;
import world_core;

public static const float WATER_WAVE_STRENGTH = 0.28; // physical wave slope scale
public static const float WAVE_SPEED = 0.85;          // natural ripple speed
public static const int   WAVE_COUNT = 8;             // λ = 14 m … 0.15 m
public static const float WAVE_G = 9.81;
public static const float WAVE_MEANDER = 1.35;

public float getWaterWaveHeight() {
    float rawW = worldPush.waterAnchor.w;
    return (rawW >= 10.0) ? (floor(rawW / 10.0) * 0.1) : 1.0;
}

public float getWaterClarity() {
    float rawW = worldPush.waterAnchor.w;
    float c = (rawW >= 10.0) ? (rawW - floor(rawW / 10.0) * 10.0) : rawW;
    return clamp(c, 0.05, 1.0);
}

public float waterWaveLodWeight(float wavelength, float footprint) {
    float cyclesPerPixel = max(footprint, 0.0) / max(wavelength, 1.0e-4);
    return 1.0 - smoothstep(0.20, 0.55, cyclesPerPixel);
}

// Dynamically compute wind vector and strength from weather conditions
float2 getDynamicWind(float rainFactor, float t) {
    // Stable prevailing wind vector for smooth, coherent wave travel without chaotic oscillation
    float angle = 0.45;
    return float2(cos(angle), sin(angle));
}

public void waterWaveSpectrum<let WITH_DT : int>(float2 p, float t, float footprint,
                                          out float2 grad, out float2 gradDt) {
    const float Q[8] = { 0.030, 0.035, 0.042, 0.050, 0.060, 0.065, 0.058, 0.038 };
    float rain = worldPush.weatherParams.x;
    float windSpeedMult = 1.0 + rain * 0.15;
    t *= WAVE_SPEED * windSpeedMult;
    float2 windDir = getDynamicWind(rain, t);

    grad = float2(0.0, 0.0);
    gradDt = float2(0.0, 0.0);
    float lambda = 14.0;
    for (int i = 0; i < WAVE_COUNT; i++) {
        float lodWeight = waterWaveLodWeight(lambda, footprint);
        if (lodWeight <= 0.0) break;
        float k = 2.0 * PI / lambda;
        float w = sqrt(WAVE_G * k);
        // Multi-directional harmonic angular dispersion (prevents unidirectional striping)
        float spread = sin(float(i) * 1.85 + 0.6) * 0.95 + cos(float(i) * 2.7) * 0.45;
        float cs = cos(spread), sn = sin(spread);
        float2 d = float2(windDir.x * cs - windDir.y * sn, windDir.x * sn + windDir.y * cs);
        float ph = k * dot(d, p) - w * t + 1.7 * float(i) * float(i);
        float2 dph = k * d;
        float phDt = -w;
        float2 dphDt = float2(0.0, 0.0);
        if (i < 4) {
            float2 pd = float2(-d.y, d.x);
            float wph = 0.4 * k * dot(pd, p) + 0.5 * w * t;
            ph += WAVE_MEANDER * sin(wph);
            dph += (WAVE_MEANDER * cos(wph) * 0.4 * k) * pd;
            if (WITH_DT != 0) {
                float wphDt = 0.5 * w;
                phDt += WAVE_MEANDER * cos(wph) * wphDt;
                dphDt = (-WAVE_MEANDER * sin(wph) * wphDt * 0.4 * k) * pd;
            }
        }
        // Smooth sine wave profile without harsh trochoidal knife-edge crests
        float S = 1.0 + 0.10 * float(i);
        float sinPh = sin(ph);
        float cosPh = cos(ph);
        float e = exp(S * (sinPh - 1.0));
        float amplitude = lodWeight * (Q[i] / k) * S * (1.0 + rain * 0.15);
        grad += amplitude * cosPh * e * dph;
        if (WITH_DT != 0) {
            gradDt += amplitude * e
                    * (phDt * (-sinPh + S * cosPh * cosPh) * dph + cosPh * dphDt);
        }
        lambda /= 1.5;
    }
    float waveHeightMult = getWaterWaveHeight();
    grad *= WATER_WAVE_STRENGTH * waveHeightMult;
    gradDt *= WATER_WAVE_STRENGTH * waveHeightMult;
}

public float2 waterWaveGrad(float2 p, float t, float footprint) {
    float2 grad, gradDt;
    waterWaveSpectrum<0>(p, t, footprint, grad, gradDt);
    return clamp(grad, float2(-0.12), float2(0.12));
}

public float2 waterWaveGrad(float2 p, float t) {
    return waterWaveGrad(p, t, 0.0);
}

// Dynamic Raindrop Splash Rings
// Smooth concentric expanding ripple rings across water bodies during rain
public float2 sampleRaindropRipples(float2 worldXZ, float t, float rain, float footprint = 0.0) {
    if (rain < 0.02) return float2(0.0, 0.0);
    // Smooth distance attenuation: prevent sub-pixel high-frequency aliasing on distant water
    float lodFade = 1.0 / (1.0 + footprint * 40.0);
    if (lodFade < 0.01) return float2(0.0, 0.0);

    float2 totalGrad = float2(0.0, 0.0);
    for (int grid = 0; grid < 2; grid++) {
        float scale = (grid == 0) ? 2.6 : 3.8;
        float speed = (grid == 0) ? 2.0 : 2.6;
        float timeOffset = float(grid) * 3.41;
        float2 uv = worldXZ * scale + float2(timeOffset * 0.2, timeOffset * 0.15);
        float2 baseCell = floor(uv);
        float2 f = frac(uv);

        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                float2 neighbor = float2(float(dx), float(dy));
                float2 cell = baseCell + neighbor;
                uint2 u = uint2(int2(cell) + 32768);
                uint h1 = u.x * 1597334677u ^ u.y * 3812015801u;
                h1 = (h1 ^ (h1 >> 16u)) * 0x45d9f3bu;
                h1 = (h1 ^ (h1 >> 16u)) * 0x45d9f3bu;
                float2 h = float2(h1 & 0xFFFFu, (h1 >> 16u) & 0xFFFFu) / 65535.0;

                float cycle = t * speed + h.x * 6.28318 + timeOffset;
                float age = frac(cycle);

                float2 dropCenter = neighbor + (h - 0.5) * 0.60;
                float2 toPixel = f - dropCenter;
                float r = length(toPixel);

                float r0 = age * 0.48;
                float dr = r - r0;
                float ringWidth = 0.14;
                float ringDist = abs(dr);

                if (ringDist < ringWidth && r >= 0.02) {
                    float window = smoothstep(ringWidth, 0.0, ringDist);
                    float wave = sin(dr * (PI / ringWidth)) * window;
                    float fadeIn = smoothstep(0.0, 0.12, age);
                    float amp = wave * fadeIn * (1.0 - smoothstep(0.20, 0.95, age)) * exp(-r * 3.2);
                    float2 dir = toPixel / r;
                    totalGrad += dir * amp;
                }
            }
        }
    }
    // Subtle physical ripple amplitude with distance LOD fade:
    return totalGrad * (0.0025 * rain * lodFade);
}

public void waterWaveGradTemporal(float2 p, float currentT, float previousT, float footprint,
                           out float2 currentGrad, out float2 previousGrad) {
    float2 gradDt;
    waterWaveSpectrum<1>(p, currentT, footprint, currentGrad, gradDt);
    previousGrad = currentGrad - (currentT - previousT) * WAVE_SPEED * gradDt;
    float rain = worldPush.weatherParams.x;
    if (rain > 0.02) {
        float2 rGradCurr = sampleRaindropRipples(p, currentT, rain, footprint);
        float2 rGradPrev = sampleRaindropRipples(p, previousT, rain, footprint);
        currentGrad += rGradCurr;
        previousGrad += rGradPrev;
    }
    currentGrad = clamp(currentGrad, float2(-0.12), float2(0.12));
    previousGrad = clamp(previousGrad, float2(-0.12), float2(0.12));
}

public float3 applyWaterWaves(float3 nGeo, float2 worldXZ, float t, float footprint) {
    if (abs(nGeo.y) < 0.25) return nGeo;
    float2 grad = waterWaveGrad(worldXZ, t, footprint);
    float rain = worldPush.weatherParams.x;
    if (rain > 0.02) {
        grad += sampleRaindropRipples(worldXZ, t, rain, footprint);
    }
    grad = clamp(grad, float2(-0.12), float2(0.12));
    float3 up = normalize(float3(-grad.x, 1.0, -grad.y));
    return nGeo.y >= 0.0 ? up : -up;
}

// Shoreline Foam & Breaker Whitecaps
// Generates frothy foam where water meets solid terrain (waterDepth < 0.40m)
// and on steep wave crests / breaker slopes (length(waveGrad) > 0.18).
public struct WaterFoamResult {
    public float foamMask;
    public float3 foamNormal;
};

public WaterFoamResult sampleWaterFoam(float2 worldXZ, float t, float waterDepth, float2 waveGrad, float normalY) {
    WaterFoamResult result;
    result.foamMask = 0.0;
    result.foamNormal = float3(0.0, 1.0, 0.0);

    // Shoreline wash and breaker foam only form on horizontal water surfaces (oceans, lakes, rivers).
    // Vertical falling water columns (waterfalls, cliff runoff where normalY < 0.65) must never form shoreline foam!
    float horizontalFactor = smoothstep(0.60, 0.85, normalY);
    if (horizontalFactor <= 0.0) {
        return result;
    }

    // Shoreline wash condition: shallow water depth against terrain blocks
    float shoreWobble = sin(worldXZ.x * 0.8 + t * 1.5) * cos(worldXZ.y * 0.8 - t * 1.2) * 0.08;
    float effectiveDepth = max(0.0, waterDepth + shoreWobble);
    float shoreMask = smoothstep(0.35, 0.02, effectiveDepth);

    // Foam only forms at shallow shorelines, never across open water
    float totalFoamPresence = shoreMask * horizontalFactor;
    if (totalFoamPresence < 0.01) {
        return result;
    }

    // High-frequency cellular Voronoi bubbles
    float2 pFoam = worldXZ * 5.5 + float2(sin(t * 0.4), cos(t * 0.4)) * 0.2;
    float2 g = floor(pFoam);
    float2 f = frac(pFoam);
    float minDist = 8.0;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            float2 cell = float2(float(x), float(y));
            uint2 uF = uint2(int2(g + cell) + 32768);
            uint hF = uF.x * 2246822519u ^ uF.y * 3266489917u;
            hF = (hF ^ (hF >> 16u)) * 0x45d9f3bu;
            float h = float(hF & 0xFFFFu) / 65535.0;
            float2 center = cell + 0.5 + 0.25 * sin(t * 1.8 + 6.2831 * h);
            minDist = min(minDist, length(f - center));
        }
    }
    float bubbles = smoothstep(0.08, 0.38, minDist) * (1.0 - smoothstep(0.42, 0.48, minDist));
    float foamTexture = saturate(bubbles * 1.6 + smoothstep(0.35, 0.05, minDist) * 0.7);

    // Fine capillary octave
    float fineNoise = sin(worldXZ.x * 16.0 + sin(worldXZ.y * 14.0)) * cos(worldXZ.y * 16.0 + t * 2.0) * 0.5 + 0.5;
    foamTexture = saturate(foamTexture * 0.75 + fineNoise * 0.25);

    result.foamMask = totalFoamPresence * foamTexture;
    return result;
}

public WaterFoamResult sampleWaterFoam(float2 worldXZ, float t, float waterDepth, float2 waveGrad) {
    return sampleWaterFoam(worldXZ, t, waterDepth, waveGrad, 1.0);
}

// // Dynamic organic wave caustic network
float voronoiCaustic(float2 uv, float t) {
    float2 p = uv * 2.2;
    float2 i = floor(p);
    float2 f = frac(p);
    float minD1 = 1.0;
    float minD2 = 1.0;

    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            float2 neighbor = float2(float(x), float(y));
            float2 pt = 0.5 + 0.42 * sin(t * 1.5 + 6.2831 * float2(
                frac(sin(dot(i + neighbor, float2(127.1, 311.7))) * 43758.5453),
                frac(sin(dot(i + neighbor, float2(269.5, 183.3))) * 43758.5453)
            ));
            float2 diff = neighbor + pt - f;
            float d = length(diff);
            if (d < minD1) {
                minD2 = minD1;
                minD1 = d;
            } else if (d < minD2) {
                minD2 = d;
            }
        }
    }
    float edge = minD2 - minD1;
    return pow(max(1.0 - edge * 1.6, 0.0), 3.5) * 3.0;
}

public float waterCaustic(float3 exitPos, float3 lightDir, float waterDist) {
    if ((worldPush.flags & 32u) == 0u) return 1.0;
    float fade = smoothstep(0.02, 0.15, max(lightDir.y, 0.0));
    if (fade <= 0.0) return 1.0;
    float h = max(waterDist * max(lightDir.y, 0.1), 0.05);

    // Deep water physical absorption & diffusion
    float depthDecay = exp(-h * 0.10);

    float t = worldPush.waterParams.w;
    float2 base = (exitPos.xz + worldPush.waterAnchor.xy) * 0.45;

    // Dual-layer animated Voronoi caustic webs
    float c1 = voronoiCaustic(base + float2(t * 0.03, t * 0.02), t);
    float c2 = voronoiCaustic(base * 1.7 - float2(t * 0.02, t * 0.03), t * 1.3);
    float causticIntensity = (c1 * 0.65 + c2 * 0.35);

    // Energy conserving: average is 1.0, caustic networks create bright peaks without turning base sand dark
    return 1.0 + (causticIntensity - 1.0) * (0.85 * fade * depthDecay);
}

public float waterCaustic(float3 exitPos, float3 lightDir, float waterDist,
                          float receiverRoughness, float3 receiverNormal) {
    float c = waterCaustic(exitPos, lightDir, waterDist);
    float roughnessFactor = 1.0 / (1.0 + 1.2 * saturate(receiverRoughness));
    return 1.0 + (c - 1.0) * roughnessFactor;
}

