// Direct lighting: the emitter light grid, RIS reservoirs, and reservoir shading.
// INDIRECT PASS ONLY — the primary pass shades nothing. Depends on trace and math.

// contribution weight, M the effective sample count. wSum/phat are streaming scratch (not persisted).

import world_common;
import world_core;
import bindings;
import math;
import trace;
import water;
import sky;

public struct Reservoir {
    public float3 pos;     // light sample point (rebased world space)
    public float3 lnrm;    // emitter outward normal
    public float3 contrib; // unshadowed BRDF * Le * G * Area evaluated at hitPos
    public float M;
    public float W;
    public float wSum;
    public float phat;
    public float3 le;      // raw emitter radiance of survivor
    public float pdf;      // proposal pdf of survivor
};

public Reservoir resEmpty() {
    Reservoir r;
    r.pos = float3(0.0, 0.0, 0.0);
    r.lnrm = float3(0.0, 0.0, 0.0);
    r.contrib = float3(0.0, 0.0, 0.0);
    r.M = 0.0;
    r.W = 0.0;
    r.wSum = 0.0;
    r.phat = 0.0;
    r.le = float3(0.0, 0.0, 0.0);
    r.pdf = 0.0;
    return r;
}

public float3 debugHeatMap(float t) {
    t = clamp(t, 0.0, 1.0);
    if (t <= 0.0) return float3(0.0, 0.0, 0.0);
    float r = clamp(4.0 * t - 2.0, 0.0, 1.0);
    float g = clamp(t < 0.5 ? 4.0 * t : 4.0 * (1.0 - t), 0.0, 1.0);
    float b = clamp(2.0 - 4.0 * t, 0.0, 1.0);
    return float3(r, g, b);
}

// Unshadowed contribution of a fixed light sample point at surface (hitPos,n,v); out p-hat = its
// luminance (the resampling target). Evaluated from the UNBIASED hitPos — SURF_BIAS is applied only to
// the shadow-ray origin in shadeReservoir, on whichever side the survivor sample lands. Three receiver
// modes share one target function because they are mutually exclusive per candidate:
//   - front hemisphere (ndl>0): the same Lambert(+GGX) BRDF split the sun NEE uses;
//   - twoSided (particles): billboards have no back face, ndl=abs(ndl) folds both sides into the front;
//   - back hemisphere with sss>0 (LabPBR leaves/grass): HG transmission phase — cosT = dot(wi,rd) peaks
//     when the ray points from the light through the slab toward the camera (same as the sun SSS term).
public float3 evalSampleContrib(float3 sp, float3 lnrm, float3 le, float area, float3 hitPos, float3 n,
                         float3 v, float3 rd, float3 diffAlb, float3 F0, float rough,
                         bool twoSided, float sss, out float phat) {
    phat = 0.0;
    float3 toL = sp - hitPos;
    float dist2 = dot(toL, toL);
    if (dist2 < 1.0e-6) {
        return float3(0.0, 0.0, 0.0);
    }
    float dist = sqrt(dist2);
    float3 wi = toL / dist;

    // In Minecraft, all light emitters (torches, lanterns, and full-block glowstone/sea-lanterns)
    // radiate light outward into surrounding space. Full-block faces have a soft wraparound shoulder (+0.25)
    // so surfaces level with the emitter face receive natural illumination without dead grazing angles.
    bool isPointEmitter = (area < 0.45);
    float cosL = isPointEmitter ? 1.0 : clamp(dot(lnrm, -wi) * 0.65 + 0.35, 0.0, 1.0);
    if (cosL <= 0.0) {
        return float3(0.0, 0.0, 0.0); // receiver behind the emitter face
    }

    float ndl = dot(n, wi);
    if (twoSided) {
        ndl = abs(ndl);
    }
    float3 contrib = float3(0.0, 0.0, 0.0);

    float3 clampedLe = ((worldPush.flags & 256u) != 0u) ? le : float3(luminance(le));
    clampedLe *= max(worldPush.pbrTuning.z, 0.1);

    // Day boost to keep placed emitters visually distinct outdoors in daytime shadows without overpowering indoor caustics:
    SkyState skySt = skyState(worldPush);
    float day = clamp(skySt.sunDir.y * 5.0, 0.0, 1.0);
    float emitterDayBoost = isPointEmitter ? (1.0 + day * 20.0) : (1.0 + day * 12.0);

    // Torches (2.5) and full-block emitters (area * 3.5) emit omnidirectional light matching Minecraft light levels 14 and 15:
    float effectiveArea = (isPointEmitter ? 2.5 : max(area * 3.5, 3.5)) * emitterDayBoost;

    // Smooth gameplay distance falloff prevents harsh near-plane singularities and ensures natural 15-block radius:
    float distFalloff = isPointEmitter
        ? ((1.0 / max(dist2 * 0.15 + 0.65, 0.04)) * smoothstep(18.0, 1.5, dist))
        : ((1.0 / max(dist2 * 0.10 + 0.50, 0.04)) * smoothstep(24.0, 2.0, dist));

    if (ndl > 0.0) {
        float G = ndl * cosL * distFalloff;
        float3 brdf = diffAlb * INV_PI;
        if (!twoSided) {
            float3 h = normalize(wi + v);
            float ndh = max(0.0, dot(n, h));
            float ndv = max(1.0e-4, dot(n, v));
            float vdh = max(0.0, dot(v, h));
            float D = ggxD(ndh, rough);
            float Gs = ggxG1(ndv, rough) * ggxG1(ndl, rough);
            float3 Fs = fresnelSchlick(vdh, F0);
            brdf += (D * Gs) * Fs / (4.0 * ndv * ndl);
        }
        contrib = brdf * clampedLe * (G * effectiveArea);
    } else if (sss > 0.0) {
        float backNdl = -ndl;
        float G = backNdl * cosL * distFalloff;
        float cosT = dot(wi, rd);
        contrib = diffAlb * sss * SSS_STRENGTH * hg(cosT, SSS_G) * clampedLe * (G * effectiveArea);
    }
    phat = luminance(contrib);
    return contrib;
}

