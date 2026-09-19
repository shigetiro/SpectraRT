// Atmospheric Fog, Distance Haze, and Volumetric Crepuscular Sunbeams (God Rays)
module world_fog;

import world_common;
import world_core;
import sky;
import bindings;
import trace;
import volumetric_clouds;

static const float FOG_MAX_OPTICAL_DEPTH = 12.0;

// Henyey-Greenstein phase function for forward-scattering light shafts
public float fogHgPhase(float cosTheta, float g) {
    float g2 = g * g;
    return (1.0 - g2) / (4.0 * 3.14159265 * pow(max(1.0 + g2 - 2.0 * g * cosTheta, 1.0e-4), 1.5));
}

// Smooth, mathematically exact analytic integration of exponential height fog + Subterranean Cave Fog
public float analyticFogOpticalDepth(float originY, float rayY, float distance, WorldPush pc) {
    float density0 = pc.fogParams.x;
    if (distance <= 0.0 || density0 <= 0.0) return 0.0;

    uint dimId = (pc.flags >> 17u) & 0x03u;
    if (dimId == 1u) {
        // Nether subterranean volcanic smoke haze
        float netherDensity = max(pc.fogParams.x, 0.006) * 0.85;
        return min(netherDensity * min(distance, 180.0) * 0.05, FOG_MAX_OPTICAL_DEPTH);
    }
    if (dimId == 2u) {
        // The End: crystal clear cosmic void
        return 0.0;
    }

    float falloff = max(pc.fogParams.y, 0.005);
    float baseHeight = pc.fogParams.z;
    float absOriginY = originY + pc.cloudAnchor.z; // True absolute world Y

    float startH = absOriginY - baseHeight;

    // Exponential height density factor: increases exponentially as altitude descends
    float clampedStartH = clamp(startH, -96.0, 192.0);
    float expStart = exp(-falloff * clampedStartH);

    // Closed-form analytic integration along the ray
    float k = falloff * rayY;
    float kDist = k * distance;
    float integral;
    if (abs(kDist) < 1.0e-3) {
        integral = distance * (1.0 - 0.5 * kDist + (kDist * kDist) / 6.0);
    } else {
        integral = (1.0 - exp(-kDist)) / (k + sign(k == 0.0 ? 1.0 : k) * 1.0e-7);
        integral = max(integral, 0.0);
    }

    // Height-dependent fog component based directly on configured base density
    float heightFog = density0 * expStart * integral;

    // Uniform atmospheric distance haze ensuring smooth horizon aerial perspective at any altitude
    float distanceHaze = density0 * 0.15 * distance;

    float tau = heightFog + distanceHaze;
    return min(tau, FOG_MAX_OPTICAL_DEPTH);
}

