// Any-hit alpha/tint handling. Radiance rays only invoke this for true alpha cutout. Shadow rays invoke it
// for cutout, translucent, and water buckets so those materials can pass/tint sunlight without closest-hit.
//  * terrain (per-section): InstanceID() indexes the section table → uv buffers, interpolate the atlas
//    UV, discard below the cutoff (leaves/grass/glass see-through).
//  * entity (ENTITY_BIT): InstanceID() (low bits) indexes the entity geometry table → interpolate the
//    entity UV, sample the per-prim bindless entity texture, discard transparent texels (so entity
//    cutout — hat/jacket overlays, eyes, capes, … — is see-through). Accepted hits fall through to the
//    closest-hit. Opaque entity geometry bypasses this shader; every alpha/transmissive material shares
//    one non-opaque geometry and routes here through its SBT record.
//
// Radiance and shadow rays share the exact Payload ABI, as Vulkan requires for every stage reachable by
// a trace. Shadow traversal uses albedo.rgb as accumulated transmittance and hitT as the nearest-water
// crossing; radiance cutout paths do not touch either field.
import world_common;
import math;
import bindings;
import medium;

static const float ALPHA_CUTOFF = 0.5;        // terrain (matches the cutout block models)
static const float ENTITY_ALPHA_CUTOFF = 0.1; // entities: only discard near-fully-transparent texels
// Faint baseline extinction added to every translucent hit regardless of its color, so perfectly clear
// glass/ice still dims a shadow ray a little instead of being fully invisible to it (real glass isn't a
// perfect transmitter either). Additive with the color-derived extinction below, not a floor/clamp — a
// tinted pane still absorbs its own color on top of this.
static const float TRANSLUCENT_NEUTRAL_EXTINCTION = 0.15;
static const float WATER_SHADOW_TINT = 0.5;

// Progressive 8x8 blue-noise-style alpha threshold pattern, with a golden-ratio temporal rotation. This keeps
// translucent entity hits stochastic, but trades per-pixel white noise for a stable spatial distribution
// that temporal upscaling can integrate with less sparkle.
static const float ALPHA_DITHER_8X8[64] = {
    0.281250, 0.968750, 0.375000, 0.859375, 0.250000, 0.937500, 0.406250, 0.812500,
    0.593750, 0.187500, 0.734375, 0.046875, 0.578125, 0.218750, 0.703125, 0.015625,
    0.453125, 0.765625, 0.328125, 0.921875, 0.484375, 0.796875, 0.343750, 0.890625,
    0.640625, 0.093750, 0.546875, 0.156250, 0.671875, 0.078125, 0.515625, 0.125000,
    0.265625, 0.953125, 0.421875, 0.828125, 0.296875, 0.984375, 0.390625, 0.843750,
    0.562500, 0.234375, 0.687500, 0.000000, 0.609375, 0.203125, 0.718750, 0.031250,
    0.468750, 0.781250, 0.359375, 0.875000, 0.437500, 0.750000, 0.312500, 0.906250,
    0.656250, 0.062500, 0.500000, 0.140625, 0.625000, 0.109375, 0.531250, 0.171875
};

float alphaDitherThreshold(uint salt) {
    uint2 p = (DispatchRaysIndex().xy + uint2(salt * 3u, salt * 5u)) & uint2(7u, 7u);
    float base = ALPHA_DITHER_8X8[int(p.y * 8u + p.x)];
    return frac(base + float((pc.frameIndex + salt) & 255u) * 0.61803398875);
}