// Select one light from the emitted-power distribution in O(1).
public void selectGlobalLight(inout uint proposalSeed, out uint lightIndex) {
    if (worldPush.lightCount <= 1u) {
        lightIndex = 0u;
        return;
    }
    float aliasSample = rndf(proposalSeed) * float(worldPush.lightCount);
    uint column = min(uint(aliasSample), worldPush.lightCount - 1u);
    if (pc.lightAliasAddr != 0) {
        LightAlias a = ConstPtr<LightAlias>(pc.lightAliasAddr)[column];
        bool self = aliasSample - float(column) < a.accept;
        lightIndex = self ? column : a.aliasIndex;
    } else {
        lightIndex = column;
    }
}

public bool findLightGridCell(float3 p, out LightGridCell cell, out int3 cellCoord) {
    cell.spanOffset = 0u;
    cell.spanCount = 0u;
    cell.invWeightSum = 0.0;
    cellCoord = int3(0, 0, 0);
    if (pc.lightGridCellAddr == 0 || pc.lightGridSpanAddr == 0) return false;
    int3 coord = int3(floor((p - worldPush.lightGridOrigin.xyz) / worldPush.lightGridOrigin.w));
    if (coord.x < 0 || coord.y < 0 || coord.z < 0
            || coord.x >= worldPush.lightGridDims.x
            || coord.y >= worldPush.lightGridDims.y
            || coord.z >= worldPush.lightGridDims.z) return false;
    uint linear = (uint(coord.z) * uint(worldPush.lightGridDims.y) + uint(coord.y))
            * uint(worldPush.lightGridDims.x) + uint(coord.x);
    cell = ConstPtr<LightGridCell>(pc.lightGridCellAddr)[linear];
    cellCoord = coord;
    return cell.spanCount > 0u;
}

