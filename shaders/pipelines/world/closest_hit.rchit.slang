// Closest-hit shader. Geometry is per-section: InstanceID() indexes a section table (BDA array reached
// from the push constant) holding this section's {prim, uv} buffer addresses. Per-primitive
// {normal, tint} plus barycentric atlas UVs produce the payload guides; lighting is deferred to raygen.
//
// tableAddr/entityTableAddr are read from the inline push-constant lanes (pc), not through the
// WorldPush BDA struct: they're read on every single hit (the hottest chain in the frame), and going
// through worldPushAddr first would cost an extra global-memory load just to find the address of the
// load we actually want. The cold WorldPush struct is dereferenced only for the breaking overlay.
import world_common;
import math;
import bindings;
import water;

static const float CHIT_PI = 3.14159265;


void payloadSetPacked(inout Payload payload, uint material, float roughness, float metalness,
        float emission, float sss, float ior, float transmission, uint emissionSource) {
    payload.flags = material | (emissionSource << PAYLOAD_EMISSION_SOURCE_SHIFT) | (payload.flags & PAYLOAD_ICE);
    payload.roughMetal = packHalf2(float2(roughness, metalness));
    payload.emissionSss = packHalf2(float2(emission, sss));
    payload.iorTransmission = packHalf2(float2(ior, transmission));
}

// Which side of a dielectric face this hit is on, shared by every hit path. Comes from the face
// orientation, so it is re-derived at each crossing instead of toggled (see PAYLOAD_DIELECTRIC_ENTERING).
void payloadSetDielectric(inout Payload payload, uint material, bool entering) {
    if (material != MATERIAL_WATER && material != MATERIAL_DIELECTRIC) return;
    if (entering) payload.flags |= PAYLOAD_DIELECTRIC_ENTERING;
}

uint materialEmissionSource(MaterialHeader header, float emission) {
    if (emission <= 0.0) return EMISSION_SOURCE_NONE;
    if ((header.features & MATERIAL_FEATURE_SPEC) != 0u) return EMISSION_SOURCE_LAB_PBR;
    if ((header.features & MATERIAL_FEATURE_HEURISTIC_EMISSION) != 0u) return EMISSION_SOURCE_HEURISTIC;
    return EMISSION_SOURCE_UNIFORM;
}

// Strength of the LabPBR _n ambient-occlusion (blue) applied to albedo. Kept mild because the path
// tracer already computes its own AO from sky-visibility rays (avoid double-darkening).
static const float NORMAL_AO_STRENGTH = 0.5;

static const float RAY_CONE_MIN_WIDTH = 1.0e-5;
static const float RAY_CONE_MIN_TEXEL_FOOTPRINT = 1.0e-4;
static const float RAY_CONE_MAX_LOD = 12.0;

float2 texSizePx(Sampler2D t) {
    uint w, h;
    t.GetDimensions(w, h);
    return float2(w, h);
}

float rayConeHitWidth(uint rayCone) {
    float2 cone = unpackHalf2(rayCone);
    return max(cone.x + cone.y * max(RayTCurrent(), 0.0), RAY_CONE_MIN_WIDTH);
}

float edgeTexelsPerWorld(float3 p0, float3 p1, float2 uv0, float2 uv1, float2 textureSizePx) {
    float worldLen = length(p1 - p0);
    if (worldLen <= 1.0e-7) {
        return 0.0;
    }
    return length((uv1 - uv0) * textureSizePx) / worldLen;
}

float rayConeTextureLod(uint rayCone, float2 textureSizePx, float3 p0, float3 p1, float3 p2, float2 uv0, float2 uv1, float2 uv2, float3 normal) {
    float texelsPerWorld = max(edgeTexelsPerWorld(p0, p1, uv0, uv1, textureSizePx),
            max(edgeTexelsPerWorld(p1, p2, uv1, uv2, textureSizePx),
                edgeTexelsPerWorld(p2, p0, uv2, uv0, textureSizePx)));
    float cosTheta = max(abs(dot(WorldRayDirection(), normal)), 0.15);
    float footprint = max((rayConeHitWidth(rayCone) / sqrt(cosTheta)) * texelsPerWorld, RAY_CONE_MIN_TEXEL_FOOTPRINT);
    return clamp(log2(footprint), 0.0, RAY_CONE_MAX_LOD);
}

float rayConeUnitUvLod(uint rayCone, float2 textureSizePx, float cosTheta = 1.0) {
    float footprint = max((rayConeHitWidth(rayCone) / sqrt(max(cosTheta, 0.15))) * max(textureSizePx.x, textureSizePx.y), RAY_CONE_MIN_TEXEL_FOOTPRINT);
    return clamp(log2(footprint), 0.0, RAY_CONE_MAX_LOD);
}

