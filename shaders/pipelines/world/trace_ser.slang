// EXT Shader Execution Reordering radiance dispatch. Kept in a separate module so the ordinary
// indirect shader never imports hit-object operations or their SPIR-V capability.

import world_common;
import world_core;
import bindings;
import trace;

// Trace into a hit object, reorder threads by hit coherence, THEN invoke the hit/miss shader. This is
// where the divergent Section/Prim shading work (world.rchit/world.rahit) actually happens, so
// reordering before it is what pays for the reorder's own cost.
//
// The payload is built TWICE from the trace state rather than carried across ReorderThread. Traversal
// runs only world.rahit, which never writes a RADIANCE payload: its terrain tint paths live in the
// translucent/water buckets, which carry no any-hit record for radiance rays, and its entity paths are
// gated on RAY_FLAG_SKIP_CLOSEST_HIT_SHADER. So whatever TraceRay leaves in the payload holds no
// information. Reading it back and carrying it over would pin all ten members — 72 bytes — in registers
// across the one point where SER must spill every live value. Rebuilding costs a few constant moves and
// leaves only these two words spanning the reorder.
public void traceRadianceReordered(uint cullMask, float3 ro, float tmin, float3 rd, float tmax,
                            bool showCelestial, float rayConeWidth, float rayConeSpread,
                            uint pathPhaseHint, float roughness = 0.0) {
    uint flags = (showCelestial ? PAYLOAD_SHOW_CELESTIAL : 0u)
               | (cullMask == CULL_PRIMARY ? PAYLOAD_PRIMARY_RAY : 0u);
    uint rayCone = packHalf2(float2(rayConeWidth, rayConeSpread));
    Payload tracePayload = makeRadiancePayload(flags, rayCone);
    tracePayload.roughMetal = f32tof16(roughness);
    HitObject hObj = HitObject::TraceRay(topLevelAS, RAY_FLAG_NONE, cullMask,
            SBT_RADIANCE, SBT_STRIDE_BUCKET, MISS_RADIANCE,
            makeRay(ro, tmin, rd, tmax), tracePayload);
    // Optimized Blackwell / Ada SER packing: 2 bits material bucket, 3 bits ray direction octant,
    // 3 bits roughness bucket, and 2 bits path phase hint for maximal warp convergence.
    uint materialHint = hObj.GetShaderTableIndex() & (TERRAIN_BUCKETS - 1u);
    uint roughBucket = uint(clamp(roughness * 7.99, 0.0, 7.0));
    uint dirOctant = (rd.x > 0.0 ? 1u : 0u) | (rd.y > 0.0 ? 2u : 0u) | (rd.z > 0.0 ? 4u : 0u);
    uint coherenceHint = (pathPhaseHint << 8u) | (roughBucket << 5u) | (dirOctant << 2u) | materialHint;
    ReorderThread(hObj, coherenceHint, 10u);
    payload = makeRadiancePayload(flags, rayCone);
    payload.roughMetal = f32tof16(roughness);
    HitObject::Invoke(topLevelAS, hObj, payload);
}