public void selectSectionLight(uint firstLight, uint lightCount, inout uint proposalSeed,
                        out uint lightIndex) {
    if (lightCount <= 1u) {
        lightIndex = firstLight;
        return;
    }
    float aliasSample = rndf(proposalSeed) * float(lightCount);
    uint column = min(uint(aliasSample), lightCount - 1u);
    LightAlias alias = ConstPtr<LightAlias>(pc.lightLocalAliasAddr)[firstLight + column];
    bool self = aliasSample - float(column) < alias.accept;
    uint localIndex = self ? column : alias.aliasIndex;
    lightIndex = firstLight + localIndex;
}

public float unpackUnsignedFloat(uint bits, uint mantissaBits) {
    uint mantissaMask = (1u << mantissaBits) - 1u;
    uint mantissa = bits & mantissaMask;
    uint exponent = (bits >> mantissaBits) & 31u;
    if (exponent == 0u) {
        return float(mantissa) * exp2(float(1 - 15 - int(mantissaBits)));
    }
    return (1.0 + float(mantissa) / float(1u << mantissaBits))
            * exp2(float(int(exponent) - 15));
}

public float3 lightRadiance(Light light) {
    uint packed = light.le;
    return float3(unpackUnsignedFloat(packed & 0x7ffu, 6u),
            unpackUnsignedFloat((packed >> 11u) & 0x7ffu, 6u),
            unpackUnsignedFloat((packed >> 22u) & 0x3ffu, 5u));
}

public int3 lightSectionCoord(Light light) {
    uint packed = light.section;
    return int3(int(packed & 0x3ffu), int((packed >> 10u) & 0x3ffu),
            int((packed >> 20u) & 0x3ffu));
}

// The half axes share three lanes two-at-a-time; see the Light record in world_common.
public float3 lightHalfU(Light light) {
    return float3(unpackHalf2(light.halfUxy), unpackHalf2(light.halfUzVx).x);
}

public float3 lightHalfV(Light light) {
    return float3(unpackHalf2(light.halfUzVx).y, unpackHalf2(light.halfVyz));
}

// U x V drives both the emitter normal and the rectangle area, so it is computed once and shared.
public float3 lightCrossUV(Light light) {
    return cross(lightHalfU(light), lightHalfV(light));
}

// The rect spans 2U x 2V, so its area is 4|U x V|.
public float lightArea(Light light) {
    return 4.0 * length(lightCrossUV(light));
}

public float3 lightGeometricNormal(Light light) {
    float3 normal = normalize(lightCrossUV(light));
    return (light.section & 0x40000000u) != 0u ? -normal : normal;
}

public float proposalPdf(Light light, float3 le, LightGridCell cell, int3 cellCoord,
                  float localProbability) {
    float power = max(0.0, lightArea(light) * luminance(le));
    float globalPdf = pc.lightAliasAddr != 0
            ? power * worldPush.lightRebase.w : 1.0 / float(worldPush.lightCount);
    float localPdf = 0.0;
    if (localProbability > 0.0 && power > 0.0) {
        int3 delta = lightSectionCoord(light) - cellCoord;
        if (all(abs(delta) <= int3(2, 2, 2))) {
            float3 deltaF = float3(delta);
            localPdf = power * cell.invWeightSum / max(1.0, dot(deltaF, deltaF));
        }
    }
    return localProbability * localPdf + (1.0 - localProbability) * globalPdf;
}

