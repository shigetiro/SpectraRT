// Primary/guide pass of the wavefront renderer.
//
// Traces one camera radiance ray, captures DLSS-RR guides, and writes one or two resumable
// continuations per pixel. At the first eligible dielectric it queues both post-interface branches and
// stops; every later radiance trace belongs to Pass B. Deterministic guide probes may continue through
// refraction, but Pass A does no NEE, RIS, SSS, or BSDF sampling.
//
// Perspective setup: invViewProj = inverse(proj * viewRot) maps clip to camera-relative world. Primary
// rays are reconstructed from two unprojected points (near and far plane) rather than assuming the eye
// is at the origin, because Minecraft bakes view bobbing into the projection, so the effective eye comes
// from the matrix. camOffset shifts camera-relative space into the terrain's rebased coordinates. Depth
// is reversed-Z (near=1, far=0).
//
// Pass A deliberately uses ordinary TraceRay. Its short, visually coherent direct/interface walk is
// latency-sensitive and does not amortize an SER reorder barrier.
import world_common;
import world_core;
import bindings;
import math;
import medium;
import segment;
import water;
import trace;
import guides;

public PathSegment tracePrimary(PathSegment seg,
                                DevicePtr<PackedPathSegment> queue,
                                uint splitRecord,
                                out uint nextRecord) {
    float3 ro = seg.ro;
    float3 rd = seg.rd;
    float3 throughput = seg.throughput;
    MediumStack medium = seg.medium;
    float rayConeWidth = seg.rayConeWidth;
    float rayConeSpread = max(seg.rayConeSpread, RAY_CONE_MIN_SPREAD);
    uint seed = seg.seed;
    bool showCelestial = seg.showCelestial;
    bool waterWaves = (worldPush.flags & 16u) != 0u;
    nextRecord = PATH_NO_NEXT;

    {
        int bounce = seg.bounce;
        PathSegment terminal = makePathSegment(ro, rd, throughput, medium,
                                               rayConeWidth, rayConeSpread, seed, bounce,
                                               showCelestial);
        traceRadiance(CULL_PRIMARY, ro, 0.0, rd, 10000.0,
                      showCelestial, rayConeWidth, rayConeSpread);

        if (payload.hitT < 0.0) {
            if (bounce == 0) {
                gv_normal = float3(0.0, 0.0, 0.0);
                gv_albedo = SKY_DIFF_ALBEDO;
                gv_emissive = false;
                gv_rough = 1.0;
                gv_hitCamRel = rd * 1.0e6;
                gv_motionUseRefracted = false;
                gv_motionObjDisp = float3(0.0, 0.0, 0.0);
                gv_spec = makeSpecSurface(gv_hitCamRel, gv_normal, 1.0, SKY_SPEC_ALBEDO);
            }
            return terminal;
        }

        float3 n = payloadNormal();
        float3 hitPos = ro + rd * payload.hitT;
        uint material = payloadMaterial();
        if (material != MATERIAL_WATER) {
            float rough = material == MATERIAL_PARTICLE
                    ? 1.0 : clamp(payloadRoughness(), 0.0, 1.0);
            bool exactSpecular = material == MATERIAL_OPAQUE && isDeltaAlpha(rough);
            rough = exactSpecular ? 0.0 : rough;
            float metal = (material == MATERIAL_PARTICLE || material == MATERIAL_DIELECTRIC)
                    ? 0.0 : clamp(payloadMetalness(), 0.0, 1.0);
            float3 hitAlbedo = payloadAlbedo();
            float3 diffAlb = (material == MATERIAL_PARTICLE || material == MATERIAL_DIELECTRIC)
                    ? hitAlbedo : hitAlbedo * (1.0 - metal);
            if (bounce == 0) {
                gv_normal = n;
                gv_hitCamRel = hitPos - worldPush.camOffset;
                gv_motionUseRefracted = false;
                gv_motionObjDisp = payload.motionPrev;
                gv_emissive = payloadEmission() > 0.0;
                if (material == MATERIAL_PARTICLE) {
                    gv_albedo = hitAlbedo;
                    gv_rough = 1.0;
                    gv_spec = makeSpecSurface(gv_hitCamRel, n, 1.0,
                                              float3(0.0, 0.0, 0.0));
                } else if (material == MATERIAL_DIELECTRIC) {
                    bool isIce = payloadIsIce();
                    gv_albedo = hitAlbedo;
                    gv_rough = isIce ? 0.12 : 0.04;
                    gv_spec = makeSpecSurface(gv_hitCamRel, n, float3(payload.motionPrev), gv_rough,
                                              float3(0.04, 0.04, 0.04));
                } else {
                    float3 v = -rd;
                    gv_albedo = diffAlb;
                    gv_rough = rough;
                    gv_spec = makeSpecSurface(gv_hitCamRel, n, float3(payload.motionPrev), rough,
                                              rrSpecularAlbedo(payload.f0, rough, dot(n, v)));
                }
            }

            return terminal;
        }

        // This hit is consumed in pass A, so carry its travelled-medium absorption and cone growth into
        // the record for the next trace. The terminal hit above is deliberately not consumed here.
        if (any(medium.current.extinction > 0.0)) {
            throughput *= exp(-medium.current.extinction * payload.hitT);
        }
        rayConeWidth = max(rayConeWidth + rayConeSpread * max(payload.hitT, 0.0),
                           RAY_CONE_MIN_WIDTH);

        bool isWater = material == MATERIAL_WATER;
        bool entering = payloadDielectricEntering();
        float3 geometricNormal = n;
        float3 previousNormal = n;
        if (isWater && waterWaves) {
            float2 waterDomain = hitPos.xz + worldPush.waterAnchor.xy;
            float waterFootprint = rayConeWidth / max(abs(dot(-rd, geometricNormal)), 0.2);
            if (bounce == 0 && abs(geometricNormal.y) >= 0.5) {
                float2 currentGrad;
                float2 previousGrad;
                waterWaveGradTemporal(waterDomain, worldPush.waterParams.w,
                                      worldPush.waterAnchor.z, waterFootprint, currentGrad, previousGrad);
                float orientation = geometricNormal.y >= 0.0 ? 1.0 : -1.0;
                n = orientation * normalize(float3(-currentGrad.x, 1.0, -currentGrad.y));
                previousNormal = orientation
                        * normalize(float3(-previousGrad.x, 1.0, -previousGrad.y));
            } else {
                n = applyWaterWaves(geometricNormal, waterDomain,
                                    worldPush.waterParams.w, waterFootprint);
            }
        }

        float transmission = clamp(payloadTransmission(), 0.0, 1.0);
        float waterClarity = getWaterClarity();
        bool isIce = !isWater && payloadIsIce();
        Medium entered = makeDielectricMedium(isWater, max(payloadIor(), 1.0),
                                              payloadAlbedo(), transmission, waterClarity, isIce);
        float3 facingNormal;
        if (isWater) {
            float minCos = 0.06;
            float dGeo = dot(-rd, geometricNormal);
            float dN = dot(-rd, n);
            if (dGeo > 0.0 && dN < minCos) {
                float t = clamp((minCos - dN) / max(dGeo - dN, 1.0e-4), 0.0, 1.0);
                n = normalize(lerp(n, geometricNormal, t));
            }
            float dNPrev = dot(-rd, previousNormal);
            if (dGeo > 0.0 && dNPrev < minCos) {
                float t = clamp((minCos - dNPrev) / max(dGeo - dNPrev, 1.0e-4), 0.0, 1.0);
                previousNormal = normalize(lerp(previousNormal, geometricNormal, t));
            }
            facingNormal = (dot(rd, n) < 0.0) ? n : geometricNormal;
        } else {
            facingNormal = (dot(rd, n) < 0.0) ? n : -n;
        }
        float etaI = medium.current.ior;
        float etaT = entering ? entered.ior : medium.outer.ior;
        float etaRatio = etaI / etaT;
        float F = fresnelDielectric(clamp(dot(-rd, facingNormal), 0.0, 1.0), etaI, etaT);
        bool refractionEnabled = !isWater || ((worldPush.flags & 64u) != 0u);
        float3 transmittedDir = refractionEnabled ? refract(rd, facingNormal, etaRatio) : rd;
        if (dot(transmittedDir, transmittedDir) <= 1.0e-5) {
            transmittedDir = reflect(rd, facingNormal);
        }
        float transmitBias = isWater ? SURF_BIAS : INSET_TRANSMIT_BIAS;

        float surfaceOpacity = isWater ? 0.0 : (isIce ? 0.25 : 0.20);
        float transmissionWeight = (1.0 - surfaceOpacity);

        if (bounce == 0) {
            gv_normal = facingNormal;
            gv_rough = isWater ? 0.0 : (isIce ? 0.12 : 0.04);
            gv_albedo = isWater ? float3(0.0, 0.0, 0.0) : payloadAlbedo() * surfaceOpacity;
            gv_emissive = false;
            gv_hitCamRel = hitPos - worldPush.camOffset;
            gv_motionUseRefracted = isWater && dot(transmittedDir, transmittedDir) > 0.0;
            gv_motionObjDisp = isWater ? float3(0.0, 0.0, 0.0) : payload.motionPrev;
            gv_spec = makeSpecSurface(gv_hitCamRel, facingNormal, previousNormal, geometricNormal,
                                      isWater ? float3(0.0, 0.0, 0.0) : float3(payload.motionPrev),
                                      gv_rough, float3(F, F, F));
            if (dot(transmittedDir, transmittedDir) > 0.0) {
                MediumStack guideMedium = medium;
                if (entering) {
                    mediumPush(guideMedium, entered);
                } else {
                    mediumPop(guideMedium);
                }
                float waterDepth = resolveTransmissionGuide(hitPos, transmittedDir, geometricNormal,
                        guideMedium, transmitBias, rayConeWidth, rayConeSpread,
                        (!isWater && !isIce && entering)
                                ? payloadAlbedo() : float3(1.0, 1.0, 1.0));
                if (isWater) {
                    float2 waterDomain = hitPos.xz + worldPush.waterAnchor.xy;
                    float2 currentGrad = waterWaveGrad(waterDomain, worldPush.waterParams.w);
                    WaterFoamResult foam = sampleWaterFoam(waterDomain, worldPush.waterParams.w, waterDepth, currentGrad, geometricNormal.y);
                    if (foam.foamMask > 0.01) {
                        gv_albedo = lerp(gv_albedo, float3(0.92, 0.95, 0.98), foam.foamMask);
                        gv_rough = lerp(gv_rough, 0.65, foam.foamMask);
                        F = lerp(F, 0.25, foam.foamMask);
                    }
                }
            }
        }

        bool isHybridRt = (worldPush.flags & (1u << 24u)) != 0u;
        bool hybridReflections = (worldPush.flags & (1u << 26u)) != 0u;
        bool hybridRefractions = (worldPush.flags & (1u << 28u)) != 0u;

        if (isHybridRt) {
            if (!hybridReflections && !hybridRefractions) {
                return terminal;
            }
            if (!hybridReflections && hybridRefractions) {
                float3 deferredDir = normalize(transmittedDir);
                if (entering) {
                    mediumPush(medium, entered);
                } else {
                    mediumPop(medium);
                }
                return makePathSegment(
                        offsetSurfaceOrigin(hitPos, geometricNormal, deferredDir, transmitBias),
                        deferredDir, throughput * (1.0 - F), medium,
                        rayConeWidth, rayConeSpread, seed, bounce + 1,
                        true);
            }
            if (hybridReflections && !hybridRefractions) {
                float3 reflectedDir = reflect(rd, facingNormal);
                if (isWater && dot(reflectedDir, geometricNormal) < 0.01) {
                    reflectedDir = normalize(reflectedDir + geometricNormal * (0.01 - dot(reflectedDir, geometricNormal)));
                }
                return makePathSegment(
                        offsetSurfaceOrigin(hitPos, facingNormal, reflectedDir, SURF_BIAS),
                        reflectedDir, throughput * F, medium,
                        rayConeWidth, rayConeSpread, seed, bounce + 1,
                        true);
            }
        }

        // Split once, write both post-interface continuations, and stop Pass A radiance traversal.
        // Pass B owns every radiance trace after this point.
        bool splitEligible = dot(transmittedDir, transmittedDir) > 0.0
                && F > 0.0 && F < 1.0;
        if (splitEligible) {
            MediumStack transmittedMedium = medium;
            if (entering) {
                mediumPush(transmittedMedium, entered);
            } else {
                mediumPop(transmittedMedium);
            }
            float3 deferredDir = normalize(transmittedDir);
            PathSegment deferred = makePathSegment(
                    offsetSurfaceOrigin(hitPos, geometricNormal, deferredDir, transmitBias),
                    deferredDir, throughput * (1.0 - F) * transmissionWeight, transmittedMedium,
                    rayConeWidth, rayConeSpread, seed, bounce + 1,
                    true);
            queue[splitRecord] = packPathSegment(deferred, PATH_NO_NEXT);
            nextRecord = splitRecord;
            float3 reflectedDir = reflect(rd, facingNormal);
            if (isWater && dot(reflectedDir, geometricNormal) < 0.01) {
                reflectedDir = normalize(reflectedDir + geometricNormal * (0.01 - dot(reflectedDir, geometricNormal)));
            }
            PathSegment reflected = makePathSegment(
                    offsetSurfaceOrigin(hitPos, facingNormal, reflectedDir, SURF_BIAS),
                    reflectedDir, throughput * F, medium,
                    rayConeWidth, rayConeSpread, seed ^ 0xa511e9b3u, bounce + 1,
                    true);

            return reflected;
        }

        bool hasTransmission = dot(transmittedDir, transmittedDir) > 0.0;
        PathSegment continuation;
        bool followReflect = (!hasTransmission || F >= 1.0);
        if (followReflect) {
            float3 reflectedDir = reflect(rd, facingNormal);
            if (isWater && dot(reflectedDir, geometricNormal) < 0.01) {
                reflectedDir = normalize(reflectedDir + geometricNormal * (0.01 - dot(reflectedDir, geometricNormal)));
            }
            continuation = makePathSegment(
                    offsetSurfaceOrigin(hitPos, facingNormal, reflectedDir, SURF_BIAS),
                    reflectedDir, throughput * F, medium,
                    rayConeWidth, rayConeSpread, seed, bounce + 1,
                    true);
        } else {
            float3 deferredDir = normalize(transmittedDir);
            if (entering) {
                mediumPush(medium, entered);
            } else {
                mediumPop(medium);
            }
            continuation = makePathSegment(
                    offsetSurfaceOrigin(hitPos, geometricNormal, deferredDir, transmitBias),
                    deferredDir, throughput * (1.0 - F), medium,
                    rayConeWidth, rayConeSpread, seed, bounce + 1,
                    true);
        }
        return continuation;
    }
}

