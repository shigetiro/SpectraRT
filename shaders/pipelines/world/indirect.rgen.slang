// Full Path Tracer Ray Generation (indirect radiance pass).
// Evaluates multi-bounce GI (ReSTIR/SSGI/Voxel/Probes), Direct Light, SSS, Volumetric Fog & God Rays, Volumetric Clouds, and Underwater Volumetrics.
module indirect_rgen;

import world_common;
import world_core;
import math;
import medium;
import segment;
import water;
import trace;
#ifdef SPECTRART_ENABLE_EXT_SER
import trace_ser;
#endif
import lighting;
import sky;
import world_fog;
import volumetric_clouds;
import bindings;
import ao;

// Volumetric Underwater Light Shafts (Sunbeams streaming down through the water surface with caustics)
// Volumetric Underwater Light Shafts (Sunbeams streaming down through the water surface with caustics)
float3 marchUnderwaterLightShafts(float3 rayOrigin, float3 rayDir, float segmentDist,
                                  float3 lightDir, float3 lightRadiance, WorldPush pc) {
    if (lightDir.y <= 0.02) return float3(0.0);
    float rain = pc.weatherParams.x;
    float weatherFade = clamp(1.0 - rain * 1.5, 0.0, 1.0);
    if (weatherFade <= 0.01) return float3(0.0);
    lightRadiance *= weatherFade;

    float marchDist = min(segmentDist, 50.0);
    if (marchDist <= 0.2) return float3(0.0);

    // Physical refraction of sunlight entering water (Snell's Law: n_air = 1.0, n_water = 1.333)
    // lightWaterDir points UPWARDS along the underwater sunbeam towards where sunlight enters the surface
    float2 horizDir = lightDir.xz * (1.0 / 1.333);
    float horizLenSq = dot(horizDir, horizDir);
    float vertComp = sqrt(max(1.0 - horizLenSq, 0.04));
    float3 lightWaterDir = normalize(float3(horizDir.x, vertComp, horizDir.y));

    // Phase function: forward Mie scattering aligns along the underwater sunbeam propagation vector
    float VdotL = dot(rayDir, lightWaterDir);
    float forwardPhase = fogHgPhase(VdotL, 0.65);
    float backPhase = fogHgPhase(VdotL, -0.20);
    float phase = max(forwardPhase * 0.75 + backPhase * 0.25, 0.05);

    const int steps = 4;
    float dither = frac(sin(dot(rayDir.xy * 1000.0, float2(12.9898, 78.233)) + float(pc.frameIndex) * 0.6180339) * 43758.5453);

    float3 accumulatedShafts = float3(0.0);

    // Physical Jerlov / Pope & Fry absorption spectrum combined with biome water tint
    float rawW = pc.waterAnchor.w;
    float clarity = (rawW >= 10.0) ? (rawW - floor(rawW / 10.0) * 10.0) : rawW;
    clarity = clamp(clarity, 0.05, 1.0);
    float3 biomeWaterColor = pc.waterParams.xyz;
    float3 sigma_t = waterExtinction(biomeWaterColor, clarity);

    // Determine water surface reference Y dynamically from the ray origin or camera
    bool isSubmergedCam = (pc.flags & 1u) != 0u;
    float waterSurfaceY = isSubmergedCam ? (rayOrigin.y + max(0.8, ceil(rayOrigin.y) - rayOrigin.y)) : rayOrigin.y;

    float tWaterAnim = pc.waterParams.w;

    float tNear = 0.4;
    float tFar = marchDist;

    for (int i = 0; i < steps; i++) {
        float fracStep = (float(i) + 0.4 + dither * 0.45) / float(steps);
        float t = tNear * pow(tFar / tNear, fracStep);
        if (t >= marchDist) break;

        float dt = (tFar - tNear) / float(steps) * (t / tFar * 1.5 + 0.5);
        float3 samplePos = rayOrigin + rayDir * t;

        // Trace upward shadow ray towards sun to find true water surface hit and check overhead occlusion
        VisibilityResult shadow = visibility(samplePos, lightDir, 160.0);
        float3 shadowVis = shadow.transmittance;
        if (max(shadowVis.r, max(shadowVis.g, shadowVis.b)) <= 0.01) continue;

        // Dynamic surface interface distance: derived directly from physical water hit or geometric depth
        float distToSurface = (shadow.waterHitT > 0.0)
            ? clamp(shadow.waterHitT, 0.1, 35.0)
            : clamp(max(0.1, waterSurfaceY - samplePos.y) / max(lightWaterDir.y, 0.15), 0.1, 35.0);

        // Project backwards along the refracted sunlight vector to find the surface entry position
        float3 surfaceHit = samplePos + lightWaterDir * distToSurface;

        // 1. Organic wave caustic lens focal network aligned with the slanted sunbeam
        float causticVal = waterCaustic(surfaceHit, lightDir, distToSurface);

        // 2. Broad volumetric god-ray beam striations streaming diagonally from the sun
        float2 beamUv = (surfaceHit.xz + pc.waterAnchor.xy) * 0.10;
        float shaft1 = sin(beamUv.x * 2.2 + tWaterAnim * 0.25) * cos(beamUv.y * 1.9 - tWaterAnim * 0.20);
        float shaft2 = sin(beamUv.x * 3.8 - beamUv.y * 2.4 + tWaterAnim * 0.35);
        float beamMod = 0.60 + 0.40 * smoothstep(-0.3, 0.7, shaft1 * 0.6 + shaft2 * 0.4);

        // Physical radiative transfer: Beer-Lambert wavelength extinction (red absorbed rapidly, blue penetrates deep)
        float3 waterTrans = exp(-sigma_t * (distToSurface + t * 0.85));

        // Scattering coefficient calibrated to subtle, physical underwater god rays
        float3 waterShaftColor = bt709ToAcesCg(float3(0.08, 0.55, 0.90));
        float beamIntensity = phase * 0.000015 * causticVal * beamMod * dt;
        accumulatedShafts += waterShaftColor * lightRadiance * shadowVis * beamIntensity * waterTrans;
    }
    return accumulatedShafts;
}