// Volumetric Crepuscular Sunbeams (Stratified Dual-Range Ray Marching with Colored Stained Glass Transmission)
// Near-field captures indoor rooms and window beams; far-field captures landscape crepuscular rays
float3 marchVolumetricLightShafts(float3 rayOrigin, float3 rayDir, float maxDist,
                                  float3 lightDir, float3 lightRadiance, WorldPush pc) {
    bool isHybridRt = (pc.flags & (1u << 24u)) != 0u;
    bool hybridShadows = (pc.flags & (1u << 25u)) != 0u;
    if (isHybridRt && !hybridShadows) return float3(0.0);
    if (lightDir.y <= 0.01 || pc.fogParams.w <= 0.001) return float3(0.0);

    float marchDist = min(maxDist, 200.0);
    if (marchDist <= 0.4) return float3(0.0);

    float VdotL = dot(rayDir, lightDir);
    // Dual-lobe Henyey-Greenstein scattering: forward Mie peak + wide ambient aerosol scattering
    float forwardPhase = fogHgPhase(VdotL, 0.68);
    float backPhase = fogHgPhase(VdotL, -0.22);
    float phase = max(forwardPhase * 0.75 + backPhase * 0.25, 0.035);

    // Fast analytic cloud shadow pre-check once before loop
    float cloudVis = 1.0;
    if (pc.cloudSettings0.w > 0.001) {
        cloudVis = sampleCloudShadowAtWorldPos(rayOrigin + lightDir * 32.0, lightDir, pc);
        if (cloudVis <= 0.01) return float3(0.0);
    }

    // Spatial + temporal blue-noise-style jitter for smooth frame-to-frame reconstruction
    float dither = frac(sin(dot(rayDir.xy * 1000.0, float2(12.9898, 78.233)) + float(pc.frameIndex) * 0.6180339) * 43758.5453);

    float3 accumulatedBeams = float3(0.0);
    float beamDensity = 0.0085 * pc.fogParams.w;

    // Dual-range division:
    // Near-field (0.4m to 24.0m) covers indoor rooms, window openings, houses, and caves.
    // Far-field (24.0m to marchDist) covers long-range landscape crepuscular rays.
    float nearMax = min(marchDist, 24.0);
    bool hasFarField = (marchDist > 24.0);

    // Indoor contrast multiplier: near-field interior beams have sharper contrast against dark interiors
    float indoorBoost = (marchDist < 30.0) ? 1.6 : 1.0;

    // Near-field sampling: 4 steps dedicated to 0.4m - 24.0m
    const int nearSteps = 4;
    float tNear = 0.4;
    for (int i = 0; i < nearSteps; i++) {
        float fracStep = (float(i) + 0.3 + dither * 0.5) / float(nearSteps);
        // Quadratic distribution in near-field so window proximity is densely sampled
        float t = lerp(tNear, nearMax, fracStep * fracStep);
        if (t >= nearMax) break;

        float dt = (nearMax - tNear) / float(nearSteps) * (2.0 * fracStep);
        float3 samplePos = rayOrigin + rayDir * t;

        VisibilityResult shadow = visibility(samplePos, lightDir, 260.0);
        // Full 3-channel vector glass transmittance preserved (stained glass casts colored rays!)
        float3 beamTransmittance = shadow.transmittance * cloudVis;

        if (max(beamTransmittance.r, max(beamTransmittance.g, beamTransmittance.b)) > 0.01) {
            float depthFade = exp(-t * 0.025);
            accumulatedBeams += lightRadiance * beamTransmittance * (phase * beamDensity * dt * depthFade * indoorBoost);
        }
    }

    // Far-field sampling: 3 clustered steps from 24.0m to marchDist
    if (hasFarField) {
        const int farSteps = 3;
        float tFarStart = 24.0;
        float tFarEnd = marchDist;
        for (int j = 0; j < farSteps; j++) {
            float fracFar = (float(j) + 0.3 + dither * 0.5) / float(farSteps);
            float t = tFarStart * pow(tFarEnd / tFarStart, fracFar);
            if (t >= tFarEnd) break;

            float dt = (tFarEnd - tFarStart) / float(farSteps) * (t / tFarEnd * 1.5 + 0.5);
            float3 samplePos = rayOrigin + rayDir * t;

            VisibilityResult shadow = visibility(samplePos, lightDir, 260.0);
            float3 beamTransmittance = shadow.transmittance * cloudVis;

            if (max(beamTransmittance.r, max(beamTransmittance.g, beamTransmittance.b)) > 0.01) {
                float depthFade = exp(-t * 0.032);
                accumulatedBeams += lightRadiance * beamTransmittance * (phase * beamDensity * dt * depthFade);
            }
        }
    }

    return accumulatedBeams;
}