public void selectLightGridSpanLight(LightGridCell cell, inout uint proposalSeed,
                              out uint lightIndex) {
    ConstPtr<LightGridSpan> spans = ConstPtr<LightGridSpan>(pc.lightGridSpanAddr);
    uint firstLight;
    uint lightCount;
    if (cell.spanCount == 1u) {
        LightGridSpan span = spans[cell.spanOffset];
        firstLight = span.firstLight;
        lightCount = span.packedLightCounts & 0xffffu;
    } else {
        float aliasSample = rndf(proposalSeed) * float(cell.spanCount);
        uint column = min(uint(aliasSample), cell.spanCount - 1u);
        LightGridSpan span = spans[cell.spanOffset + column];
        bool self = aliasSample - float(column) < span.accept;
        firstLight = self ? span.firstLight : span.aliasFirstLight;
        lightCount = self ? (span.packedLightCounts & 0xffffu)
                : (span.packedLightCounts >> 16u);
    }
    selectSectionLight(firstLight, lightCount, proposalSeed, lightIndex);
}

// Sample the exact mixture q = alpha*qCell + (1-alpha)*qGlobal. qCell first selects a nearby section
// by emitted power and section distance, then its section-local power alias. Every light in
// the neighborhood is represented without a fixed cap; qGlobal gives distant lights full support.
// Alias spans make weighted local selection O(1). The mixture PDF is reconstructed after the single
// Light48 load: section power cancels with the section-local light PDF.
public void selectLightGridLight(LightGridCell cell, bool useLocal, inout uint proposalSeed,
                          out uint lightIndex) {
    if (useLocal) {
        selectLightGridSpanLight(cell, proposalSeed, lightIndex);
    } else {
        selectGlobalLight(proposalSeed, lightIndex);
    }
}

// ---- RIS cost profile. Temporary probes pinned the candidate walk out of the shader to bound what
// memory-side RIS work could ever be worth. Against an
// 18.0ms frame at M=8, removing every dependent load (span -> alias -> record) and all lane divergence
// saved 5.9ms — a third of the frame. Split by vertex that was ~4.3ms at secondary vertices against
// ~1.1ms at the primary hit, and forcing coherent selection recovered at most 1.3ms of it. So the cost
// was chasing depth, not divergence, and it lived at secondary vertices. A presampled candidate pool
// would attack the same 5.9ms structurally, but see the note on
// proposalSeed in tracePath for why it should share the pool rather than the seed.

// Initial RIS over M power-weighted candidates -> one resampled sample, no shadow ray yet.
// Hoists 64-bit device buffer pointers to registers and eliminates uncoalesced memory pointer chasing.
public Reservoir risInitial(float3 hitPos, float3 n, float3 v, float3 rd, float3 diffAlb, float3 F0,
                     float rough, bool twoSided, float sss, inout uint seed, inout uint proposalSeed) {
    if (pc.lightBufAddr == 0 || worldPush.lightCount == 0u || worldPush.risCandidates == 0u) {
        return resEmpty();
    }

    Reservoir r = resEmpty();
    LightGridCell gridCell;
    int3 gridCellCoord;
    float3 gridLookup = hitPos + n * 0.05;
    bool hasGridCell = findLightGridCell(gridLookup, gridCell, gridCellCoord);
    uint candidateCount = worldPush.risCandidates;
    r.M = float(candidateCount);

    uint globalCandidateCount = hasGridCell
            ? max(1u, (candidateCount + 2u) / 4u) : candidateCount;
    uint localCandidateCount = candidateCount - globalCandidateCount;
    float localProbability = float(localCandidateCount) / float(candidateCount);

    // Hoist device buffer base pointers to dedicated registers outside candidate loop
    ConstPtr<Light> lightBuffer = ConstPtr<Light>(pc.lightBufAddr);
    float3 rebaseOffset = worldPush.lightRebase.xyz;

    for (uint c = 0u; c < candidateCount; c++) {
        uint li;
        uint globalsBefore = (c * globalCandidateCount) / candidateCount;
        uint globalsAfter = ((c + 1u) * globalCandidateCount) / candidateCount;
        bool useLocal = hasGridCell && globalsAfter == globalsBefore;
        
        selectLightGridLight(gridCell, useLocal, proposalSeed, li);
        Light lg = lightBuffer[li];

        float3 lightPos = lg.pos + rebaseOffset;
        float3 toCenter = lightPos - hitPos;
        float distCenterSq = dot(toCenter, toCenter);
        if (distCenterSq > 324.0) { // 18 blocks (16m maximum falloff + 2m max emitter extent)
            continue;
        }

        // Soft shadows: uniform point on the emitter rectangle ((s,t) in [-1,1]^2, pdf 1/area).
        float s = rndf(seed) * 2.0 - 1.0;
        float t = rndf(seed) * 2.0 - 1.0;
        float3 lightNormal = lightGeometricNormal(lg);
        float area = lightArea(lg);
        bool isPoint = (area < 0.45);
        // Elevate area emitters (glowstone, lanterns) slightly along face normal to clear floor lips/recesses
        float3 sp = lightPos + s * lightHalfU(lg) + t * lightHalfV(lg) + (isPoint ? float3(0.0) : lightNormal * 0.15);
        float3 le = lightRadiance(lg);

        float phat;
        float3 contrib = evalSampleContrib(sp, lightNormal, le, area, hitPos, n, v, rd,
                diffAlb, F0, rough, twoSided, sss, phat);
        if (phat <= 0.0) {
            continue;
        }
        float sourcePdf = proposalPdf(lg, le, gridCell, gridCellCoord, localProbability);
        float w = phat / max(sourcePdf, 1.0e-20);
        r.wSum += w;
        if (rndf(seed) * r.wSum < w) { // weighted reservoir update
            r.pos = sp;
            r.lnrm = lightNormal;
            r.contrib = contrib;
            r.phat = phat;
            r.le = le;
            r.pdf = sourcePdf;
        }
    }
    r.W = r.phat > 0.0 ? (r.wSum / (r.M * r.phat)) : 0.0;
    return r;
}