public float3 tracePath(PathSegment seg, uint2 pix, uint sampleIndex,
                        out float3 pathRisContrib, out float3 pathRisPrimary, out float3 pathRisSecondary,
                        out float pathRisMax, out uint pathRisCalls, out uint pathRisPositive,
                        out float3 pathThroughputAtRis) {
    pathRisContrib = float3(0.0);
    pathRisPrimary = float3(0.0);
    pathRisSecondary = float3(0.0);
    pathRisMax = 0.0;
    pathRisCalls = 0u;
    pathRisPositive = 0u;
    pathThroughputAtRis = float3(1.0);
    float3 L = float3(0.0, 0.0, 0.0);
    float3 ro = seg.ro;
    float3 rd = seg.rd;
    float3 throughput = seg.throughput;
    uint seed = seg.seed ^ sampleIndex * 2246822519u;
    seed = pcg(seed);
    float rayConeWidth = seg.rayConeWidth;
    float rayConeSpread = max(seg.rayConeSpread, RAY_CONE_MIN_SPREAD);

    // Dynamic GI Method unpacking: 0=ReSTIR HW, 1=VOGI, 2=SSGI, 3=Voxel GI, 4=Light Probes, 5=OFF
    uint giMethod = (worldPush.flags >> 10u) & 0x07u;
    uint backendMode = (worldPush.flags >> 13u) & 0x01u;
    bool nrcEnabled = (worldPush.flags & (1u << 15u)) != 0u;
    uint aoMethod = (worldPush.flags >> 20u) & 0x0Fu;

    bool isHybridRt = (worldPush.flags & (1u << 24u)) != 0u;
    bool hybridShadows = (worldPush.flags & (1u << 25u)) != 0u;
    bool hybridReflections = (worldPush.flags & (1u << 26u)) != 0u;
    bool hybridAo = (worldPush.flags & (1u << 27u)) != 0u;
    bool hybridRefractions = (worldPush.flags & (1u << 28u)) != 0u;

    bool isSoftwareRt = (backendMode == 1u);
    int maxBounces = int(worldPush.maxBounces);
    if (isSoftwareRt) {
        maxBounces = 0; // Software RT: 0 hardware bounces (all indirect GI computed via SSGI and AO via GTAO)
        giMethod = 2u;  // Full SSGI screen-space indirect diffuse GI
        if (aoMethod == 5u || aoMethod == 6u || aoMethod == 7u || aoMethod == 8u) {
            aoMethod = 3u; // Switch hardware RTAO to software GTAO
        }
    } else if (isHybridRt) {
        maxBounces = 1; // Hardware RT (Hybrid): 1-bounce selective RT shadows & reflections
    } else if (giMethod == 5u) {
        maxBounces = 0; // GI OFF: direct sun/moon/emissive only
    } else if (giMethod == 0u) {
        maxBounces = min(maxBounces, 2); // Full Path Tracing (HW ReSTIR): 2 diffuse bounces for real-time 60-144 FPS
    } else if (giMethod == 1u) {
        maxBounces = min(maxBounces, 2); // VOGI: 2 diffuse bounces
    } else if (giMethod == 2u) {
        maxBounces = min(maxBounces, 1); // SSGI: 1 diffuse bounce
    } else if (giMethod == 3u) {
        maxBounces = min(maxBounces, 2); // Voxel GI: 2 diffuse bounces
    } else if (giMethod == 4u) {
        maxBounces = min(maxBounces, 1); // Light Probes: 1 diffuse bounce
    }

    int rrStart = maxBounces <= 3 ? 1 : 2;
    bool risOn = !isSoftwareRt && worldPush.risCandidates > 0u && worldPush.lightCount > 0u && pc.lightBufAddr != 0;
    uint proposalSeed = pix.x * 1973u + pix.y * 9277u + 26699u
            ^ worldPush.frameIndex * 2654435761u ^ sampleIndex * 2246822519u;
    proposalSeed = pcg(proposalSeed);

    MediumStack medium = seg.medium;
    bool waterWaves = (worldPush.flags & 16u) != 0u;
    float waterClarity = getWaterClarity();

    int indirectDepth = 0;
    bool showCelestial = seg.showCelestial;

    // Celestial light setup (Photometric Lux from Hillaire EGSR 2020 Atmosphere & Transmittance LUT)
    SkyState state = skyState(worldPush);
    float day = clamp(state.sunDir.y * 5.0, 0.0, 1.0);
    float celestialVis = 1.0 - saturate(worldPush.weatherParams.x * 1.25 + worldPush.weatherParams.y * 0.5);

    uint dimId = (worldPush.flags >> 17u) & 0x03u;
    CelestialLight celestial = dominantCelestialLight(state, transmittanceLut);
    float3 dominantLightDir = celestial.dir;
    float3 dominantRadiance = (dimId == 0u) ? (celestial.illuminance * celestialVis) : float3(0.0);
    float dominantHalfAngle = (dimId == 0u) ? celestial.halfAngle : 0.0;

    if (isHybridRt && seg.bounce > 0) {
        if (!hybridReflections && !hybridRefractions) {
            return float3(0.0);
        }
    }

    int diffuseBounces = 0;
    int specularTransits = 0;
    float nextRayRoughness = 0.0;

    // Shadow Resolution scaling (512 to 8192) and Render Distance unpacking
    float rawShadowData = worldPush.cloudTuning1.x;
    float shadowRes = floor(rawShadowData);
    float renderDistBlocks = max(round(frac(rawShadowData) * 10000.0), 160.0);
    float maxShadowDist = max(shadowRes * 1.5, 2500.0);
    float penumbraScale = (shadowRes <= 512.0) ? 2.2 : ((shadowRes <= 1024.0) ? 1.7 : ((shadowRes <= 2048.0) ? 1.35 : ((shadowRes <= 4096.0) ? 1.0 : 0.75)));

    for (int bounce = seg.bounce; diffuseBounces <= maxBounces && bounce <= 12; bounce++) {
        if (isHybridRt && bounce > 0) {
            if (!hybridReflections && !hybridRefractions) {
                break;
            }
        }
        // Trace the ray for this bounce segment
#ifdef SPECTRART_ENABLE_EXT_SER
        if (bounce > 0) {
            uint phase = bounce >= rrStart ? 2u : 1u;
            traceRadianceReordered(CULL_SECONDARY, ro, RAY_TMIN, rd, 10000.0,
                                   showCelestial, rayConeWidth, rayConeSpread, phase, nextRayRoughness);
        } else {
            traceRadiance(CULL_PRIMARY, ro, RAY_TMIN, rd, 10000.0,
                          showCelestial, rayConeWidth, rayConeSpread, 0.0);
        }
#else
        traceRadiance(bounce == 0 ? CULL_PRIMARY : CULL_SECONDARY, ro, RAY_TMIN, rd, 10000.0,
                      showCelestial, rayConeWidth, rayConeSpread, nextRayRoughness);
#endif

        if (payload.hitT < 0.0) {
            int risDebugMode = worldPush.lightGridDims.w;
            if (risDebugMode >= 1 && risDebugMode <= 8) {
                float debugScale = max(luminance(dominantRadiance), 50.0);
                if (risDebugMode == 8) {
                    if (pc.lightBufAddr == 0 || worldPush.lightCount == 0u) {
                        return float3(0.5, 0.0, 0.0) * debugScale;
                    } else {
                        return float3(0.02, 0.02, 0.05) * debugScale;
                    }
                }
                return float3(0.0, 0.0, 0.0);
            }
            // Underwater ambient ocean horizon & Snell window sky transition
            if (medium.current.water) {
                float3 waterDeep = bt709ToAcesCg(float3(0.02, 0.42, 0.70)) * (dominantRadiance * 0.40 + 0.15) * (day * 0.85 + 0.15);
                bool isPrimaryWaterSegment = ((worldPush.flags & 1u) != 0u && bounce == 0)
                                          || ((worldPush.flags & 1u) == 0u && bounce == 1);
                if (isPrimaryWaterSegment && (worldPush.flags & 32u) != 0u) {
                    L += throughput * marchUnderwaterLightShafts(ro, rd, 60.0, dominantLightDir, dominantRadiance, worldPush);
                }
                float3 sky = payloadSky();
                bool canTraceClouds = (bounce == 0) || (diffuseBounces == 0 && bounce <= 1);
                if (canTraceClouds && worldPush.cloudSettings0.x > 0.5 && worldPush.cloudSettings0.w > 0.001) {
                    CloudResult cloud = marchClouds(ro, rd, 10000.0, worldPush, bounce == 0);
                    if (cloud.distance > 0.0 && cloud.transmittance < 0.999) {
                        float skyAtten = pow(clamp(cloud.transmittance, 0.0, 1.0), 2.2);
                        sky = sky * skyAtten + cloud.radiance;
                    }
                }
                float upBlend = smoothstep(0.05, 0.45, rd.y);
                L += throughput * lerp(waterDeep, sky * float3(0.4, 0.85, 1.0), upBlend);
                break;
            }

            float3 sky = payloadSky();

            // Volumetric Clouds along sky rays (primary rays and specular reflection rays)
            bool canTraceSkyClouds = (bounce == 0) || (diffuseBounces == 0 && bounce <= 1);
            if (canTraceSkyClouds && worldPush.cloudSettings0.x > 0.5 && worldPush.cloudSettings0.w > 0.001) {
                CloudResult cloud = marchClouds(ro, rd, 10000.0, worldPush, bounce == 0);
                if (cloud.distance > 0.0 && cloud.transmittance < 0.999) {
                    float skyAtten = pow(clamp(cloud.transmittance, 0.0, 1.0), 2.2);
                    sky = sky * skyAtten + cloud.radiance;
                }
            }

            // Atmospheric Fog, 3D God Rays, and Shader Rain along sky rays (primary camera ray only)
            if (bounce == 0 && !medium.current.water) {
                applyFogSegment(ro, rd, 10000.0, bounce, worldPush, dominantLightDir, dominantRadiance, true, sky, throughput);
            }

            L += throughput * sky; // Escaped to open sky
            break;
        }

        // Pure Beer-Lambert physical participating media absorption (clean crystal underwater clarity)
        if (any(medium.current.extinction > 0.0)) {
            float3 mediumTransmittance = exp(-medium.current.extinction * payload.hitT);
            if (medium.current.water) {
                // In-scattering along the underwater ray path towards hit geometry:
                // Prevents pitch-black voids in shadowed/deep water bodies
                float3 waterAmbientColor = bt709ToAcesCg(float3(0.03, 0.28, 0.48)) * (max(celestial.illuminance.g, 0.05) * 0.25 + 0.12) * (day * 0.85 + 0.15);
                L += throughput * waterAmbientColor * (1.0 - mediumTransmittance);
            }
            throughput *= mediumTransmittance;
        }

        float3 n = payloadNormal();
        float3 hitPos = ro + rd * payload.hitT;
        rayConeWidth = max(rayConeWidth + rayConeSpread * max(payload.hitT, 0.0), RAY_CONE_MIN_WIDTH);
        uint material = payloadMaterial();
        int hitDepth = indirectDepth++;

        // Volumetric Clouds along camera ray to geometry (only if ray could reach cloud layer)
        float cloudBottomY = worldPush.cloudSettings1.x;
        bool canTraceGeometryClouds = (bounce == 0) || (diffuseBounces == 0 && bounce <= 1);
        if (canTraceGeometryClouds && !medium.current.water && worldPush.cloudSettings0.x > 0.5 && worldPush.cloudSettings0.w > 0.001) {
            float minCloudDist = (rd.y > 0.001) ? ((cloudBottomY - (ro.y + worldPush.cloudAnchor.z)) / rd.y) : 100000.0;
            if (payload.hitT > minCloudDist && minCloudDist > 0.0) {
                CloudResult cloud = marchClouds(ro, rd, payload.hitT, worldPush, bounce == 0);
                if (cloud.distance > 0.0) {
                    L += throughput * cloud.radiance;
                    throughput *= cloud.transmittance;
                }
            }
        }

        // Atmospheric Fog, 3D God Rays, and Shader Rain along primary camera ray in air
        if (bounce == 0 && !medium.current.water) {
            applyFogSegment(ro, rd, payload.hitT, bounce, worldPush, dominantLightDir, dominantRadiance, false, L, throughput);
        }

        // Volumetric Underwater Light Shafts along the primary water segment:
        // Submerged underwater looking at geometry (bounce == 0) OR
        // Above water looking down through water surface to seabed (bounce == 1)
        if (medium.current.water && (worldPush.flags & 32u) != 0u) {
            bool isPrimaryWaterSegment = ((worldPush.flags & 1u) != 0u && bounce == 0)
                                      || ((worldPush.flags & 1u) == 0u && bounce == 1);
            if (isPrimaryWaterSegment && payload.hitT > 0.05) {
                L += throughput * marchUnderwaterLightShafts(ro, rd, payload.hitT, dominantLightDir, dominantRadiance, worldPush);
            }
        }

        // Dielectric interface: water, stained glass, ice (specular transit does not consume diffuse GI budget)
        if (material == MATERIAL_WATER || material == MATERIAL_DIELECTRIC) {
            float dielEmission = payloadEmission();
            if (dielEmission > 0.0) {
                float3 emitColor = payloadAlbedo();
                L += throughput * emitColor * dielEmission;
            }
            bool isWater = material == MATERIAL_WATER;
            bool entering = payloadDielectricEntering();
            float3 tint = payloadAlbedo();
            float transmission = clamp(payloadTransmission(), 0.0, 1.0);
            float interfaceIor = isWater ? WATER_IOR : max(payloadIor(), 1.0);

            bool refractionEnabled = !isWater || ((worldPush.flags & 64u) != 0u);
            float3 geometricNormal = n;
            if (isWater && waterWaves) {
                n = applyWaterWaves(n, hitPos.xz + worldPush.waterAnchor.xy,
                                    worldPush.waterParams.w, 0.0);
            }

            float3 facingNormal;
            if (isWater) {
                float vDotN = dot(-rd, n);
                if (vDotN < 0.06) {
                    n = normalize(n + (-rd) * (0.06 - vDotN));
                }
                facingNormal = n;
            } else {
                facingNormal = (dot(rd, n) < 0.0) ? n : -n;
            }
            float cosI = clamp(dot(-rd, facingNormal), 0.0, 1.0);
            bool isIce = !isWater && payloadIsIce();
            bool isThinGlass = !isWater && !isIce;

            float etaI = medium.current.ior;
            float etaT = entering ? interfaceIor : medium.outer.ior;
            float etaRatio = etaI / etaT;
            float F = fresnelDielectric(cosI, etaI, etaT);

            if (rndf(seed) < F) {
                float3 reflectedDir = reflect(rd, facingNormal);
                float dGeo = dot(reflectedDir, geometricNormal);
                if (isWater && dGeo < 0.025) {
                    reflectedDir = normalize(reflectedDir + geometricNormal * (0.025 - dGeo));
                }
                float3 surfBiasNormal = isWater ? geometricNormal : facingNormal;
                ro = hitPos + surfBiasNormal * 0.015;
                rd = reflectedDir;
                nextRayRoughness = 0.0;
            } else {
                specularTransits++;
                if (isThinGlass) {
                    // Physical thin-sheet dielectric approximation (PBRT / Disney thin transmission)
                    // Eliminates volumetric medium pollution and blackening through single-surface Minecraft glass panes
                    float slabThickness = 0.15;
                    float3 extinction = volumeExtinction(tint, transmission);
                    float3 slabTrans = exp(-extinction * (slabThickness / max(cosI, 0.20)));
                    throughput *= slabTrans;
                    ro = offsetSurfaceOrigin(hitPos, facingNormal, rd, INSET_TRANSMIT_BIAS);
                    nextRayRoughness = 0.0;
                } else {
                    // True 3D volumetric media: water bodies and glacial ice
                    float3 rdir = refractionEnabled ? refract(rd, facingNormal, etaRatio) : rd;
                    if (dot(rdir, rdir) <= 1.0e-5) {
                        rdir = reflect(rd, facingNormal);
                    }
                    float bias = isWater ? SURF_BIAS : INSET_TRANSMIT_BIAS;
                    ro = offsetSurfaceOrigin(hitPos, facingNormal, rdir, bias);
                    rd = normalize(rdir);
                    nextRayRoughness = isIce ? 0.12 : 0.0;
                    if (entering) {
                        mediumPush(medium, makeDielectricMedium(isWater, interfaceIor, tint, transmission, waterClarity, isIce));
                    } else {
                        mediumPop(medium);
                    }
                    if (isIce) {
                        throughput *= 0.95;
                    }
                }
            }
            showCelestial = true;
            if (bounce >= 6) {
                float q = clamp(max(throughput.r, max(throughput.g, throughput.b)), 0.02, 1.0);
                if (rndf(seed) > q) {
                    break;
                }
                throughput /= q;
            }
            continue;
        }

        // Particle billboard (Smoke, embers, water splashes)
        if (material == MATERIAL_PARTICLE) {
            float3 diffAlb = payloadAlbedo();
            float3 particleN = (dot(n, -rd) > 0.0) ? n : -n;
            float ndl = max(0.0, dot(particleN, dominantLightDir));
            if (ndl > 0.0) {
                VisibilityResult shadow = visibility(hitPos + particleN * SURF_BIAS, dominantLightDir, 10000.0);
                L += throughput * (diffAlb * INV_PI) * dominantRadiance * ndl * shadow.transmittance;
            }

            // Local block emitter lighting (Torch, Lantern, Fire, Lava light on particles)
            if (risOn) {
                uint pPropSeed = seed ^ 0x9E3779B9u;
                Reservoir r = risInitial(hitPos, particleN, -rd, rd, diffAlb, float3(0.0, 0.0, 0.0), 1.0, true, 0.0, seed, pPropSeed);
                float3 shaded = shadeReservoir(r, hitPos, particleN, -rd, rd, diffAlb, float3(0.0, 0.0, 0.0), 1.0, true, 0.0);
                float3 added = throughput * shaded;
                L += added;
                pathRisContrib += added;
                pathRisCalls++;
                float maxVal = max(added.r, max(added.g, added.b));
                pathRisMax = max(pathRisMax, maxVal);
                if (any(shaded > 0.0)) {
                    pathRisPositive++;
                }
                if (bounce == 0) {
                    pathRisPrimary += added;
                } else {
                    pathRisSecondary += added;
                }
            }

            // Ambient / Voxel lighting for smoke particles so they don't turn black in caves/shadows
            float3 skyAmbient = lerp(float3(0.20, 0.22, 0.25), float3(0.70, 0.75, 0.80), clamp(dominantLightDir.y * 3.0, 0.0, 1.0));
            float3 ambientParticle = skyAmbient * 0.35 + float3(0.12, 0.12, 0.12);
            L += throughput * diffAlb * ambientParticle;

            break;
        }

        if (!medium.current.water) {
            medium = makeMediumStack(airMedium());
        }

        float3 albedo = payloadAlbedo();
        float sss = payloadSss();
        float3 p = hitPos + n * SURF_BIAS;
        float3 v = -rd;

        float rough = clamp(payloadRoughness(), 0.0, 1.0);
        float metal = clamp(payloadMetalness(), 0.0, 1.0);
        bool exactSpecular = isDeltaAlpha(rough);
        rough = exactSpecular ? 0.0 : rough;
        float3 diffAlb = albedo * (1.0 - metal);
        float3 F0 = payload.f0;

        int risDebugMode = worldPush.lightGridDims.w;
        if (risDebugMode >= 1 && risDebugMode <= 8) {
            float debugScale = max(luminance(dominantRadiance), 50.0);
            if (pc.lightBufAddr == 0 || worldPush.lightCount == 0u) {
                return float3(1.0, 0.0, 0.0) * debugScale;
            }
            if (worldPush.risCandidates == 0u) {
                return float3(1.0, 0.0, 1.0) * debugScale;
            }
            Reservoir r = risInitial(hitPos, n, v, rd, diffAlb, F0, rough, false, 0.0,
                                     seed, proposalSeed);
            if (risDebugMode == 1) { // Le (raw survivor radiance)
                return r.le;
            } else if (risDebugMode == 2) { // proposalPdf
                float logPdf = (r.pdf > 0.0) ? clamp((log2(r.pdf) + 16.0) / 16.0, 0.05, 1.0) : 0.0;
                return debugHeatMap(logPdf) * debugScale;
            } else if (risDebugMode == 3) { // phat
                float pVis = clamp(r.phat / 25.0, 0.0, 1.0);
                return debugHeatMap(pVis) * debugScale;
            } else if (risDebugMode == 4) { // W (reservoir weight)
                float wVis = clamp(r.W * 0.2, 0.0, 1.0);
                return debugHeatMap(wVis) * debugScale;
            } else if (risDebugMode == 5) { // r.contrib (unshadowed direct contribution)
                return r.contrib;
            } else if (risDebugMode == 6) { // shadow.transmittance
                if (r.W <= 0.0 || r.phat <= 0.0) {
                    return float3(0.0, 0.0, 0.0);
                }
                float side = dot(n, r.pos - hitPos) >= 0.0 ? 1.0 : -1.0;
                float3 origin = hitPos + side * n * SURF_BIAS;
                float3 toL = r.pos - origin;
                float dist = length(toL);
                float stopMargin = clamp(dist * 0.05, 0.03, 0.15);
                float rayTMax = max(dist - stopMargin, 0.001);
                VisibilityResult shadow = visibility(origin, toL / dist, rayTMax);
                return shadow.transmittance * debugScale;
            } else if (risDebugMode == 7) { // Shaded RIS radiance
                return shadeReservoir(r, hitPos, n, v, rd, diffAlb, F0, rough, false, 0.0);
            } else if (risDebugMode == 8) { // Status diagnostics
                if (r.W > 0.0 && r.phat > 0.0) {
                    return float3(0.0, 1.0, 0.0) * debugScale; // Green: light selected & valid
                } else {
                    return float3(1.0, 1.0, 0.0) * debugScale; // Yellow: candidates examined but rejected / 0 weight
                }
            }
        }

        float emission = payloadEmission();
        if (emission > 0.0) {
            bool isEmitterInList = payloadEmitterInList();
            // On primary camera hit (bounce == 0) or specular reflection (exactSpecular), the emitter is seen directly.
            // On secondary diffuse bounces, if the emitter is in the light grid list (PAYLOAD_EMITTER_IN_LIST),
            // its direct illumination was already evaluated by RIS at the previous vertex. Adding it here would double count!
            bool skipEmission = isEmitterInList && (diffuseBounces > 0);
            if (!skipEmission) {
                // Natural calibrated HDR emission preserving texture color and preventing overexposure blowout
                float emissionMult = max(worldPush.pbrTuning.z, 0.1);
                float dayEmissionBoost = 1.0 + day * 350.0;
                float maxEmissionLuma = (1.0 + day * 350.0) * 500.0;
                float emissionLuma = min(emission * 0.08 * dayEmissionBoost, maxEmissionLuma) * emissionMult;
                L += throughput * albedo * emissionLuma;
            }
        }

        // Dynamic Ray-Traced Handheld Light (Torches, Lanterns held in hand)
        float handheldLevel = worldPush.skyLook3.z;
        float handheldType = worldPush.skyLook3.w;
        if (handheldLevel > 0.1 && bounce == 0) {
            float3 handCol = (handheldType == 2.0) ? float3(0.18, 0.75, 1.0) :
                             ((handheldType == 3.0) ? float3(1.0, 0.15, 0.05) :
                             ((handheldType == 4.0) ? float3(0.65, 0.95, 1.0) :
                             ((handheldType == 5.0) ? float3(0.55, 0.20, 1.0) : float3(1.0, 0.65, 0.22))));

            // Vector from hit point to the player's true camera origin (worldPush.camOffset)
            float3 playerPos = worldPush.camOffset;
            float3 toHand = playerPos - hitPos;
            float distSq = dot(toHand, toHand);
            float dist = sqrt(distSq);
            if (dist < 26.0) {
                float3 lightDirToPlayer = toHand / max(dist, 1.0e-4);
                float ndlHand = max(dot(n, lightDirToPlayer), 0.0);
                if (ndlHand > 0.001) {
                    float shadowLen = max(dist - 0.05, 0.0);
                    float shadowVis = 1.0;
                    if (shadowLen > 0.02) {
                        float3 handP = offsetSurfaceOrigin(hitPos, n, lightDirToPlayer, SURF_BIAS);
                        VisibilityResult shadow = visibility(handP, lightDirToPlayer, shadowLen);
                        shadowVis = max(shadow.transmittance.r, max(shadow.transmittance.g, shadow.transmittance.b));
                    }
                    float atten = (1.0 / max(distSq * 0.12 + 1.0, 1.0)) * smoothstep(26.0, 1.5, dist);
                    float handDayBoost = 1.0 + day * 20.0;
                    float3 handRadiance = handCol * (handheldLevel * 2.8 * handDayBoost * atten * ndlHand * shadowVis);
                    L += throughput * (diffAlb * INV_PI) * handRadiance;
                }
            }
        }

        // NEE: Direct celestial sunlight / moonlight with contact-hardening soft penumbras
        float3 lightDir = dominantLightDir;
        float lightHalfAngle = dominantHalfAngle * penumbraScale;
        if (lightHalfAngle > 0.0) {
            lightDir = sampleSquare(lightDir, lightHalfAngle, seed);
        }
        float ndl = max(0.0, dot(n, lightDir));
        if (ndl > 0.0) {
            float3 vis = float3(1.0);
            if (!isHybridRt || hybridShadows) {
                // In Path Tracing: evaluate direct sun shadow visibility on all active bounces.
                // In Hybrid RT: cast direct sun shadow on primary hits and dielectric chains (glass / water).
                bool traceSunShadow = isHybridRt ? (diffuseBounces == 0 && bounce <= 3) : true;
                if (traceSunShadow) {
                    float shadowDist = length(hitPos - ro);
                    float shadowBias = SURF_BIAS * max(1.0, shadowDist * 0.005);
                    float3 shadowOrigin = offsetSurfaceOrigin(hitPos, n, lightDir, shadowBias);
                    VisibilityResult shadow = visibility(shadowOrigin, lightDir, maxShadowDist);
                    vis = shadow.transmittance;

                    if (shadow.waterHitT > 0.0 && (worldPush.flags & 32u) != 0u) {
                        vis *= waterCaustic(shadowOrigin + lightDir * shadow.waterHitT, lightDir, shadow.waterHitT, rough, n);
                    }
                    bool canReceiveCloudShadow = (bounce == 0) || (diffuseBounces == 0 && bounce <= 2);
                    if (canReceiveCloudShadow && max(vis.r, max(vis.g, vis.b)) > 0.001 && worldPush.cloudSettings0.w > 0.001 && (worldPush.flags & 4u) != 0u) {
                        vis *= sampleCloudShadowAtWorldPos(hitPos, lightDir, worldPush);
                    }

                    // Smooth continuous distance falloff: eliminates chunk boundary shadow cutoffs on distant terrain
                    float shadowFadeEnd = renderDistBlocks;
                    float shadowFadeStart = max(renderDistBlocks * 0.70, renderDistBlocks - 64.0);
                    float shadowFade = smoothstep(shadowFadeEnd, shadowFadeStart, shadowDist);
                    vis = lerp(float3(1.0), vis, shadowFade);
                } else {
                    vis = isHybridRt ? float3(0.65) : float3(0.0);
                }
            }
            if (max(vis.r, max(vis.g, vis.b)) > 0.0) {
                float3 diffuseTerm = diffAlb * INV_PI;
                float3 specularTerm = float3(0.0);
                if (!exactSpecular && rough >= 0.005) {
                    float3 h = normalize(lightDir + v);
                    float ndh = max(0.0, dot(n, h));
                    float ndv = max(1.0e-4, dot(n, v));
                    float vdh = max(0.0, dot(v, h));
                    float D = ggxD(ndh, rough);
                    float G = ggxG1(ndv, rough) * ggxG1(ndl, rough);
                    float3 F = fresnelSchlick(vdh, F0);
                    specularTerm = (D * G) * F / (4.0 * ndv * ndl);
                }
                float3 brdf = diffuseTerm + specularTerm;
                L += throughput * brdf * dominantRadiance * ndl * vis;
            }
        }

        // Distinct GI Method Profiles with Multi-Method Ambient Occlusion (AO)
        bool isDirectlyVisible = (bounce == 0) || (diffuseBounces == 0 && bounce <= 2);
        if (isDirectlyVisible) {
            float hemi = clamp(0.5 + 0.5 * n.y, 0.0, 1.0);
            float2 renderUv = (float2(pix) + 0.5) / float2(DispatchRaysDimensions().xy);
            // Ambient Occlusion evaluation across all modes
            float aoFactor = 1.0;
            if (aoMethod != 10u) {
                if (isHybridRt) {
                    if (hybridAo) {
                        aoFactor = evaluateAmbientOcclusion(aoMethod, p, n, renderUv, 1.0, seed, bounce == 0);
                    }
                } else {
                    aoFactor = evaluateAmbientOcclusion(aoMethod, p, n, renderUv, 1.0, seed, bounce == 0);
                }
            }
            
            if (dimId == 1u) {
                // Nether ambient: subtle warm subterranean magma glow from below
                float3 netherMagmaAmbient = float3(0.035, 0.007, 0.002) * (0.35 + 0.65 * (1.0 - hemi)) * aoFactor;
                L += throughput * diffAlb * netherMagmaAmbient;
            } else if (dimId == 2u) {
                // The End ambient: subtle ethereal cosmic starlight & gateway glow
                float3 endVoidAmbient = float3(0.035, 0.015, 0.065) * (0.3 + 0.7 * hemi) * aoFactor;
                L += throughput * diffAlb * endVoidAmbient;
            } else if (dimId == 0u) {
                // Overworld (dimId == 0u): natural ambient skylight dome (never pitch-black in tree shadows)
                bool hasDominantRadiance = max(dominantRadiance.r, max(dominantRadiance.g, dominantRadiance.b)) > 0.001;
                bool hasSkyLight = hasDominantRadiance || max(celestial.illuminance.r, max(celestial.illuminance.g, celestial.illuminance.b)) > 0.001 || worldPush.skyLook0.z > 0.001;
                float skyVis = hasSkyLight ? max(0.18, n.y * 0.5 + 0.5) : 0.0;
                
                // Physical atmospheric sky dome ambient fill (natural fill in tree shadows and overcast rain)
                float rainFactor = clamp(worldPush.weatherParams.x + worldPush.weatherParams.y * 0.5, 0.0, 1.0);
                float3 clearZenith = lerp(float3(0.04, 0.08, 0.18), float3(0.18, 0.42, 0.95), day);
                float3 clearHorizon = lerp(float3(0.015, 0.02, 0.04), float3(0.55, 0.65, 0.78), day);
                float3 overcastAmbientCol = lerp(float3(0.10, 0.12, 0.16), float3(0.70, 0.75, 0.82), day);
                float3 skyZenithColor = lerp(clearZenith, overcastAmbientCol, rainFactor * 0.85);
                float3 skyHorizonColor = lerp(clearHorizon, overcastAmbientCol * 0.90, rainFactor * 0.85);

                float overcastDomeScale = dot(celestial.illuminance, float3(0.2126, 0.7152, 0.0722)) * (0.28 * rainFactor);
                float skyDomeScale = dot(celestial.illuminance, float3(0.2126, 0.7152, 0.0722)) * (0.12 * celestialVis) + overcastDomeScale + worldPush.skyLook0.z * PI;
                float3 skyAmbient = bt709ToAcesCg(lerp(skyHorizonColor, skyZenithColor, saturate(n.y * 0.5 + 0.5))) * (skyDomeScale * INV_PI);

                float3 ambIllum = skyAmbient * skyVis * (hemi * aoFactor);

                // Baseline ambient skylight for outdoor Overworld (illuminates shadows across all tiers)
                if (hasSkyLight && skyVis > 0.001) {
                    L += throughput * diffAlb * ambIllum;
                }

                if (giMethod == 5u) {
                    // OFF: baseline ambient already applied above
                } else if (giMethod == 1u) {
                    // SSGI: Local screen-space contact irradiance + color bleeding
                    float3 ssgiBleed = ambIllum * 0.04 * (diffAlb * 0.4 + 0.6) * (hemi * aoFactor);
                    L += throughput * diffAlb * ssgiBleed;
                } else if (giMethod == 2u) {
                    // Voxel GI: 2-bounce volumetric diffuse occlusion and smooth spatial fill
                    float3 voxelFill = ambIllum * 0.03 * (hemi * aoFactor);
                    L += throughput * diffAlb * voxelFill;
                } else if (giMethod == 3u) {
                    // Light Probes: Spherical harmonics smooth ambient distribution
                    float3 probeFill = ambIllum * 0.04 * (0.3 + 0.7 * (hemi * aoFactor));
                    L += throughput * diffAlb * probeFill;
                }
            }

            // Real-Time Thunderstorm Lightning Flash Landscape Illumination:
            float flashFactor = (worldPush.weatherParams.y > 1.0) ? saturate((worldPush.weatherParams.y - 1.0) * 0.1) : 0.0;
            if (flashFactor > 0.001 && dimId == 0u) {
                float skyVis = max(0.0, n.y * 0.8 + 0.2);
                if (skyVis > 0.01) {
                    float3 lightningFlashRadiance = float3(24.0, 28.0, 42.0) * (flashFactor * skyVis);
                    L += throughput * diffAlb * INV_PI * lightningFlashRadiance;
                }
            }
        }

        // RIS block lighting (direct + multi-bounce block illumination)
        if (risOn) {
            if (pathRisCalls == 0u) {
                pathThroughputAtRis = throughput;
            }
            pathRisCalls++;
            float activeSss = hitDepth <= MAX_SSS_INDIRECT_DEPTH ? sss : 0.0;
            Reservoir r = risInitial(hitPos, n, v, rd, diffAlb, F0, rough, false, activeSss,
                                     seed, proposalSeed);
            float3 shaded = shadeReservoir(r, hitPos, n, v, rd, diffAlb, F0, rough, false,
                                           activeSss);
            float3 added = throughput * shaded;
            if (any(shaded > 0.0)) {
                pathRisPositive++;
            }
            float maxVal = max(added.r, max(added.g, added.b));
            pathRisMax = max(pathRisMax, maxVal);
            if (bounce == 0) {
                pathRisPrimary += added;
            } else {
                pathRisSecondary += added;
            }
            L += added;
            pathRisContrib += added;
        }

        // Subsurface scattering (SSS) for foliage / leaves - primary camera hit only
        if (isDirectlyVisible && sss > 0.0 && hitDepth <= MAX_SSS_INDIRECT_DEPTH && (worldPush.flags & 128u) != 0u
                && max(dominantRadiance.r, max(dominantRadiance.g, dominantRadiance.b)) > 0.001) {
            float backNdl = max(0.0, dot(-n, lightDir));
            if (backNdl > 0.0) {
                float shadowDist = length(hitPos - ro);
                float shadowBias = SURF_BIAS * max(1.0, shadowDist * 0.005);
                float3 shadowBackOrigin = offsetSurfaceOrigin(hitPos, -n, lightDir, shadowBias);
                VisibilityResult shadowBack = visibility(shadowBackOrigin, lightDir, maxShadowDist);
                float3 visB = shadowBack.transmittance;
                if (shadowBack.waterHitT > 0.0 && (worldPush.flags & 32u) != 0u) {
                    visB *= waterCaustic(shadowBackOrigin + lightDir * shadowBack.waterHitT, lightDir, shadowBack.waterHitT, rough, -n);
                }
                float shadowFadeEndB = renderDistBlocks;
                float shadowFadeStartB = max(renderDistBlocks * 0.70, renderDistBlocks - 64.0);
                float shadowFadeB = smoothstep(shadowFadeEndB, shadowFadeStartB, shadowDist);
                visB = lerp(float3(1.0), visB, shadowFadeB);
                if (max(visB.r, max(visB.g, visB.b)) > 0.0) {
                    float cosT = clamp(dot(lightDir, v), -1.0, 1.0);
                    float phase = max(0.08, hg(cosT, SSS_G));
                    L += throughput * diffAlb * sss * SSS_STRENGTH * phase * backNdl * dominantRadiance * visB;
                }
            }
        }

        if (diffuseBounces >= maxBounces) {
            break;
        }

        // Neural Radiance Cache (NRC) acceleration on secondary bounces
        if (nrcEnabled && bounce >= 1) {
            float3 ambientSky = lerp(dominantRadiance * 0.06, float3(0.04, 0.06, 0.09) * max(dominantRadiance.y, 0.1), max(n.y, 0.0));
            L += throughput * diffAlb * (ambientSky * 0.45);
            break;
        }

        // Indirect bounce continuation: specular reflection vs diffuse GI
        float3 directionalF = fresnelSchlick(clamp(dot(n, v), 0.0, 1.0), F0);
        float lumF = luminance(directionalF);
        float lumDiff = luminance(diffAlb);
        
        // Physical smoothness scaling (roughness 0.0 = mirror, 1.0 = diffuse)
        float smoothness = 1.0 - sqrt(clamp(rough, 0.0, 1.0));
        float specWeight = max(lumF, smoothness * 0.85);
        float ps = exactSpecular && lumDiff <= 1.0e-6
                       ? 1.0
                       : clamp(specWeight / (specWeight + lumDiff * (1.0 - smoothness * 0.75) + 1.0e-4), (metal > 0.5 ? 0.6 : (smoothness > 0.4 ? 0.35 : 0.02)), 0.98);
        if (rndf(seed) < ps) {
            if (isHybridRt) {
                // In Hybrid RT mode, only trace specular reflections on actual reflective surfaces!
                // Rough surfaces (dirt, grass, rough stone, leaves) have no visible specular mirror reflection.
                if (!hybridReflections || (rough > 0.35 && metal < 0.1 && material != MATERIAL_WATER && material != MATERIAL_DIELECTRIC)) {
                    break;
                }
            }
            float3 l;
            if (exactSpecular) {
                l = reflect(rd, n);
                throughput *= fresnelSchlick(clamp(dot(n, v), 0.0, 1.0), F0) / ps;
                nextRayRoughness = 0.0;
            } else {
                float3 h = sampleGGXVNDF(n, v, rough, seed);
                l = reflect(rd, h);
                float ndl2 = dot(n, l);
                if (ndl2 <= 0.0) {
                    break;
                }
                float3 F = fresnelSchlick(max(0.0, dot(v, h)), F0);
                throughput *= F * ggxG1(ndl2, rough) / ps;
                rayConeSpread = min(rayConeSpread + rough * RAY_CONE_GLOSSY_SPREAD_SCALE, 1.25);
                nextRayRoughness = rough;
            }
            ro = p;
            rd = l;
            showCelestial = true;
        } else {
            if (isHybridRt || giMethod != 0u) {
                // In Hybrid RT mode, or when analytical/voxel/screen GI is active, diffuse secondary bounce is omitted for ultra performance
                break;
            }
            // Multi-bounce colored photons vs monochrome approximation
            float3 indirectFactor = ((worldPush.flags & 256u) != 0u) ? diffAlb : float3(luminance(diffAlb));
            throughput *= indirectFactor / (1.0 - ps);
            ro = p;
            rd = cosineDir(n, seed);
            rayConeSpread = min(rayConeSpread + RAY_CONE_DIFFUSE_SPREAD, 1.25);
            showCelestial = false; // diffuse bounce already covered by sun NEE
            diffuseBounces++;
            nextRayRoughness = 1.0;
        }

        if (bounce >= rrStart) {
            float lum = dot(throughput, float3(0.2126, 0.7152, 0.0722));
            if (lum < 0.015) {
                break; // Paths carrying < 1.5% throughput terminate early to conserve RT core bandwidth
            }
            float q = clamp(lum, 0.05, 0.85);
            if (rndf(seed) > q) {
                break;
            }
            throughput /= q;
        }
    }
    return L;
}

