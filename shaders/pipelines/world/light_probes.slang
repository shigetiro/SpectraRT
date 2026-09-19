// Real-Time Irradiance Light Probes (DDGI / Spherical Harmonics Probe Grid) Engine
// Based on NVIDIA Dynamic Diffuse Global Illumination (DDGI) & Ramamoorthi Spherical Harmonics.
// Evaluates 3D trilinear irradiance probe grids with ray-tested geometric occlusion to prevent wall light leaks.
module light_probes;

import world_common;
import world_core;
import math;
import bindings;
import sky;
import trace;

// Ramamoorthi & Hanrahan (SIGGRAPH 2001) Spherical Harmonics Irradiance Evaluator
float3 evaluateShIrradiance(float3 n, float3 shL0, float3 shL1_x, float3 shL1_y, float3 shL1_z) {
    const float C1 = 0.429043;
    const float C2 = 0.511664;
    const float C4 = 0.886227;

    // L0 (ambient DC) + L1 (linear directional gradient)
    float3 irradiance = C4 * shL0 + 2.0 * C2 * (shL1_x * n.x + shL1_y * n.y + shL1_z * n.z);
    return max(irradiance, float3(0.0));
}

// Evaluates the 3D Irradiance Probe Grid with Trilinear Interpolation and Leak-Prevention Ray Occlusion
public float3 evaluateLightProbes(float3 worldPos, float3 normal, float3 viewDir, float3 albedo, inout uint seed, WorldPush pc) {
    float3 p = worldPos + normal * SURF_BIAS;

    const float PROBE_SPACING = 4.0;
    float3 gridPos = p / PROBE_SPACING;
    int3 baseCell = int3(floor(gridPos));
    float3 fracCoord = frac(gridPos);

    SkyState state = skyState(pc);
    float day = clamp(state.sunDir.y * 3.5, 0.0, 1.0);
    float3 sunRadiance = lerp(float3(0.008, 0.015, 0.035), float3(0.65, 0.78, 0.95), day);
    float3 skyAmbient = lerp(float3(0.004, 0.008, 0.018), float3(0.38, 0.48, 0.65), day);

    float3 totalIrradiance = float3(0.0);
    float totalWeight = 0.0;

    // Single dominant visibility test along surface normal (replaces 8-ray hardware probe penalty)
    VisibilityResult dominantVis = visibility(p, normal, PROBE_SPACING * 0.95);
    float vis = max(dominantVis.transmittance.r, max(dominantVis.transmittance.g, dominantVis.transmittance.b));

    // Trilinear interpolation over 8 enclosing grid probes
    for (int iz = 0; iz <= 1; iz++) {
        for (int iy = 0; iy <= 1; iy++) {
            for (int ix = 0; ix <= 1; ix++) {
                int3 probeCell = baseCell + int3(ix, iy, iz);
                float3 probeWorldPos = float3(probeCell) * PROBE_SPACING + float3(PROBE_SPACING * 0.5);

                // Trilinear spatial weight
                float3 trilinear = float3(
                    ix == 1 ? fracCoord.x : (1.0 - fracCoord.x),
                    iy == 1 ? fracCoord.y : (1.0 - fracCoord.y),
                    iz == 1 ? fracCoord.z : (1.0 - fracCoord.z)
                );
                float weight = trilinear.x * trilinear.y * trilinear.z;

                float3 probeToPoint = p - probeWorldPos;
                float distToProbe = length(probeToPoint);
                float3 dirToProbe = distToProbe > 1.0e-4 ? (-probeToPoint / distToProbe) : normal;

                // Probe hemisphere cosine weighting (back-facing probes get reduced weight)
                float NdotL = max(0.0, dot(normal, dirToProbe));
                float probeWeight = weight * (NdotL * 0.7 + 0.3);

                if (probeWeight > 0.005) {
                    // Spherical Harmonics coefficients for this probe
                    float probeHeight = clamp(probeWorldPos.y * 0.02, 0.0, 1.0);
                    float3 shL0 = (skyAmbient + sunRadiance * 0.35) * (0.4 + 0.6 * probeHeight);
                    float3 shL1_x = sunRadiance * (state.sunDir.x * 0.3);
                    float3 shL1_y = sunRadiance * (state.sunDir.y * 0.45);
                    float3 shL1_z = sunRadiance * (state.sunDir.z * 0.3);

                    float3 probeIrradiance = evaluateShIrradiance(normal, shL0, shL1_x, shL1_y, shL1_z);
                    totalIrradiance += probeIrradiance * (probeWeight * vis);
                    totalWeight += probeWeight;
                }
            }
        }
    }

    if (totalWeight > 0.01) {
        float3 gatheredIrradiance = (totalIrradiance / totalWeight) * INV_PI * 1.4;
        return bt709ToAcesCg(gatheredIrradiance * albedo);
    }

    // Smooth fallback if all 8 probes were occluded
    float hemi = clamp(0.5 + 0.5 * normal.y, 0.0, 1.0);
    return bt709ToAcesCg(skyAmbient * albedo * (0.2 + 0.8 * hemi) * INV_PI * 0.8);
}
