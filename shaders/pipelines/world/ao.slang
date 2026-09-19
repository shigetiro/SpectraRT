// Ambient Occlusion Engine supporting RTAO, Screen-Space GTAO, Voxel AO, and Hybrid Blending
import world_common;
import world_core;
import math;
import bindings;
import trace;

// 1. Ray-Traced Ambient Occlusion (RTAO)
public float evaluateRTAO(float3 p, float3 n, float radius, uint sampleCount, inout uint seed) {
    if (sampleCount == 0u || radius <= 0.01) return 1.0;
    float unoccluded = 0.0;
    for (uint i = 0u; i < sampleCount; i++) {
        float3 rayDir = cosineDir(n, seed);
        VisibilityResult res = visibility(p + n * SURF_BIAS, rayDir, radius);
        float vis = max(res.transmittance.r, max(res.transmittance.g, res.transmittance.b));
        unoccluded += vis;
    }
    return clamp(unoccluded / float(sampleCount), 0.0, 1.0);
}

// 2. Screen-Space Ground Truth Ambient Occlusion (GTAO)
public float evaluateGTAO(float2 uv, float3 normal, float radius) {
    uint depthW, depthH;
    gDepth.GetDimensions(depthW, depthH);
    int2 centerPix = clamp(int2(uv * float2(depthW, depthH)), int2(0), int2(depthW - 1, depthH - 1));
    float centerDepth = gDepth[centerPix];
    if (centerDepth <= 1.0e-5) return 1.0; // Sky / Void

    float occlusion = 0.0;
    const int DIRECTIONS = 4;
    const int STEPS = 3;
    float stepSize = (radius * 16.0) / float(STEPS);

    for (int d = 0; d < DIRECTIONS; d++) {
        float angle = float(d) * (3.14159265 / float(DIRECTIONS));
        float2 dir = float2(cos(angle), sin(angle));
        for (int s = 1; s <= STEPS; s++) {
            float2 sampleUv = uv + dir * (float(s) * stepSize / float2(depthW, depthH));
            int2 sPix = clamp(int2(sampleUv * float2(depthW, depthH)), int2(0), int2(depthW - 1, depthH - 1));
            float sDepth = gDepth[sPix];
            float diff = centerDepth - sDepth;
            if (diff > 0.0005 && diff < 0.05) {
                occlusion += (1.0 - diff / 0.05) / float(DIRECTIONS * STEPS);
            }
        }
    }
    return clamp(1.0 - occlusion * 1.5, 0.12, 1.0);
}

// 3. Multi-Method Master Ambient Occlusion Evaluator
// aoMethod: 0=Vanilla, 1=Fast SSAO, 2=HQ SSAO, 3=GTAO, 4=SSRT, 5=RTAO, 6=GTAO+SSAO, 7=Horizon, 8=Hybrid, 9=Material, 10=OFF
public float evaluateAmbientOcclusion(uint aoMethod, float3 p, float3 n, float2 uv, float materialAo, inout uint seed, bool isPrimaryRay = true) {
    if (aoMethod == 10u) {
        return 1.0; // AO OFF
    } else if (aoMethod == 9u || aoMethod == 0u) {
        return materialAo; // Vanilla vertex / texture AO
    } else if (aoMethod == 5u) {
        // Hardware Ray-Traced Ambient Occlusion (RTAO)
        float rtao = evaluateRTAO(p, n, 1.5, 1u, seed);
        return rtao;
    } else if (aoMethod == 8u) {
        // Hybrid: RTAO macro geometry + GTAO screen-space contact occlusion
        float rtao = evaluateRTAO(p, n, 1.5, 1u, seed);
        float ssAo = isPrimaryRay ? evaluateGTAO(uv, n, 1.2) : 1.0;
        return min(min(rtao, ssAo), materialAo);
    } else {
        // SSAO / GTAO / Horizon AO modes (1, 2, 3, 4, 6, 7)
        float ssAo = isPrimaryRay ? evaluateGTAO(uv, n, (aoMethod == 7u) ? 3.0 : 1.5) : 1.0;
        return min(ssAo, materialAo);
    }
}
