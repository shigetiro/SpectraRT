// Real-Time Screen-Space Global Illumination (SSGI) Engine
// Computes physically accurate screen-space indirect diffuse GI, multi-bounce color bleeding,
// and local emissive bounce lighting by projecting world-space hemisphere rays into clip space
// and marching linear view-space depth with geometric rejection and thickness testing.
module ssgi;

import world_common;
import world_core;
import math;
import bindings;
import sky;

// Unprojects a screen UV and hardware reversed-Z depth into camera-relative 3D coordinates
float3 ssgiUnprojectCamRel(float2 uv, float depth, WorldPush pc) {
    float2 ndc = uv * 2.0 - 1.0;
    float4 clip = float4(ndc.x, ndc.y, depth, 1.0);
    float4 h = mul(pc.invViewProj, clip);
    return h.xyz / max(h.w, 1.0e-5);
}

public float3 evaluateSSGI(float3 worldPos, float3 normal, float3 viewDir, float3 albedo, float2 screenUv, inout uint seed, WorldPush pc) {
    uint depthW, depthH;
    gDepth.GetDimensions(depthW, depthH);
    int2 centerPix = clamp(int2(screenUv * float2(depthW, depthH)), int2(0), int2(depthW - 1, depthH - 1));
    float centerDepth = gDepth[centerPix];
    if (centerDepth <= 1.0e-5) return float3(0.0); // Sky / Void

    float3 P = worldPos - pc.camOffset; // Camera-relative shading point

    const int NUM_RAYS = 4;
    const int NUM_STEPS = 8;
    const float MAX_RAY_DIST = 14.0; // In world meters
    const float THICKNESS_TOLERANCE = 0.40; // 40 cm physical block surface thickness

    float3 accumulatedRadiance = float3(0.0);
    float totalWeight = 0.0;

    // Tangent frame construction around the surface normal
    float3 tangent = abs(normal.y) < 0.99 ? normalize(cross(normal, float3(0.0, 1.0, 0.0))) : normalize(cross(normal, float3(1.0, 0.0, 0.0)));
    float3 bitangent = cross(normal, tangent);

    float jitter = rndf(seed);
    float angleOffset = rndf(seed) * 6.2831853;

    for (int r = 0; r < NUM_RAYS; r++) {
        // Cosine-weighted hemisphere directional sampling in world space
        float phi = float(r) * (6.2831853 * 0.6180339) + angleOffset;
        float cosTheta = sqrt((float(r) + jitter) / float(NUM_RAYS));
        float sinTheta = sqrt(max(0.0, 1.0 - cosTheta * cosTheta));
        float3 localDir = float3(cos(phi) * sinTheta, sin(phi) * sinTheta, cosTheta);
        float3 worldSampleDir = tangent * localDir.x + bitangent * localDir.y + normal * localDir.z;

        // 3D start and end points in camera-relative coordinates
        float3 p0 = P + normal * 0.03;
        float3 p1 = p0 + worldSampleDir * MAX_RAY_DIST;

        // Project ray endpoints to screen clip space
        float4 clip0 = mul(pc.curViewProj, float4(p0, 1.0));
        float4 clip1 = mul(pc.curViewProj, float4(p1, 1.0));
        if (clip0.w <= 0.01) continue;

        // Clip ray against near plane if pointing backwards behind camera
        if (clip1.w <= 0.05) {
            float tNear = (0.05 - clip0.w) / max(clip1.w - clip0.w, 1.0e-4);
            clip1 = lerp(clip0, clip1, clamp(tNear, 0.0, 1.0));
        }

        float2 uv0 = clip0.xy / clip0.w * 0.5 + 0.5;
        float2 uv1 = clip1.xy / clip1.w * 0.5 + 0.5;
        float2 uvDelta = uv1 - uv0;

        float screenLen = length(uvDelta * float2(depthW, depthH));
        if (screenLen < 1.0) continue;

        float2 uvStep = uvDelta / float(NUM_STEPS);
        float stepJitter = rndf(seed);

        for (int s = 1; s <= NUM_STEPS; s++) {
            float tFraction = (float(s) - 0.5 + stepJitter * 0.5) / float(NUM_STEPS);
            float2 curUv = uv0 + uvDelta * tFraction;

            if (curUv.x < 0.005 || curUv.x > 0.995 || curUv.y < 0.005 || curUv.y > 0.995) break;

            int2 sPix = int2(curUv * float2(depthW, depthH));
            float sDepth = gDepth[sPix];
            if (sDepth <= 1.0e-5) continue; // Missed to sky

            // Reconstruct hit point in camera-relative space
            float3 actualP = ssgiUnprojectCamRel(curUv, sDepth, pc);
            float3 expectedP = lerp(p0, p1, tFraction);

            // True physical distance comparison along camera line-of-sight
            float distDiff = length(expectedP) - length(actualP);

            if (distDiff > 0.02 && distDiff < THICKNESS_TOLERANCE) {
                float4 hitAlbedoEmiss = gAlbedo[sPix];
                float4 hitNormal = gNormal[sPix];
                float3 hitN = hitNormal.xyz;

                float NdotL = max(0.0, dot(normal, worldSampleDir));
                float hitNdotL = max(0.0, dot(hitN, -worldSampleDir));
                float geometricTerm = NdotL * hitNdotL;

                if (geometricTerm > 0.01) {
                    float3 hitColor = hitAlbedoEmiss.rgb;
                    float hitEmission = hitAlbedoEmiss.w;

                    // Smooth screen-edge falloff to prevent popping at screen boundaries
                    float2 edgeFactor = smoothstep(float2(0.0), float2(0.06), curUv) * smoothstep(float2(1.0), float2(0.94), curUv);
                    float edgeWeight = edgeFactor.x * edgeFactor.y;

                    // Physical inverse-distance attenuation
                    float hitDist = length(actualP - P);
                    float distAtten = 1.0 / max(1.0 + hitDist * 0.35, 1.0);

                    // Multi-bounce incoming radiance: albedo reflection + daylight-compensated emissive boost
                    SkyState sState = skyState(pc);
                    float dayFactor = clamp(sState.sunDir.y * 5.0, 0.0, 1.0);
                    float3 incomingRadiance = hitColor * (1.5 + hitEmission * 25.0 * (1.0 + dayFactor * 20.0));
                    accumulatedRadiance += incomingRadiance * (geometricTerm * edgeWeight * distAtten);
                    totalWeight += edgeWeight;
                    break;
                }
            }
        }
    }

    if (totalWeight > 0.01) {
        float3 ssgiResult = (accumulatedRadiance / float(NUM_RAYS)) * 2.2;
        return bt709ToAcesCg(ssgiResult * albedo);
    }
    return float3(0.0);
}