// Atmospheric fog and volumetric light scattering
public void applyFogSegment(float3 segmentOrigin, float3 rayDir, float segmentDistance,
                            int bounce, WorldPush wp, float3 lightDir, float3 lightRadiance,
                            bool isOpenSky,
                            inout float3 radiance, inout float3 pathThroughput) {
    if (segmentDistance <= 0.5) return;

    uint dimId = (wp.flags >> 17u) & 0x03u;

    // Atmospheric distance fog with subtle rain haze
    float baseDensity = (wp.fogParams.x > 0.0) ? wp.fogParams.x : 0.0;
    float rainHaze = (dimId == 0u) ? wp.weatherParams.x * 0.008 : 0.0;
    float fogTau = analyticFogOpticalDepth(segmentOrigin.y, rayDir.y, min(segmentDistance, 1000.0), wp) + rainHaze * min(segmentDistance, 140.0);

    // Low-Altitude Mountain Valley Mist (smooth continuous pitch fade, no hard horizon borders)
    float mistIntensity = wp.cloudTuning1.z;
    float absCamY = segmentOrigin.y + wp.cloudAnchor.z;
    float pitchFade = smoothstep(0.12, -0.05, rayDir.y);
    if (mistIntensity > 0.01 && dimId == 0u && pitchFade > 0.001) {
        float mistBase = 58.0;
        float mistTop = 84.0;
        float sampleDist = min(segmentDistance * 0.45, 60.0);
        float avgY = absCamY + rayDir.y * sampleDist;
        if (avgY >= mistBase - 6.0 && avgY <= mistTop + 6.0) {
            float heightFade = smoothstep(mistBase - 6.0, mistBase + 4.0, avgY) * smoothstep(mistTop + 6.0, mistTop - 4.0, avgY);
            if (heightFade > 0.01) {
                float3 mistPos = segmentOrigin + rayDir * sampleDist;
                float2 mistUV = (mistPos.xz + float2(wp.cloudAnchor.w * 0.12, wp.cloudAnchor.w * 0.04)) * 0.0055;
                float mn0 = cloudNoise2D(mistUV);
                float mn1 = cloudNoise2D(mistUV * 2.4 + float2(13.1, -9.7));
                float mistNoise = smoothstep(0.38, 0.72, mn0 * 0.65 + mn1 * 0.35);
                
                float effectiveMistDist = min(segmentDistance, 120.0);
                float mistTau = mistNoise * heightFade * pitchFade * mistIntensity * (effectiveMistDist * 0.0006);
                fogTau += mistTau;
            }
        }
    }

    float fogT = exp(-fogTau);

    float3 totalFogRadiance = float3(0.0);

    bool isUnderground = (dimId == 1u);

    // Volumetric Crepuscular God Rays: evaluated for Overworld towards sun
    if (dimId == 0u && bounce == 0 && wp.fogParams.w > 0.001 && lightDir.y > 0.01) {
        float maxBeamDist = isOpenSky ? 220.0 : min(segmentDistance, 220.0);
        float3 beams = marchVolumetricLightShafts(segmentOrigin, rayDir, maxBeamDist, lightDir, lightRadiance, wp);
        totalFogRadiance += beams;
    }


    // Atmospheric in-scattering ambient horizon haze: calibrated directly to celestial sky radiance
    // so distant mountains and horizons smoothly merge into the sky without dark borders or harsh seams
    float3 fogInScatter = float3(0.0);

    if (dimId == 0u) {
        float day = clamp(lightDir.y * 3.5, 0.0, 1.0);
        float sunset = clamp(1.0 - abs(lightDir.y) * 4.0, 0.0, 1.0);
        float celestialScale = max(dot(lightRadiance, float3(0.2126, 0.7152, 0.0722)), 0.05);
        
        float3 dayHaze = float3(0.52, 0.70, 0.94) * (celestialScale * 0.16 + 0.02);
        float3 sunsetHaze = float3(1.00, 0.58, 0.28) * (celestialScale * 0.26 + 0.02);
        float3 nightHaze = float3(0.010, 0.018, 0.038) * (celestialScale * 0.08 + 0.005);
        
        float3 horizonHaze = lerp(nightHaze, lerp(dayHaze, sunsetHaze, sunset), day);
        fogInScatter = horizonHaze * (1.0 - fogT);
    } else if (dimId == 1u) {
        fogInScatter = float3(0.045, 0.008, 0.003) * (1.0 - fogT);
    } else if (dimId == 2u) {
        fogInScatter = float3(0.012, 0.004, 0.022) * (1.0 - fogT);
    }
    totalFogRadiance += fogInScatter;

    // Thunderstorm Lightning Atmospheric Flash
    float flashFactor = (wp.weatherParams.y > 1.0) ? saturate((wp.weatherParams.y - 1.0) * 0.1) : 0.0;
    if (flashFactor > 0.001 && !isUnderground && dimId == 0u) {
        float3 lightningFog = float3(0.70, 0.82, 1.30) * (flashFactor * 3.5);
        totalFogRadiance += lightningFog * (1.0 - fogT);
    }

    if (isOpenSky) {
        radiance = radiance * fogT + totalFogRadiance;
    } else {
        radiance += pathThroughput * totalFogRadiance;
        pathThroughput *= fogT;
    }
}