// LabPBR _n decode (shared): rotate the tangent-space normal into world space via a TBN built from the
// hit triangle's vertex positions (VK_KHR_ray_tracing_position_fetch) + UVs. `n` must already be
// oriented toward the viewer (`vdir`). Clamps the result above the horizon so grazing perturbations
// don't invert it through the surface (the black-spot fix). Returns AO (blue) via `ao`; falls back to
// `n` on a degenerate UV triangle. Instance transforms are translation-only, so object edges equal
// world edges.
// LabPBR _n decode: rotate the tangent-space normal into world space via TBN.
float3 perturbNormal(float3 n, float3 p0, float3 p1, float3 p2, float2 t0, float2 t1, float2 t2, float3 vdir, float4 ntex, float normalIntensity, out float ao) {
    ao = 1.0;
    if (normalIntensity <= 0.01) return n;
    float2 g1 = t1 - t0;
    float2 g2 = t2 - t0;
    float det = g1.x * g2.y - g1.y * g2.x;
    if (abs(det) <= 1.0e-12) {
        return n;
    }
    float r = 1.0 / det;
    float3 traw = ((p1 - p0) * g2.y - (p2 - p0) * g1.y) * r;
    float3 braw = ((p2 - p0) * g1.x - (p1 - p0) * g2.x) * r;
    float3 perpT = traw - n * dot(n, traw);
    float lenT = length(perpT);
    if (lenT <= 1.0e-6) return n;
    float3 T = perpT / lenT;
    float3 perpB = braw - n * dot(n, braw) - T * dot(T, braw);
    float lenB = length(perpB);
    if (lenB <= 1.0e-6) return n;
    float3 B = perpB / lenB;
    float2 nxy = (ntex.xy * 2.0 - 1.0) * normalIntensity; // R,G = tangent-space X,Y scaled by user intensity
    float lenSq = dot(nxy, nxy);
    if (lenSq >= 1.0) {
        nxy /= sqrt(lenSq) + 1.0e-5;
    }
    float nz = sqrt(max(0.0, 1.0 - dot(nxy, nxy)));      // reconstruct Z
    // LabPBR OpenGL standard: +X is along T (+U), +Y is along -B (UP in texture = -V), +Z is along N
    float3 nm = normalize(nxy.x * T - nxy.y * B + nz * n);
    float NoV = dot(nm, vdir);
    if (NoV < 0.02) {
        nm = normalize(nm + vdir * (0.02 - NoV));        // keep above the horizon (no flip)
    }
    ao = lerp(1.0, ntex.b, NORMAL_AO_STRENGTH);
    return nm;
}

struct Surface {
    float3 normal;
    float3 f0;
    float roughness;
    float metalness;
    float emission;
    float sss;
    float ao;
};

// Canonical material pages use a compact page index shared by their three dedicated arrays.
float4 samplePageSurface0(uint page, float2 uv, float lod) {
    return materialSurface0Tex[NonUniformResourceIndex(page)].SampleLevel(uv, lod);
}
float4 samplePageSurface1(uint page, float2 uv, float lod) {
    return materialSurface1Tex[NonUniformResourceIndex(page)].SampleLevel(uv, lod);
}
float4 samplePageNormalAo(uint page, float2 uv, float lod) {
    return materialNormalAoTex[NonUniformResourceIndex(page)].SampleLevel(uv, lod);
}

// Parallax Occlusion Mapping (POM)
float2 applyParallaxOcclusionMapping(uint page, float2 localUv, float2 materialUvOffset, float2 materialUvScale,
                                     float3 p0, float3 p1, float3 p2, float2 uv0, float2 uv1, float2 uv2,
                                     float3 n, float3 vdir, float pomDepth, float lod) {
    if (pomDepth <= 0.001) return localUv;

    // Gate POM to nearby primary camera rays: beyond 7m or at oblique mip LODs, POM causes severe texture cache stalls
    if (RayTCurrent() > 7.0 || lod > 0.7) return localUv;

    float2 g1 = uv1 - uv0;
    float2 g2 = uv2 - uv0;
    float det = g1.x * g2.y - g1.y * g2.x;
    if (abs(det) <= 1.0e-12) return localUv;

    float r = 1.0 / det;
    float3 traw = ((p1 - p0) * g2.y - (p2 - p0) * g1.y) * r;
    float3 braw = ((p2 - p0) * g1.x - (p1 - p0) * g2.x) * r;
    float3 perpT = traw - n * dot(n, traw);
    float lenT = length(perpT);
    if (lenT <= 1.0e-6) return localUv;
    float3 T = perpT / lenT;
    float3 perpB = braw - n * dot(n, braw) - T * dot(T, braw);
    float lenB = length(perpB);
    if (lenB <= 1.0e-6) return localUv;
    float3 B = perpB / lenB;

    float3 vTan = float3(dot(vdir, T), -dot(vdir, B), dot(vdir, n));
    if (vTan.z <= 0.01) return localUv;

    const float minLayers = 2.0;
    const float maxLayers = 6.0;
    float numLayers = lerp(maxLayers, minLayers, clamp(vTan.z, 0.0, 1.0));
    float layerDepth = 1.0 / numLayers;
    float currentLayerDepth = 0.0;

    // Physical calibrated POM displacement scale (0.05 = ~0.8cm realistic block surface relief)
    float2 deltaUv = (float2(-vTan.x, vTan.y) / max(vTan.z, 0.08)) * ((pomDepth * 0.06) / numLayers);

    float2 currentUv = localUv;
    float2 pageUv = materialUvOffset + currentUv * materialUvScale;
    // LabPBR: 1.0 is peak (depth 0.0), 0.0 is valley (depth 1.0)
    float currentDepth = 1.0 - samplePageNormalAo(page, pageUv, lod).a;

    float2 prevUv = currentUv;
    float prevLayerDepth = 0.0;
    float prevDepth = currentDepth;

    for (int i = 0; i < 6; i++) {
        if (float(i) >= numLayers || currentLayerDepth >= currentDepth) break;

        prevUv = currentUv;
        prevLayerDepth = currentLayerDepth;
        prevDepth = currentDepth;

        currentUv += deltaUv;
        currentLayerDepth += layerDepth;

        pageUv = materialUvOffset + clamp(currentUv, float2(0.0), float2(1.0)) * materialUvScale;
        currentDepth = 1.0 - samplePageNormalAo(page, pageUv, lod).a;
    }

    float dAfter = currentLayerDepth - currentDepth;
    float dBefore = prevDepth - prevLayerDepth;
    float weight = clamp(dAfter / (dAfter + dBefore + 1.0e-5), 0.0, 1.0);

    return clamp(lerp(currentUv, prevUv, weight), float2(0.0), float2(1.0));
}