[shader("anyhit")]
void main(inout Payload payload, in BuiltInTriangleIntersectionAttributes attr) {
    uint pid = PrimitiveIndex();
    float2 attribs = attr.barycentrics;
    float3 bary = float3(1.0 - attribs.x - attribs.y, attribs.x, attribs.y);

    uint instanceKind = InstanceID() & (ENTITY_BIT | PARTICLE_BIT);
    if (instanceKind != 0u) {
        EntityGeom g = ConstPtr<EntityGeom>(pc.entityTableAddr)[InstanceID() & IDX_MASK];
        pid += g.triBase[GeometryIndex()];
        ConstPtr<uint> indices = ConstPtr<uint>(g.idxAddr);
        ConstPtr<float2> uvs = ConstPtr<float2>(g.uvAddr);
        uint i0 = indices[3u * pid + 0u];
        uint i1 = indices[3u * pid + 1u];
        uint i2 = indices[3u * pid + 2u];
        float2 uv = bary.x * uvs[i0] + bary.y * uvs[i1] + bary.z * uvs[i2];
        Prim epr = ConstPtr<Prim>(g.primAddr)[pid];
        int texSlot = int(epr.tint.w + 0.5);
        float4 texel = entityAlbedoTex[NonUniformResourceIndex(texSlot)].SampleLevel(uv, 0.0);
        bool stochasticAlpha = false;
        MaterialHeader materialHeader = (MaterialHeader)0;
        if (instanceKind == ENTITY_BIT) {
            materialHeader = ConstPtr<MaterialHeader>(pc.materialTableAddr)[epr.materialId];
            stochasticAlpha = (materialHeader.features & MATERIAL_FEATURE_STOCHASTIC_ALPHA) != 0u;
        }
        bool shadowRay = (RayFlags() & RAY_FLAG_SKIP_CLOSEST_HIT_SHADER) != 0u;
        if (instanceKind == PARTICLE_BIT && shadowRay) {
            IgnoreHit();
            return;
        }

        if (stochasticAlpha) {
            uint salt = pid * 1664525u
                    ^ (InstanceID() & IDX_MASK) * 1013904223u
                    ^ asuint(RayTCurrent());
            if (alphaDitherThreshold(salt) >= clamp(texel.a, 0.0, 1.0)) {
                IgnoreHit();
            }
        } else {
            float cut = (instanceKind == PARTICLE_BIT) ? 0.30 : ENTITY_ALPHA_CUTOFF;
            if (texel.a < cut) {
                IgnoreHit();
            }
        }

        // Radiance rays accept the surface and continue to closest-hit. Shadow rays use the same material
        // model here so entity dielectrics transmit instead of becoming opaque shadow blockers.
        if (instanceKind == ENTITY_BIT && shadowRay && materialHeader.model == MATERIAL_DIELECTRIC) {
            float3 tint709 = lerp(float3(1.0),
                    srgbToLinear(texel.rgb) * srgbToLinear(epr.tint.rgb), texel.a);
            float3 tint = bt709ToAcesCg(tint709);
            packAlbedo(payload, unpackAlbedo(payload) * tint * clamp(materialHeader.params.w, 0.0, 1.0));
            payload.hitT = payload.hitT < 0.0 ? RayTCurrent() : min(payload.hitT, RayTCurrent());
            IgnoreHit();
        }
        if (instanceKind == ENTITY_BIT && shadowRay && materialHeader.model == MATERIAL_WATER) {
            float3 tint = bt709ToAcesCg(
                    srgbToLinear(texel.rgb) * srgbToLinear(epr.tint.rgb));
            packAlbedo(payload, unpackAlbedo(payload)
                    * lerp(float3(1.0, 1.0, 1.0), tint, WATER_SHADOW_TINT)
                    * clamp(materialHeader.params.w, 0.0, 1.0));
            payload.hitT = payload.hitT < 0.0 ? RayTCurrent() : min(payload.hitT, RayTCurrent());
            IgnoreHit();
        }
        return;
    }

    Section sec = ConstPtr<Section>(pc.tableAddr)[InstanceID()];
    uint bucket = GeometryIndex();
    uint tri = pid + sec.triBase[bucket];

    // Water radiance rays use a closest-hit-only SBT record. Shadow rays run this record: evaluate physical
    // Beer-Lambert extinction along the water column, then keep walking so submerged terrain is lit by colored transmission.
    if (bucket == BUCKET_WATER) {
        TerrainPrim pr = ConstPtr<TerrainPrim>(sec.primAddr)[tri];
        float3 tint = bt709ToAcesCg(srgbToLinear(pr.tint.rgb));
        // Record the NEAREST water crossing (any-hit order is arbitrary) in the shadow payload's hitT
        // lane. For an underwater shading point this is the exit point of its sun shadow ray, where
        // world.rgen evaluates the wave-refraction caustic. visibility() seeds the -1 sentinel.
        payload.hitT = payload.hitT < 0.0 ? RayTCurrent() : min(payload.hitT, RayTCurrent());

        float waterDist = clamp(RayTCurrent(), 0.05, 2.5);
        ConstPtr<WorldPush> pcRef = ConstPtr<WorldPush>(pc.worldPushAddr);
        float rawW = pcRef[0].waterAnchor.w;
        float clarity = (rawW >= 10.0) ? (rawW - floor(rawW / 10.0) * 10.0) : rawW;
        clarity = clamp(clarity, 0.05, 1.0);
        float3 waterTrans = exp(-waterExtinction(tint, clarity) * waterDist);
        packAlbedo(payload, unpackAlbedo(payload) * waterTrans);
        IgnoreHit();
        return;
    }

    // Translucent radiance rays use a closest-hit-only SBT record; shadow rays tint and pass through here.
    if (bucket == BUCKET_TRANSLUCENT) {
        payload.hitT = payload.hitT < 0.0 ? RayTCurrent() : min(payload.hitT, RayTCurrent());
        TerrainPrim pr = ConstPtr<TerrainPrim>(sec.primAddr)[tri];
        MaterialHeader materialHeader = ConstPtr<MaterialHeader>(pc.materialTableAddr)[pr.materialId];
        bool isIce = ((materialHeader.features & MATERIAL_FEATURE_ICE) != 0u)
                || (materialHeader.params.z > 1.28 && materialHeader.params.z < 1.325);
        float3 transmission;
        if (isIce) {
            // Physical glacial ice: clear high transmission with subtle azure tint
            transmission = float3(0.96, 0.98, 1.0);
        } else {
            float3 avgColor = max(bt709ToAcesCg(
                    materialHeader.average.rgb * srgbToLinear(pr.tint.rgb)), float3(1.0e-3));
            float maxCh = max(avgColor.r, max(avgColor.g, avgColor.b));
            float minCh = min(avgColor.r, min(avgColor.g, avgColor.b));
            bool isStained = (maxCh - minCh) > 0.03;
            if (isStained) {
                // Highly vivid, intense stained glass transmission: dominant hue transmits up to 98%
                float3 normColor = avgColor / max(maxCh, 1.0e-3);
                transmission = pow(normColor, float3(1.3)) * 0.98 + float3(0.02);
            } else {
                transmission = float3(0.96, 0.98, 1.0);
            }
        }
        packAlbedo(payload, clamp(unpackAlbedo(payload) * transmission, float3(0.02), float3(1.0)));
        IgnoreHit();
        return;
    }

    // Cutout geometry (short_grass, tall_grass, leaves, flowers, etc.): alpha from the atlas.
    // PrimitiveIndex() restarts at 0 per geometry, so re-add this bucket's triangle base to index
    // the section's packed corner-UV array (3 UVs per triangle).
    TerrainPrim pr = ConstPtr<TerrainPrim>(sec.primAddr)[tri];
    if (pr.tint.r > 0.55 && pr.tint.b > 0.80 && pr.tint.g < 0.18) {
        // End Portal & End Gateway Proxy geometry: always accept hit (cosmic shader in closest-hit)
        return;
    }

    MaterialHeader materialHeader = ConstPtr<MaterialHeader>(pc.materialTableAddr)[pr.materialId];
    bool isShadowRay = (RayFlags() & RAY_FLAG_SKIP_CLOSEST_HIT_SHADER) != 0u;

    // Light-emitting cutout geometry (torches, sticks, lanterns, campfires, candles, etc.)
    // must NEVER occlude shadow rays from themselves or other lights
    if (isShadowRay) {
        bool isEmitter = (pr.flags & TERRAIN_PRIM_IN_LIGHT_BUFFER) != 0u
                || ((materialHeader.features >> 8u) & 0xFFFFu) > 0u
                || (materialHeader.features & MATERIAL_FEATURE_HEURISTIC_EMISSION) != 0u;
        if (isEmitter) {
            IgnoreHit();
            return;
        }
    }

    ConstPtr<float2> uvs = ConstPtr<float2>(sec.uvAddr);
    float2 uv = bary.x * uvs[3u * tri + 0u] + bary.y * uvs[3u * tri + 1u] + bary.z * uvs[3u * tri + 2u];

    float2 testUv = uv;
    if (!isShadowRay) {
        if ((materialHeader.features & (MATERIAL_FEATURE_WAVING_PLANT | MATERIAL_FEATURE_WAVING_LEAF | MATERIAL_FEATURE_WAVING_VINE)) != 0u
            && materialHeader.albedoUv.z > 0.0 && materialHeader.albedoUv.w > 0.0) {
            ConstPtr<WorldPush> pcRef = ConstPtr<WorldPush>(pc.worldPushAddr);
            float3 hitPos = WorldRayOrigin() + WorldRayDirection() * RayTCurrent();
            float3 worldPos = hitPos + float3(pcRef[0].cloudAnchor.x, pcRef[0].cloudAnchor.z, pcRef[0].cloudAnchor.y);
            float2 localUv = (uv - materialHeader.albedoUv.xy) * materialHeader.albedoUv.zw;

            FoliageWindResult wind = evaluateFoliageWind(worldPos, localUv, materialHeader.features, bucket, true, pcRef);
            if (wind.outOfBounds) {
                IgnoreHit();
                return;
            }

            float2 swayedLocalUv = clamp(localUv + wind.offsetUv, float2(0.0, 0.0), float2(1.0, 1.0));
            testUv = materialHeader.albedoUv.xy + swayedLocalUv / materialHeader.albedoUv.zw;
        }
    }

    if (blockAlbedoAtlas.SampleLevel(testUv, 0.0).a < ALPHA_CUTOFF) {
        IgnoreHit();
    }
}