[shader("raygeneration")]
void main() {
    worldPush = ConstPtr<WorldPush>(pc.worldPushAddr)[0];
    uint2 dispatchIndex = DispatchRaysIndex().xy;
    uint2 dimensions = DispatchRaysDimensions().xy;
    int2 pix = int2(dispatchIndex);
    float2 size = float2(dimensions);
    float2 uv = (float2(pix) + 0.5) / size;
    float2 jndc = (uv + worldPush.jitter / size) * 2.0 - 1.0;
    float4 nearH = mul(worldPush.invViewProj, float4(jndc.x, jndc.y, 1.0, 1.0));
    float4 farH = mul(worldPush.invViewProj, float4(jndc.x, jndc.y, 0.0, 1.0));
    float3 nearP = nearH.xyz / nearH.w;
    float3 farP = farH.xyz / farH.w;
    float3 origin = nearP + worldPush.camOffset;
    float3 dir = normalize(farP - nearP);
    float rayConeSpread = primaryRayConeSpread(jndc, size, dir);
    uint seed = (dispatchIndex.x * 1973u + dispatchIndex.y * 9277u + 26699u)
            ^ (worldPush.frameIndex * 2654435761u);
    MediumStack cameraMedium = makeMediumStack((worldPush.flags & 1u) != 0u
            ? makeDielectricMedium(true, WATER_IOR, worldPush.waterParams.xyz, 1.0, getWaterClarity())
            : airMedium());
    uint pixelIndex = dispatchIndex.y * dimensions.x + dispatchIndex.x;
    uint baseRecordCount = dimensions.x * dimensions.y;
    uint splitRecord = baseRecordCount + pixelIndex;
    DevicePtr<PackedPathSegment> queue = DevicePtr<PackedPathSegment>(pc.pathQueueAddr);

    seed = pcg(seed);
    PathSegment current = makePathSegment(origin, dir, float3(1.0, 1.0, 1.0),
            cameraMedium, 0.0, rayConeSpread, seed, 0, true);
    uint nextRecord;
    PathSegment terminal = tracePrimary(
            current, queue, splitRecord, nextRecord);
    queue[pixelIndex] = packPathSegment(terminal, nextRecord);

    writeGuides(pix, dir, jndc, size, rayConeSpread);
}