// The sole terrain/entity material evaluation path. LabPBR categorical bytes have already been
// decoded on the CPU; every sample below is a continuously filterable physical channel with semantic mips.
Surface evaluateMaterial(MaterialHeader header, float2 atlasUv, float lod, float3 albedo,
        float3 geometricNormal, float3 p0, float3 p1, float3 p2,
        float2 uv0, float2 uv1, float2 uv2, float3 vdir,
        float fallbackRoughness, float fallbackMetalness, float fallbackEmission, bool allowSss,
        bool isPrimaryRay,
        out float2 outParallaxAtlasUv) {
    Surface surface;
    surface.normal = geometricNormal;
    surface.roughness = fallbackRoughness;
    surface.metalness = fallbackMetalness;
    surface.f0 = lerp(float3(0.04, 0.04, 0.04), albedo, fallbackMetalness);
    surface.emission = fallbackEmission;
    surface.sss = 0.0;
    surface.ao = 1.0;
    outParallaxAtlasUv = atlasUv;

    ConstPtr<WorldPush> pcRef = ConstPtr<WorldPush>(pc.worldPushAddr);
    uint pbrMode = uint(pcRef[0].pbrParams.x);
    float pbrRoughnessScale = pcRef[0].pbrParams.y;
    float pbrSpecularStrength = pcRef[0].pbrParams.z;
    float pbrMetallicBoost = pcRef[0].pbrParams.w;
    float normalIntensity = pcRef[0].pbrTuning.x;
    float pomDepth = pcRef[0].pbrTuning.y;
    float emissionMult = pcRef[0].pbrTuning.z;
    bool pbrSss = pcRef[0].pbrTuning.w > 0.5;

    // Disabled PBR Mode: clean standard flat diffuse
    if (pbrMode == 2u) {
        surface.roughness = fallbackRoughness;
        surface.metalness = fallbackMetalness;
        surface.f0 = lerp(float3(0.04, 0.04, 0.04), albedo, fallbackMetalness);
        float rawStrength = float((header.features >> MATERIAL_EMISSION_STRENGTH_SHIFT)
                & MATERIAL_EMISSION_STRENGTH_MASK)
                * (MATERIAL_MAX_EMISSION_STRENGTH / float(MATERIAL_EMISSION_STRENGTH_MASK));
        float emissiveMask = 1.0;
        if ((header.features & (MATERIAL_FEATURE_SPEC | MATERIAL_FEATURE_HEURISTIC_EMISSION)) != 0u) {
            float2 localUv = clamp((atlasUv - header.albedoUv.xy) * header.albedoUv.zw,
                    float2(0.0, 0.0), float2(1.0, 1.0));
            float2 pageUv = header.materialUv.xy + localUv * header.materialUv.zw;
            float maxMaterialLod = float((header.features >> MATERIAL_MAX_LOD_SHIFT) & MATERIAL_MAX_LOD_MASK);
            float4 surface0 = samplePageSurface0(header.texturePage, pageUv, min(lod, maxMaterialLod));
            emissiveMask = surface0.b;
        } else if (rawStrength <= 0.0) {
            emissiveMask = 0.0;
        }
        surface.emission = emissiveMask * (fallbackEmission > 0.0 ? fallbackEmission : 1.0) * rawStrength * emissionMult;
        surface.sss = 0.0;
        surface.ao = 1.0;
        return surface;
    }

    float2 localUv = clamp((atlasUv - header.albedoUv.xy) * header.albedoUv.zw,
            float2(0.0, 0.0), float2(1.0, 1.0));
    float maxMaterialLod = float((header.features >> MATERIAL_MAX_LOD_SHIFT) & MATERIAL_MAX_LOD_MASK);
    float materialLod = min(lod, maxMaterialLod);
    uint page = header.texturePage;

    if (pomDepth > 0.001 && isPrimaryRay && (header.features & MATERIAL_FEATURE_NORMAL) != 0u) {
        localUv = applyParallaxOcclusionMapping(page, localUv, header.materialUv.xy, header.materialUv.zw,
                p0, p1, p2, uv0, uv1, uv2, geometricNormal, vdir, pomDepth, materialLod);
        if (header.albedoUv.z > 0.0 && header.albedoUv.w > 0.0) {
            outParallaxAtlasUv = header.albedoUv.xy + localUv / header.albedoUv.zw;
        }
    }

    float2 pageUv = header.materialUv.xy + localUv * header.materialUv.zw;
    if ((header.features & (MATERIAL_FEATURE_SPEC | MATERIAL_FEATURE_HEURISTIC_EMISSION)) != 0u) {
        float4 surface0 = samplePageSurface0(page, pageUv, materialLod);
        if ((header.features & MATERIAL_FEATURE_SPEC) != 0u) {
            float4 surface1 = samplePageSurface1(page, pageUv, materialLod); // LabPBR F0
            surface.roughness = clamp(surface0.r * pbrRoughnessScale, 0.02, 1.0);
            surface.metalness = clamp(surface0.g * pbrMetallicBoost, 0.0, 1.0);
            surface.emission = surface0.b;
            surface.sss = (allowSss && pbrSss) ? surface0.a : 0.0;
            // LabPBR F0 scaled by user specular strength and metallic boost
            float3 rawF0 = clamp(surface1.rgb, float3(0.0), float3(1.0));
            surface.f0 = lerp(rawF0 * pbrSpecularStrength, albedo * pbrMetallicBoost, surface.metalness);
        } else {
            surface.emission = surface0.b * (fallbackEmission > 0.0 ? fallbackEmission : 1.0);
            surface.roughness = clamp(surface.roughness * pbrRoughnessScale, 0.04, 1.0);
            surface.f0 = lerp(float3(0.04 * pbrSpecularStrength), albedo * pbrMetallicBoost, surface.metalness);
        }
    } else {
        // Fallback / Integrated material
        surface.roughness = clamp(surface.roughness * pbrRoughnessScale, 0.04, 1.0);
        surface.metalness = clamp(surface.metalness * pbrMetallicBoost, 0.0, 1.0);
        surface.f0 = lerp(float3(0.04 * pbrSpecularStrength), albedo * pbrMetallicBoost, surface.metalness);
    }

    float strength = float((header.features >> MATERIAL_EMISSION_STRENGTH_SHIFT)
            & MATERIAL_EMISSION_STRENGTH_MASK)
            * (MATERIAL_MAX_EMISSION_STRENGTH / float(MATERIAL_EMISSION_STRENGTH_MASK));
    if (strength <= 0.0 && surface.emission > 0.0) {
        strength = 2000.0;
    }
    surface.emission = surface.emission * strength * emissionMult;

    if ((header.features & MATERIAL_FEATURE_NORMAL) != 0u) {
        float4 normalAo = samplePageNormalAo(page, pageUv, materialLod);
        surface.normal = perturbNormal(geometricNormal, p0, p1, p2, uv0, uv1, uv2,
                vdir, normalAo, normalIntensity, surface.ao);
    }
    return surface;
}

