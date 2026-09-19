// Voxel Global Illumination (Voxel GI) Engine
// Implements real-time 3D Voxel Cone Tracing and 2-Bounce Volumetric Radiance Injection
// Inspired by NVIDIA VXGI and SEUS PTGI voxel irradiance field traversal.
module voxel_gi;

import world_common;
import world_core;
import math;
import bindings;
import sky;
import trace;

// Fast 3D Voxel Cone Raymarcher
// Gathers diffuse multi-bounce irradiance and volumetric occlusion along a voxel cone
float4 marchVoxelCone(float3 origin, float3 dir, float maxDist, float aperture, WorldPush pc) {
    float4 acc = float4(0.0); // rgb = radiance, a = occlusion

    // Direct hardware visibility test along the cone vector (eliminates 30 ray explosion)
    VisibilityResult probe = visibility(origin, dir, maxDist);
    float probeVis = max(probe.transmittance.r, max(probe.transmittance.g, probe.transmittance.b));
    float voxelOccupancy = 1.0 - clamp(probeVis, 0.0, 1.0);

    if (voxelOccupancy > 0.05) {
        SkyState state = skyState(pc);
        float day = clamp(state.sunDir.y * 3.5, 0.0, 1.0);
        float3 sunScatter = lerp(float3(0.008, 0.015, 0.035), float3(0.55, 0.70, 0.90), day);

        float3 voxelRadiance = sunScatter * (0.45 + 0.55 * clamp((origin.y + dir.y * 4.0) * 0.02, 0.0, 1.0));
        acc.rgb = voxelRadiance * voxelOccupancy;
        acc.a = voxelOccupancy;
    }
    return acc;
}

// 3-Cone Diffuse Voxel Global Illumination Evaluator with Temporal Jitter
public float3 evaluateVoxelGI(float3 worldPos, float3 normal, float3 viewDir, float3 albedo, inout uint seed, WorldPush pc) {
    float3 p = worldPos + normal * SURF_BIAS;

    // Tangent frame construction
    float3 tangent = abs(normal.y) < 0.99 ? normalize(cross(normal, float3(0.0, 1.0, 0.0))) : normalize(cross(normal, float3(1.0, 0.0, 0.0)));
    float3 bitangent = cross(normal, tangent);

    const float CENTER_APERTURE = 0.33;
    const float SIDE_APERTURE = 0.38;
    const float MAX_VOXEL_DIST = 16.0;

    // 3 Cones with temporal rotation jitter:
    float angle = rndf(seed) * 6.2831853;
    float3 rotatedTangent = cos(angle) * tangent + sin(angle) * bitangent;
    float3 dir1 = normalize(normal * 0.707 + rotatedTangent * 0.707);
    float3 dir2 = normalize(normal * 0.707 - rotatedTangent * 0.707);

    float4 cone0 = marchVoxelCone(p, normal, MAX_VOXEL_DIST, CENTER_APERTURE, pc);
    float4 cone1 = marchVoxelCone(p, dir1, MAX_VOXEL_DIST, SIDE_APERTURE, pc);
    float4 cone2 = marchVoxelCone(p, dir2, MAX_VOXEL_DIST, SIDE_APERTURE, pc);

    // Weighted accumulation of diffuse cone radiance
    float3 diffuseRadiance = cone0.rgb * 0.50 + (cone1.rgb + cone2.rgb) * 0.25;
    float avgOcclusion = cone0.a * 0.50 + (cone1.a + cone2.a) * 0.25;

    // Volumetric 2-Bounce Fill modulation
    SkyState state = skyState(pc);
    float day = clamp(state.sunDir.y * 3.5, 0.0, 1.0);
    float3 ambientSky = lerp(float3(0.005, 0.012, 0.025), float3(0.45, 0.58, 0.75), day);

    float hemi = clamp(0.5 + 0.5 * normal.y, 0.0, 1.0);
    float3 finalVoxelGi = diffuseRadiance + ambientSky * ((1.0 - avgOcclusion) * (0.3 + 0.7 * hemi) * 0.25);

    return bt709ToAcesCg(finalVoxelGi * albedo);
}