// Shade a finalized reservoir: cast ONE shadow ray to the survivor, and return throughput-free radiance contrib*vis*W.
// The survivor's unshadowed contribution was already computed in risInitial, eliminating duplicate BRDF/GGX/Le evaluation.
public float3 shadeReservoir(Reservoir s, float3 hitPos, float3 n, float3 v, float3 rd, float3 diffAlb,
                      float3 F0, float rough, bool twoSided, float sss) {
    if (s.W <= 0.0 || s.phat <= 0.0) {
        return float3(0.0, 0.0, 0.0);
    }
    // Pick the shadow-ray origin on the sample's side of the surface FIRST, then measure the ray from
    // that origin — measuring dist from hitPos while tracing from the biased origin shifts the ray tip
    // up to SURF_BIAS*ndl toward the emitter plane, beating the 0.001*dist stop-short margin for lights
    // closer than ~SURF_BIAS/0.001 blocks -> shadow ray hits the emitter's own face -> per-texel black.
    float side = dot(n, s.pos - hitPos) >= 0.0 ? 1.0 : -1.0;
    float3 origin = hitPos + side * n * SURF_BIAS;
    float3 toL = s.pos - origin;
    float dist = length(toL);
    // Stop safely short of the sample point so the ray doesn't self-occlude on the emitter's own face.
    float stopMargin = clamp(dist * 0.05, 0.03, 0.15);
    float rayTMax = max(dist - stopMargin, 0.001);
    VisibilityResult shadow = visibility(origin, toL / dist, rayTMax);
    float3 vis = shadow.transmittance;
    if (shadow.waterHitT > 0.0 && (worldPush.flags & 32u) != 0u) {
        float3 lightDir = toL / dist;
        vis *= waterCaustic(origin + lightDir * shadow.waterHitT, lightDir, shadow.waterHitT, rough, n);
    }
    return s.contrib * vis * s.W;
}

// TLAS instance-mask bits (set on the Java side, ANDed against these per-ray cull masks):
//   bit 0 (0x01) — secondary rays: shadows, GI bounces, reflections.
//   bit 1 (0x02) — the primary camera ray.
// Terrain / entities / block entities keep 0xFF (both bits). Particles use 0x02: primary-visible