// Block-breaking overlay: shared by opaque terrain AND stained-glass/ice. Reconstructs the hit position
// in the same rebased space the breaking list was pushed in, nudges it into the solid block along
// -normal to get the block's integer coordinate, then decal-projects the local [0,1] position onto
// whichever axis pair the normal is most aligned with (same idea as vanilla's
// SheetedDecalTextureGenerator) and multiply-blends the matching destroy-stage crack texture in,
// mirroring vanilla's crumbling blend (DST_COLOR*SRC_COLOR, doubled).
float3 applyBreaking(float3 albedo709, uint rayCone, float3 rayOrigin, float3 rayDir, float hitT, float3 n) {
    ConstPtr<WorldPush> pcRef = ConstPtr<WorldPush>(pc.worldPushAddr);
    uint breakCount = pcRef[0].breakCount;
    if (breakCount == 0u) {
        return albedo709;
    }
    float3 hitPos = rayOrigin + rayDir * hitT;
    int3 blockPos = int3(floor(hitPos - n * 0.01));
    for (uint bi = 0u; bi < breakCount; ++bi) {
        int4 ps = pcRef[0].breaking[bi].posSlot;
        if (all(ps.xyz == blockPos)) {
            float3 local = hitPos - float3(blockPos);
            float3 an = abs(n);
            float2 decalUv = (an.x >= an.y && an.x >= an.z) ? local.zy
                           : (an.y >= an.z) ? local.xz
                           : local.xy;
            float decalLod = rayConeUnitUvLod(rayCone, texSizePx(entityAlbedoTex[NonUniformResourceIndex(ps.w)]), abs(dot(rayDir, n)));
            float3 crack709 = srgbToLinear(
                    entityAlbedoTex[NonUniformResourceIndex(ps.w)].SampleLevel(decalUv, decalLod).rgb);
            return clamp(crack709 * albedo709, 0.0, 1.0);
        }
    }
    return albedo709;
}