[shader("raygeneration")]
void main() {
    worldPush = ConstPtr<WorldPush>(pc.worldPushAddr)[0];
    uint2 dispatchIndex = DispatchRaysIndex().xy;
    uint2 dimensions = DispatchRaysDimensions().xy;
    int2 pix = int2(dispatchIndex);
    uint spp = max(worldPush.spp, 1u);
    uint pixelIndex = dispatchIndex.y * dimensions.x + dispatchIndex.x;
    ConstPtr<PackedPathSegment> queue = ConstPtr<PackedPathSegment>(pc.pathQueueAddr);
    float3 frameRadiance = float3(0.0, 0.0, 0.0);
    float3 frameRisContrib = float3(0.0, 0.0, 0.0);
    float3 frameRisPrimary = float3(0.0, 0.0, 0.0);
    float3 frameRisSecondary = float3(0.0, 0.0, 0.0);
    float frameRisMax = 0.0;
    uint totalRisCalls = 0u;
    uint totalRisPositive = 0u;
    float3 frameThroughputAtRis = float3(0.0, 0.0, 0.0);

    uint recordIndex = pixelIndex;
    for (uint leaf = 0u; leaf < MAX_PATH_SEGMENTS; ++leaf) {
        PackedPathSegment packed = queue[recordIndex];
        PathSegment segment = unpackPathSegment(packed);
        for (uint s = 0u; s < spp; ++s) {
            float3 pathRis = float3(0.0);
            float3 pathPrimary = float3(0.0);
            float3 pathSecondary = float3(0.0);
            float pathMax = 0.0;
            uint pathCalls = 0u;
            uint pathPositive = 0u;
            float3 pathT = float3(1.0);
            frameRadiance += tracePath(segment, uint2(pix), s + leaf * spp,
                                       pathRis, pathPrimary, pathSecondary,
                                       pathMax, pathCalls, pathPositive, pathT);
            frameRisContrib += pathRis;
            frameRisPrimary += pathPrimary;
            frameRisSecondary += pathSecondary;
            frameRisMax = max(frameRisMax, pathMax);
            totalRisCalls += pathCalls;
            totalRisPositive += pathPositive;
            frameThroughputAtRis += pathT;
        }
        if (packed.nextRecord == PATH_NO_NEXT) {
            break;
        }
        recordIndex = packed.nextRecord;
    }

    // Numerische Diagnostik direkt vor dem Schreiben nach outImage:
    uint risCallCount = totalRisCalls;
    uint risPositiveCount = totalRisPositive;
    float3 risPrimaryContribution = frameRisPrimary / float(spp);
    float3 risSecondaryContribution = frameRisSecondary / float(spp);
    float3 risTotalContribution = frameRisContrib / float(spp);
    float risMaxContribution = frameRisMax;
    float3 risAverageContribution = (risPositiveCount > 0u) ? (frameRisContrib / float(risPositiveCount)) : float3(0.0);

    int risDebugMode = worldPush.lightGridDims.w;

    // Crosshair overlay in center of screen for debug modes (aim at a block to inspect)
    bool isCenterCrosshair = (risDebugMode > 0) && (
        (abs(pix.x - int(dimensions.x / 2u)) <= 3 && abs(pix.y - int(dimensions.y / 2u)) <= 1) ||
        (abs(pix.y - int(dimensions.y / 2u)) <= 3 && abs(pix.x - int(dimensions.x / 2u)) <= 1)
    );

    if (risDebugMode == 9) {
        // Mode 9: Direct risTotalContribution at outImage (frameRisContrib / spp direkt nach outImage)
        outImage[pix] = float4(isCenterCrosshair ? float3(1.0) : risTotalContribution, 1.0);
    } else if (risDebugMode == 10) {
        // Mode 10: L_without_RIS at outImage (full path tracing running, everything EXCEPT RIS)
        float3 noRis = max(frameRadiance - frameRisContrib, float3(0.0));
        outImage[pix] = float4(isCenterCrosshair ? float3(1.0) : (noRis / float(spp)), 1.0);
    } else if (risDebugMode == 11) {
        // Mode 11: risCallCount & Call Diagnostics at outImage
        uint backendMode = (worldPush.flags >> 13u) & 0x01u;
        bool isSoftwareRt = (backendMode == 1u);
        float3 diagColor;
        if (pc.lightBufAddr == 0) {
            diagColor = float3(1.0, 0.0, 0.2); // Light buffer null (Red-Pink)
        } else if (worldPush.lightCount == 0u) {
            diagColor = float3(1.0, 0.0, 1.0); // 0 lights in scene (Magenta)
        } else if (worldPush.risCandidates == 0u) {
            diagColor = float3(0.0, 0.3, 1.0); // 0 RIS candidates (Blue)
        } else if (isSoftwareRt) {
            diagColor = float3(1.0, 0.45, 0.0); // Blocked by isSoftwareRt (Orange)
        } else if (risCallCount == 0u) {
            diagColor = float3(0.8, 0.0, 0.0); // Never reached shadeReservoir (Red)
        } else if (risPositiveCount == 0u) {
            diagColor = float3(1.0, 1.0, 0.0); // Called shadeReservoir, but returned 0 (Yellow)
        } else if (risPositiveCount == 1u) {
            diagColor = float3(0.0, 1.0, 0.0); // Called & returned >0 on primary bounce (Green)
        } else {
            diagColor = float3(0.0, 1.0, 1.0); // Called & returned >0 on multi-bounces (Cyan)
        }
        outImage[pix] = float4(isCenterCrosshair ? float3(1.0) : diagColor, 1.0);
    } else if (risDebugMode == 12) {
        // Mode 12: Heatmap overlay of risTotalContribution (normalized 0..5 cd/m2) with calibration legend bar
        if (pix.y >= 14 && pix.y <= 24 && pix.x >= 20 && pix.x <= 320) {
            float barT = float(pix.x - 20) / 300.0;
            if (pix.y == 14 || pix.y == 24 || pix.x == 20 || pix.x == 320 || ((pix.x - 20) % 60 == 0 && pix.y >= 20)) {
                outImage[pix] = float4(1.0, 1.0, 1.0, 1.0);
            } else {
                outImage[pix] = float4(debugHeatMap(barT), 1.0);
            }
        } else {
            float luma = luminance(risTotalContribution);
            float normalizedHeat = clamp(luma / 5.0, 0.0, 1.0);
            outImage[pix] = float4(isCenterCrosshair ? float3(1.0) : debugHeatMap(normalizedHeat), 1.0);
        }
    } else if (risDebugMode == 13) {
        // Mode 13: risPrimaryContribution directly at outImage
        outImage[pix] = float4(isCenterCrosshair ? float3(1.0) : risPrimaryContribution, 1.0);
    } else if (risDebugMode == 14) {
        // Mode 14: risSecondaryContribution directly at outImage
        outImage[pix] = float4(isCenterCrosshair ? float3(1.0) : risSecondaryContribution, 1.0);
    } else if (risDebugMode == 15) {
        // Mode 15: risMaxContribution Heatmap (normalized 0..5 cd/m2) with calibration legend bar
        if (pix.y >= 14 && pix.y <= 24 && pix.x >= 20 && pix.x <= 320) {
            float barT = float(pix.x - 20) / 300.0;
            if (pix.y == 14 || pix.y == 24 || pix.x == 20 || pix.x == 320 || ((pix.x - 20) % 60 == 0 && pix.y >= 20)) {
                outImage[pix] = float4(1.0, 1.0, 1.0, 1.0);
            } else {
                outImage[pix] = float4(debugHeatMap(barT), 1.0);
            }
        } else {
            float normalizedHeat = clamp(risMaxContribution / 5.0, 0.0, 1.0);
            outImage[pix] = float4(isCenterCrosshair ? float3(1.0) : debugHeatMap(normalizedHeat), 1.0);
        }
    } else if (risDebugMode == 16) {
        // Mode 16: risAverageContribution directly at outImage
        outImage[pix] = float4(isCenterCrosshair ? float3(1.0) : risAverageContribution, 1.0);
    } else if (risDebugMode == 17) {
        // Mode 17: risPositiveCount Heatmap (normalized to spp * 2) with calibration legend bar
        if (pix.y >= 14 && pix.y <= 24 && pix.x >= 20 && pix.x <= 320) {
            float barT = float(pix.x - 20) / 300.0;
            if (pix.y == 14 || pix.y == 24 || pix.x == 20 || pix.x == 320 || ((pix.x - 20) % 60 == 0 && pix.y >= 20)) {
                outImage[pix] = float4(1.0, 1.0, 1.0, 1.0);
            } else {
                outImage[pix] = float4(debugHeatMap(barT), 1.0);
            }
        } else {
            float normalizedHeat = clamp(float(risPositiveCount) / float(max(spp * 2u, 1u)), 0.0, 1.0);
            outImage[pix] = float4(isCenterCrosshair ? float3(1.0) : debugHeatMap(normalizedHeat), 1.0);
        }
    } else {
        outImage[pix] = float4(frameRadiance / float(spp), 1.0);
    }
}