[shader("closesthit")]
void main(inout Payload payload, in BuiltInTriangleIntersectionAttributes attr) {
    float2 attribs = attr.barycentrics;
    uint rayCone = payload.rayCone;

    // Particle billboard: same geom-table/UV/bindless-atlas path as entities. Albedo is atlas texel *
    // per-particle colour; raygen treats material 2 as a primary-visible diffuse receiver with no
    // emission or specular response. Reached only by the primary ray (instance mask 0x02). Cutout: rahit.
    if ((InstanceID() & PARTICLE_BIT) != 0u) {
        uint idx = InstanceID() & IDX_MASK;
        EntityGeom g = ConstPtr<EntityGeom>(pc.entityTableAddr)[idx];
        uint pid = PrimitiveIndex() + g.triBase[GeometryIndex()];
        Prim pr = ConstPtr<Prim>(g.primAddr)[pid];
        ConstPtr<uint> ib = ConstPtr<uint>(g.idxAddr);
        ConstPtr<float2> uvb = ConstPtr<float2>(g.uvAddr);
        uint p0 = ib[3u * pid + 0u];
        uint p1 = ib[3u * pid + 1u];
        uint p2 = ib[3u * pid + 2u];
        float3 pbary = float3(1.0 - attribs.x - attribs.y, attribs.x, attribs.y);
        float2 puv = pbary.x * uvb[p0] + pbary.y * uvb[p1] + pbary.z * uvb[p2];
        int pslot = int(pr.tint.w + 0.5);
        float3x3 o2w = (float3x3)ObjectToWorld3x4();
        float3 pp0 = mul(o2w, HitTriangleVertexPosition(0));
        float3 pp1 = mul(o2w, HitTriangleVertexPosition(1));
        float3 pp2 = mul(o2w, HitTriangleVertexPosition(2));
        float3 pn = normalize(pr.normal.xyz);
        if (dot(pn, WorldRayDirection()) > 0.0) {
            pn = -pn;
        }
        float particleLod = rayConeTextureLod(rayCone, texSizePx(entityAlbedoTex[NonUniformResourceIndex(pslot)]),
                pp0, pp1, pp2, uvb[p0], uvb[p1], uvb[p2], pn);
        float3 particleAlbedo709 = srgbToLinear(
                entityAlbedoTex[NonUniformResourceIndex(pslot)].SampleLevel(puv, particleLod).rgb)
                * srgbToLinear(pr.tint.rgb);
        packAlbedo(payload, bt709ToAcesCg(particleAlbedo709));
        packNormal(payload, pn);
        payload.hitT = RayTCurrent();
        // Per-particle motion vector: interpolate the captured per-vertex displacement (uniform across
        // the billboard's verts) with the same indices/barycentrics as the UV. dispAddr == 0 falls back
        // to rigidDisp, which particles write as zero.
        if (g.dispAddr != 0) {
            ConstPtr<float4> pd = ConstPtr<float4>(g.dispAddr);
            payload.motionPrev = half3(pbary.x * pd[p0].xyz + pbary.y * pd[p1].xyz + pbary.z * pd[p2].xyz);
        } else {
            payload.motionPrev = half3(g.rigidDisp.xyz);
        }
        payload.f0 = half3(0.0h, 0.0h, 0.0h);
        payloadSetPacked(payload, MATERIAL_PARTICLE, 1.0, 0.0, 0.0, 0.0,
                1.0, 0.0, EMISSION_SOURCE_NONE);
        return;
    }
    // Dynamic entities: instances with this custom-index flag bit carry real captured ModelPart
    // geometry; the low bits index the entity geometry table, not the section table.
    if ((InstanceID() & ENTITY_BIT) != 0u) {
        uint eidx = InstanceID() & ~ENTITY_BIT;
        EntityGeom g = ConstPtr<EntityGeom>(pc.entityTableAddr)[eidx];
        uint pid = PrimitiveIndex() + g.triBase[GeometryIndex()];
        Prim pr = ConstPtr<Prim>(g.primAddr)[pid];
        // Rigid-reuse instances (still / spinning entities re-referencing a cached BLAS) carry a real
        // rotation in the instance transform; per-frame-built entities are identity. The cached prim
        // normal (and the TBN source positions below) are object-space — rotate them into world space.
        // Identity/translation instances make this a no-op.
        float3x3 entityO2w = (float3x3)ObjectToWorld3x4();
        // Orient the geometric normal toward the viewer first (so the _n TBN is built in the right
        // hemisphere — same fix as terrain).
        float3 vdir = -WorldRayDirection();
        float3 n = normalize(mul(entityO2w, pr.normal.xyz));
        bool entering = dot(WorldRayDirection(), n) < 0.0;
        if (dot(n, vdir) < 0.0) {
            n = -n;
        }
        // Interpolate the captured entity-texture UV (same scheme as terrain) and sample the bindless
        // per-type texture; tint.rgb is the model colour multiplier (white for most, tinted for sheep/…).
        ConstPtr<uint> eidxBuf = ConstPtr<uint>(g.idxAddr);
        ConstPtr<float2> euv = ConstPtr<float2>(g.uvAddr);
        uint e0 = eidxBuf[3u * pid + 0u];
        uint e1 = eidxBuf[3u * pid + 1u];
        uint e2 = eidxBuf[3u * pid + 2u];
        float3 ebary = float3(1.0 - attribs.x - attribs.y, attribs.x, attribs.y);
        float2 euvCoord = ebary.x * euv[e0] + ebary.y * euv[e1] + ebary.z * euv[e2];
        int texSlot = int(pr.tint.w + 0.5);
        float3 ep0 = mul(entityO2w, HitTriangleVertexPosition(0));
        float3 ep1 = mul(entityO2w, HitTriangleVertexPosition(1));
        float3 ep2 = mul(entityO2w, HitTriangleVertexPosition(2));
        float entityLod = rayConeTextureLod(rayCone, texSizePx(entityAlbedoTex[NonUniformResourceIndex(texSlot)]),
                ep0, ep1, ep2, euv[e0], euv[e1], euv[e2], n);
        float4 entityTexel = entityAlbedoTex[NonUniformResourceIndex(texSlot)].SampleLevel(euvCoord, entityLod);
        MaterialHeader header = ConstPtr<MaterialHeader>(pc.materialTableAddr)[pr.materialId];
        uint material = header.model;
        float3 baseAlbedo709 = srgbToLinear(entityTexel.rgb) * srgbToLinear(pr.tint.rgb);

        // End Portal / End Gateway BlockEntity: Multi-layer Parallax Starry Cosmic Void
        // Detects purple end_portal texture or end_sky submitted by TheEndPortalRenderer
        bool isEndPortalEntity = (entityTexel.b > 0.25 && entityTexel.r > 0.18 && entityTexel.g < 0.35 && (entityTexel.b + entityTexel.r) > entityTexel.g * 2.5);
        if (isEndPortalEntity) {
            float3 hitPos = WorldRayOrigin() + WorldRayDirection() * RayTCurrent();
            float3 viewDir = normalize(WorldRayDirection());
            ConstPtr<WorldPush> pcRef = ConstPtr<WorldPush>(pc.worldPushAddr);
            float pTime = pcRef[0].waterParams.w * 0.35;
            
            float3 portalColor = float3(0.003, 0.001, 0.008);
            for (int layer = 1; layer <= 6; layer++) {
                float depth = float(layer) * 0.22;
                float2 layerUv = (hitPos.xz + viewDir.xz * depth) * (0.28 + float(layer) * 0.08) + float2(sin(pTime + float(layer)), cos(pTime * 0.8 + float(layer))) * 0.05;
                
                float2 grid = floor(layerUv * 16.0);
                float2 f = frac(layerUv * 16.0) - 0.5;
                float starHash = frac(sin(dot(grid, float2(127.1, 311.7)) + float(layer) * 41.3) * 43758.5453);
                float starDist = length(f);
                float star = (starHash > 0.82) ? (exp(-starDist * starDist * 32.0) * (starHash - 0.82) * 8.0) : 0.0;
                
                float neb = sin(layerUv.x * 3.5 + pTime) * cos(layerUv.y * 3.5 - pTime * 0.7) * 0.5 + 0.5;
                float3 layerCol = lerp(float3(0.05, 0.92, 0.82), float3(0.92, 0.10, 0.88), frac(float(layer) * 0.38));
                portalColor += layerCol * (star * 18.0 + pow(neb, 2.5) * 0.45) * exp(-float(layer) * 0.25);
            }
            baseAlbedo709 = portalColor;
            material = MATERIAL_OPAQUE;
        }

        float3 opticalColor709 = (material == MATERIAL_DIELECTRIC && !isEndPortalEntity)
                ? lerp(float3(1.0), baseAlbedo709, entityTexel.a) : baseAlbedo709;
        float3 albedo = bt709ToAcesCg(opticalColor709);
        bool isPrimaryRay = (payload.flags & PAYLOAD_PRIMARY_RAY) != 0u;
        float2 entityParallaxUv = euvCoord;
        Surface surface = evaluateMaterial(header, euvCoord, entityLod, albedo, n,
                ep0, ep1, ep2, euv[e0], euv[e1], euv[e2], vdir,
                header.params.x, header.params.y, pr.normal.w, material == MATERIAL_OPAQUE,
                isPrimaryRay, entityParallaxUv);
        n = surface.normal;
        if (isEndPortalEntity) {
            surface.emission = 3.5;
            surface.roughness = 0.08;
        }

        packAlbedo(payload, albedo * surface.ao);
        packNormal(payload, n);
        payload.hitT = RayTCurrent();
        // Per-vertex motion vector: interpolate the captured per-vertex displacement with the same
        // indices/barycentrics used for the UV above. Rotation and skeletal/lid animation use a
        // per-vertex buffer; pure whole-object translation is packed into rigidDisp with no buffer.
        if (g.dispAddr != 0) {
            ConstPtr<float4> dd = ConstPtr<float4>(g.dispAddr);
            payload.motionPrev = half3(ebary.x * dd[e0].xyz + ebary.y * dd[e1].xyz + ebary.z * dd[e2].xyz);
        } else {
            payload.motionPrev = half3(g.rigidDisp.xyz);
        }
        payload.f0 = half3(surface.f0);
        float emission = isEndPortalEntity ? 3.5 : (material == MATERIAL_OPAQUE ? surface.emission : 0.0);
        float sss = isEndPortalEntity ? 0.0 : (material == MATERIAL_OPAQUE ? surface.sss : 0.0);
        payloadSetPacked(payload, material, surface.roughness, surface.metalness,
                emission, sss, header.params.z, header.params.w,
                isEndPortalEntity ? EMISSION_SOURCE_UNIFORM : materialEmissionSource(header, emission));
        payloadSetDielectric(payload, material, entering);
        return;
    }

    Section sec = ConstPtr<Section>(pc.tableAddr)[InstanceID()];
    // Any-hit/SBT opt: the section BLAS has one fixed geometry per material bucket (solid / cutout /
    // translucent / water). PrimitiveIndex() restarts at 0 per geometry, so re-add this geometry's
    // triangle base to land in the section's packed prim/uv arrays (concatenated in BUCKET order).
    // Water prims keep tint.w == 1, converted to the packed material enum below.
    uint pid = PrimitiveIndex() + sec.triBase[GeometryIndex()];
    TerrainPrim pr = ConstPtr<TerrainPrim>(sec.primAddr)[pid];
    MaterialHeader materialHeader = ConstPtr<MaterialHeader>(pc.materialTableAddr)[pr.materialId];
    float3 n = normalize(pr.normal.xyz);
    float3 tint = pr.tint.rgb;

    // Water prims are single-sided, wound outward from the fluid volume (RtFluidMesher), so the
    // UNFLIPPED geometric normal is a reliable "which side of the dielectric" signal: a ray travelling
    // against it is entering the volume, one travelling with it is exiting. Captured before the
    // toward-viewer flip below and carried in the payload so raygen derives the medium from hit
    // orientation instead of toggling parity per crossing, so one malformed face cannot desync the path.
    bool entering = dot(WorldRayDirection(), n) < 0.0;

    // Lever B: per-triangle corner UVs in primitive order. uvs[3*pid + k] is a contiguous,
    // directly-addressed load (no index buffer, no scattered vertex-UV gather), so it issues as soon as
    // pid is known and its latency overlaps the prim fetch instead of serialising behind an index load.
    // The index buffer remains BLAS-only; shading reads the expanded UV buffer directly.
    ConstPtr<float2> uvs = ConstPtr<float2>(sec.uvAddr);
    float2 uv0 = uvs[3u * pid + 0u];
    float2 uv1 = uvs[3u * pid + 1u];
    float2 uv2 = uvs[3u * pid + 2u];
    float3 bary = float3(1.0 - attribs.x - attribs.y, attribs.x, attribs.y);
    float2 uv = bary.x * uv0 + bary.y * uv1 + bary.z * uv2;
    float3 tp0 = HitTriangleVertexPosition(0);
    float3 tp1 = HitTriangleVertexPosition(1);
    float3 tp2 = HitTriangleVertexPosition(2);
    float blockLod = rayConeTextureLod(rayCone, texSizePx(blockAlbedoAtlas), tp0, tp1, tp2, uv0, uv1, uv2, n);

    // Orient the GEOMETRIC normal toward the viewer FIRST (double-sided geometry), so the normal-map TBN
    // is built in the correct hemisphere. Doing this before the map — rather than flipping the perturbed
    // normal afterward — is what avoids the grazing-angle black spots: a post-flip could invert a tipped
    // mapped normal through the surface and light the back face.
    float3 vdir = -WorldRayDirection(); // toward the viewer
    if (dot(n, vdir) < 0.0) {
        n = -n;
    }

    // normal.w packs the 0..1 block-light level plus a +2 offset flag for non-SOLID (cutout /
    // translucent) render layers, set at extraction so the hit can opt SOLID terrain out of SSS below.
    float ew = pr.normal.w;
    bool nonSolid = ew >= 1.5;
    float emission = nonSolid ? ew - 2.0 : ew; // heuristic emission source (block light level)

    // Stained glass / ice: a thin colored filter resolved in raygen
    // (material 3). albedo carries the transmission tint = texel rgb mixed toward white by (1 − opacity),
    // so a more opaque texel tints transmitted light more strongly.
    if (materialHeader.model == MATERIAL_DIELECTRIC) {
        bool isIce = ((materialHeader.features & MATERIAL_FEATURE_ICE) != 0u)
                || (materialHeader.params.z > 1.28 && materialHeader.params.z < 1.325);
        if (isIce) {
            payload.flags |= PAYLOAD_ICE;
        }
        float2 glassParallaxUv = uv;
        bool isPrimaryRay = (payload.flags & PAYLOAD_PRIMARY_RAY) != 0u;
        Surface glassSurface = evaluateMaterial(materialHeader, uv, blockLod, float3(1.0), n,
                tp0, tp1, tp2, uv0, uv1, uv2, vdir,
                materialHeader.params.x, materialHeader.params.y, emission, false,
                isPrimaryRay, glassParallaxUv);
        n = glassSurface.normal;
        float4 gtex = blockAlbedoAtlas.SampleLevel(glassParallaxUv, blockLod);
        float3 gtex709 = srgbToLinear(gtex.rgb);
        float3 tint709 = srgbToLinear(tint);
        float3 baseGlassTint = gtex709 * tint709;
        float maxCh = max(baseGlassTint.r, max(baseGlassTint.g, baseGlassTint.b));
        float minCh = min(baseGlassTint.r, min(baseGlassTint.g, baseGlassTint.b));
        bool isStained = (maxCh - minCh) > 0.04;
        // For ice: glacial azure tint; for stained glass: saturated optical tint; for clear glass: subtle neutral tint
        float3 opticalColor709 = isIce
                ? lerp(float3(0.82, 0.92, 0.98), baseGlassTint, clamp(gtex.a, 0.20, 0.80))
                : (isStained ? baseGlassTint : lerp(float3(0.96, 0.98, 1.00), baseGlassTint, clamp(gtex.a, 0.05, 0.40)));
        // Translucent blocks (glass, ice, …) are breakable too — apply the same overlay here, reusing
        // gtex (already sampled above) rather than re-fetching blockAlbedoAtlas.
        packAlbedo(payload, bt709ToAcesCg(applyBreaking(
                opticalColor709 * glassSurface.ao, rayCone, WorldRayOrigin(),
                WorldRayDirection(), RayTCurrent(), n)));
        packNormal(payload, n);
        payload.hitT = RayTCurrent();
        payload.motionPrev = half3(0.0h, 0.0h, 0.0h);

        payload.f0 = half3(glassSurface.f0);
        payloadSetPacked(payload, MATERIAL_DIELECTRIC, glassSurface.roughness,
                glassSurface.metalness, glassSurface.emission, 0.0, materialHeader.params.z,
                materialHeader.params.w, materialEmissionSource(materialHeader, glassSurface.emission));
        payloadSetDielectric(payload, MATERIAL_DIELECTRIC, entering);
        if (isIce) {
            payload.flags |= PAYLOAD_ICE;
        }
        if ((pr.flags & TERRAIN_PRIM_IN_LIGHT_BUFFER) != 0u) {
            payload.flags |= PAYLOAD_EMITTER_IN_LIST;
        }
        return;
    }

    ConstPtr<WorldPush> pcRef = ConstPtr<WorldPush>(pc.worldPushAddr);

    // Coherent Foliage Waving (Matches any-hit alpha silhouette pixel-for-pixel)
    float2 evalUv = uv;
    float3 foliageTilt = float3(0.0, 0.0, 0.0);
    float3 foliageMotion = float3(0.0, 0.0, 0.0);
    uint bucket = GeometryIndex();
    if ((materialHeader.features & (MATERIAL_FEATURE_WAVING_PLANT | MATERIAL_FEATURE_WAVING_LEAF | MATERIAL_FEATURE_WAVING_VINE)) != 0u
        && materialHeader.albedoUv.z > 0.0 && materialHeader.albedoUv.w > 0.0 && (bucket == BUCKET_CUTOUT || nonSolid)) {
        float3 hitPos = WorldRayOrigin() + WorldRayDirection() * RayTCurrent();
        float3 worldPos = hitPos + float3(pcRef[0].cloudAnchor.x, pcRef[0].cloudAnchor.z, pcRef[0].cloudAnchor.y);
        float2 localUv = (uv - materialHeader.albedoUv.xy) * materialHeader.albedoUv.zw;

        FoliageWindResult wind = evaluateFoliageWind(worldPos, localUv, materialHeader.features, bucket, nonSolid, pcRef);
        float2 swayedLocalUv = clamp(localUv + wind.offsetUv, float2(0.0, 0.0), float2(1.0, 1.0));
        evalUv = materialHeader.albedoUv.xy + swayedLocalUv / materialHeader.albedoUv.zw;
        foliageTilt = wind.normalTilt;
        foliageMotion = wind.motionVec;
    }

    float2 parallaxAtlasUv = evalUv;
    // Bias LOD on cutout geometry to preserve crisp 16x16 pixel-art details across motion
    float evalLod = (bucket == BUCKET_CUTOUT || nonSolid) ? max(0.0, blockLod - 0.75) : blockLod;
    bool isPrimaryRay = (payload.flags & PAYLOAD_PRIMARY_RAY) != 0u;
    Surface surface = evaluateMaterial(materialHeader, evalUv, evalLod, srgbToLinear(tint), n,
            tp0, tp1, tp2, uv0, uv1, uv2, vdir,
            materialHeader.params.x, materialHeader.params.y, emission, nonSolid,
            isPrimaryRay, parallaxAtlasUv);
    n = normalize(surface.normal + foliageTilt);

    // Water (tint.w == 1) carries the pure biome water tint (no grey water-texture multiply): raygen
    // shades the surface as a clear dielectric and only needs the tint to derive the per-channel
    // Beer–Lambert absorption. Opaque terrain uses textured albedo.
    float3 tint709 = srgbToLinear(tint);
    float3 rawTexel = srgbToLinear(blockAlbedoAtlas.SampleLevel(parallaxAtlasUv, evalLod).rgb);
    float3 albedo709 = rawTexel * tint709;

    uint material = materialHeader.model == MATERIAL_WATER ? MATERIAL_WATER : MATERIAL_OPAQUE;

    // Dynamic Weather: Rain Wetness & Physical Puddle Simulation
    float wetnessAccumulator = fmod(pcRef[0].cloudTuning1.y, 10.0);
    float rainFactor = wetnessAccumulator;
    if (rainFactor > 0.02 && material == MATERIAL_OPAQUE) {
        // True absolute world coordinates (pinned to blocks via terrain chunk anchor)
        float3 worldHitPos = WorldRayOrigin() + WorldRayDirection() * RayTCurrent() + float3(pcRef[0].cloudAnchor.x, pcRef[0].cloudAnchor.z, pcRef[0].cloudAnchor.y);
        
        // 1. General Rain Coverage (Subtle porous damp darkening, roughness stays diffuse)
        float wetFactor = rainFactor * smoothstep(-0.2, 0.6, n.y);
        albedo709 *= lerp(1.0, 0.85, wetFactor * 0.40);
        surface.roughness = lerp(surface.roughness, max(surface.roughness * 0.90, 0.50), wetFactor * 0.25);

        // 2. Physical Puddles (Organic variable-sized water pools)
        if (((pcRef[0].flags & (1u << 19u)) != 0u) && !nonSolid && n.y > 0.88) {
            float2 p = worldHitPos.xz;
            
            // Multi-octave organic terrain pooling
            float n1 = sin(p.x * 0.22 + sin(p.y * 0.35)) * cos(p.y * 0.22 + cos(p.x * 0.35)) * 0.5 + 0.5;
            float n2 = sin(p.x * 0.55 + 1.8) * cos(p.y * 0.55 + 3.4) * 0.5 + 0.5;
            float puddleNoise = n1 * 0.65 + n2 * 0.35;

            // Forms distinct, variable-sized puddle pools (1 to 3 blocks) or full wetness
            bool fullWetness = ((pcRef[0].flags & (1u << 29u)) != 0u);
            float puddleThreshold = fullWetness ? 0.0 : lerp(0.74, 0.45, rainFactor);
            float puddleMask = fullWetness ? rainFactor : (smoothstep(puddleThreshold, puddleThreshold + 0.12, puddleNoise) * rainFactor);

            if (puddleMask > 0.01) {
                // Mirror-flat horizontal water sheet only inside puddle pools
                n = normalize(lerp(n, float3(0.0, 1.0, 0.0), puddleMask * 0.95));

                // Physical expanding circular raindrop impact ripple rings (only during active precipitation)
                float activeRain = pcRef[0].weatherParams.x;
                if (activeRain > 0.05) {
                    float2 rUv = worldHitPos.xz * 3.5;
                    float2 rCell = floor(rUv);
                    float2 rFrac = frac(rUv) - 0.5;
                    float rDist = length(rFrac);
                    float rTime = pcRef[0].waterParams.w * 3.5 + sin(dot(rCell, float2(127.1, 311.7))) * 6.2831;
                    float rPhase = frac(rTime);
                    float rWave = sin(max(0.0, rDist - rPhase * 0.42) * 26.0) * exp(-rPhase * 3.8) * smoothstep(0.42, 0.0, rDist);
                    float2 rippleGrad = (rDist > 1.0e-4 ? (rFrac / rDist) : float2(0.0)) * rWave * 0.065 * puddleMask * activeRain;
                    n = normalize(n + float3(rippleGrad.x, 0.0, rippleGrad.y));
                }

                // Puddle optical properties: water layer has mirror specular (roughness 0.005, IOR 1.333 water F0)
                surface.roughness = lerp(surface.roughness, 0.005, puddleMask);

                // Clean physical water puddle reflectance (water IOR 1.333 -> F0 = 0.02)
                surface.f0 = lerp(surface.f0, float3(0.02), puddleMask);
                albedo709 *= lerp(1.0, 0.45, puddleMask); // Deep water puddle bed darkening
            }
        }
    }

    float3 finalAlbedo709;
    if (material == MATERIAL_WATER) {
        finalAlbedo709 = tint709 * surface.ao;
    } else {
        finalAlbedo709 = applyBreaking(albedo709 * surface.ao, rayCone, WorldRayOrigin(),
                                       WorldRayDirection(), RayTCurrent(), n);
    }
    packAlbedo(payload, bt709ToAcesCg(finalAlbedo709));
    packNormal(payload, n);
    payload.hitT = RayTCurrent();
    payload.motionPrev = half3(foliageMotion); // per-vertex/foliage motion vector for DLSS-RR/SR temporal reprojection
    payload.f0 = half3(surface.f0);
    payloadSetPacked(payload, material, surface.roughness, surface.metalness,
            surface.emission, surface.sss, materialHeader.params.z, materialHeader.params.w,
            materialEmissionSource(materialHeader, surface.emission));
    payloadSetDielectric(payload, material, entering);
    // RIS emitter-NEE membership: raygen gates this emitter's direct-hit emission term (RIS covers it).
    if ((pr.flags & TERRAIN_PRIM_IN_LIGHT_BUFFER) != 0u) {
        payload.flags |= PAYLOAD_EMITTER_IN_LIST;
    }
}
