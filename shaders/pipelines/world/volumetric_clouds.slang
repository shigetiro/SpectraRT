// =============================================================================
// SpectraRT Volumetric Clouds (Realistic Atmospheric Lighting & Deep Translucency)
// Mode 1: High-Fidelity Hierarchical Cumulus with Subsurface Scattering & Golden Hour
// Mode 2: SEUS PTGI 3D Voxel Clouds (True 3D Minecraft Cubic Blocks)
// =============================================================================
module volumetric_clouds;

import world_common;
import world_core;
import math;
import sky;
import bindings;

public struct CloudLayer {
    public float3 radiance;
    public float transmittance;
    public float distance;
};

public static const int CLOUD_LAYER_MAX = 4;

public struct CloudResult {
    public float distance;
    public CloudLayer layers[CLOUD_LAYER_MAX];
    public uint layerCount;
    public float3 radiance;
    public float transmittance;
};

public static const float CLOUD_PI           = 3.14159265359;
public static const float CLOUD_MAX_DISTANCE = 16000.0;
public static const float CLOUD_EARTH_RADIUS = 6371000.0;

// -----------------------------------------------------------------------------
// Math & Noise Primitives
// -----------------------------------------------------------------------------
float remap(float x, float low1, float high1, float low2, float high2) {
    float t = clamp((x - low1) / max(high1 - low1, 1.0e-4), 0.0, 1.0);
    return low2 + t * (high2 - low2);
}

float cloudHash13(float3 p3) {
    p3 = frac(p3 * 0.1031);
    p3 += dot(p3, p3.zyx + 31.32);
    return frac((p3.x + p3.y) * p3.z);
}

float cloudHash12(float2 p) {
    float3 p3 = frac(float3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return frac((p3.x + p3.y) * p3.z);
}

// Jorge Jimenez Interleaved Gradient Noise (IGN) with temporal Bayer offset
float cloudIGN(uint2 pix, uint frameIndex) {
    float3 magic = float3(0.06711056, 0.00583715, 52.9829189);
    float2 p = float2(pix) + float2(float((frameIndex * 3u) % 16u) * 0.754877666, float((frameIndex * 5u) % 16u) * 0.56984029);
    return frac(magic.z * frac(dot(p, magic.xy)));
}

public float cloudNoise2D(float2 p) {
    float2 i = floor(p);
    float2 f = frac(p);
    float2 u = f * f * (3.0 - 2.0 * f);

    float a = cloudHash12(i + float2(0.0, 0.0));
    float b = cloudHash12(i + float2(1.0, 0.0));
    float c = cloudHash12(i + float2(0.0, 1.0));
    float d = cloudHash12(i + float2(1.0, 1.0));

    return lerp(lerp(a, b, u.x), lerp(c, d, u.x), u.y);
}

float2 cloudCurlNoise2D(float2 p) {
    const float eps = 0.35;
    float n1 = cloudNoise2D(p + float2(0.0, eps));
    float n2 = cloudNoise2D(p - float2(0.0, eps));
    float n3 = cloudNoise2D(p + float2(eps, 0.0));
    float n4 = cloudNoise2D(p - float2(eps, 0.0));
    float dx = (n3 - n4) / (2.0 * eps);
    float dy = (n1 - n2) / (2.0 * eps);
    return float2(dy, -dx);
}

float cloudNoise3D(float3 p) {
    float3 i = floor(p);
    float3 f = frac(p);
    float2 u = f.xy * f.xy * (3.0 - 2.0 * f.xy);

    float n000 = cloudHash13(i + float3(0.0, 0.0, 0.0));
    float n100 = cloudHash13(i + float3(1.0, 0.0, 0.0));
    float n010 = cloudHash13(i + float3(0.0, 1.0, 0.0));
    float n110 = cloudHash13(i + float3(1.0, 1.0, 0.0));
    float n001 = cloudHash13(i + float3(0.0, 0.0, 1.0));
    float n101 = cloudHash13(i + float3(1.0, 0.0, 1.0));
    float n011 = cloudHash13(i + float3(0.0, 1.0, 1.0));
    float n111 = cloudHash13(i + float3(1.0, 1.0, 1.0));

    float x00 = lerp(n000, n100, u.x);
    float x10 = lerp(n010, n110, u.x);
    float x01 = lerp(n001, n101, u.x);
    float x11 = lerp(n011, n111, u.x);

    float z_u = f.z * f.z * (3.0 - 2.0 * f.z);
    return lerp(lerp(x00, x10, u.y), lerp(x01, x11, u.y), z_u);
}

float3 cloudHash33(float3 p3) {
    p3 = frac(p3 * float3(0.1031, 0.1030, 0.0973));
    p3 += dot(p3, p3.yxz + 33.33);
    return frac((p3.xxy + p3.yxx) * p3.zyx);
}

float cloudWorley8(float3 p) {
    float3 id = floor(p);
    float3 fd = frac(p);
    float3 stepDir = step(0.5, fd);
    float3 baseCell = id + stepDir - 1.0;
    float minDist = 1.0;

    for (int z = 0; z <= 1; z++) {
        for (int y = 0; y <= 1; y++) {
            for (int x = 0; x <= 1; x++) {
                float3 cell = baseCell + float3(float(x), float(y), float(z));
                float3 r = cloudHash33(cell);
                float3 diff = cell + r - p;
                minDist = min(minDist, dot(diff, diff));
            }
        }
    }
    return clamp(1.0 - sqrt(minDist), 0.0, 1.0);
}

float cloudWorley3D(float3 p) {
    return cloudWorley8(p);
}

// Multi-Octave Perlin-Worley 3D Synthesizer with crisp edge preservation
float perlinWorleyNoise3D(float3 p) {
    float perlin = cloudNoise3D(p);
    float worley0 = cloudWorley8(p * 1.5);
    float worley1 = cloudWorley8(p * 3.0 + float3(11.3, -7.1, 19.4));
    float worleyFBM = worley0 * 0.70 + worley1 * 0.30;
    return remap(perlin, 1.0 - worleyFBM, 1.0, 0.0, 1.0);
}

// -----------------------------------------------------------------------------
// Henyey-Greenstein Dual-Lobe Phase Function (Silver & Golden Lining)
// -----------------------------------------------------------------------------
float hgPhase(float cosTheta, float g) {
    float g2 = g * g;
    return (1.0 - g2) / (4.0 * CLOUD_PI * pow(max(1.0 + g2 - 2.0 * g * cosTheta, 1.0e-3), 1.5));
}

float photonDualLobePhase(float cosTheta) {
    // Strong forward Mie peak (g=0.86) for crisp, brilliant silver rims around the sun
    float forwardPeak = hgPhase(cosTheta, 0.86);
    // Secondary forward lobe (g=0.52) for broad forward daylight scattering
    float forwardBroad = hgPhase(cosTheta, 0.52);
    // Backward retro-reflection lobe (g=-0.22) for bright crowns when looking away from the sun
    float backwardLobe = hgPhase(cosTheta, -0.22);
    return 0.50 * forwardPeak + 0.35 * forwardBroad + 0.15 * backwardLobe;
}

// -----------------------------------------------------------------------------
// Planetary Curved Ray-Slab Boundary Intersection (Reaches 16km Horizon)
// -----------------------------------------------------------------------------
float solveAltitudeT(float y0, float dy, float Y, float R) {
    float h = Y - y0;
    float disc = dy * dy + (2.0 * h) / R;
    if (disc < 0.0) return -1.0;
    float denom = dy + sqrt(disc);
    if (abs(denom) < 1.0e-6) return -1.0;
    return (2.0 * h) / denom;
}

bool intersectCloudSlab(float3 rayOrigin, float3 rayDir, float bottomY, float topY,
                        float maxDist, out float t0, out float t1) {
    t0 = 0.0;
    t1 = maxDist;

    float dy = rayDir.y;
    float y0 = rayOrigin.y;

    if (y0 < bottomY && dy <= 0.001) return false;

    float ta = solveAltitudeT(y0, dy, bottomY, CLOUD_EARTH_RADIUS);
    float tb = solveAltitudeT(y0, dy, topY, CLOUD_EARTH_RADIUS);

    if (ta < 0.0 && tb < 0.0) return false;

    float tMin = (ta >= 0.0 && tb >= 0.0) ? min(ta, tb) : max(ta, tb);
    float tMax = max(ta, tb);

    t0 = max(0.0, tMin);
    t1 = min(maxDist, tMax);

    if (y0 >= bottomY && y0 <= topY) {
        t0 = 0.0;
        t1 = min(maxDist, max(0.0, tb));
    }

    return (t0 < t1);
}

// -----------------------------------------------------------------------------
// Procedural Wind Dynamics & Divergence-Free 3D Atmospheric Curl Turbulence
// -----------------------------------------------------------------------------
public struct CloudWindState {
    public float2 macro;      // Large formations drift slowly
    public float2 meso;       // Medium structures drift slightly faster + gentle cross-wind
    public float2 micro;      // Small details / erosion drift fastest
    public float  time;       // Continuous simulation time (seconds)
    public float  morphMacro; // 4D time coordinate for continuous macro Worley evolution
    public float  morphMeso;  // 4D time coordinate for continuous meso Worley evolution
    public float  morphMicro; // 4D time coordinate for continuous micro Worley evolution
};

public CloudWindState computeCloudWind(WorldPush pc) {
    CloudWindState w;
    w.time = pc.cloudAnchor.w;
    float baseSpeed = 3.5;
    float rain = clamp(pc.weatherParams.x, 0.0, 1.0);

    // Natural diagonal atmospheric wind heading (~33 degrees)
    float windAngle = 0.58;
    float2 windDir = normalize(float2(cos(windAngle), sin(windAngle)));
    float2 crossDir = float2(-windDir.y, windDir.x);

    // Multi-scale drift:
    // Large formations move slowly, medium structures drift faster, fine details move fastest
    w.macro = windDir * (w.time * baseSpeed * 0.55);
    w.meso  = windDir * (w.time * baseSpeed * 0.80) + crossDir * (sin(w.time * 0.016) * 16.0);
    w.micro = windDir * (w.time * baseSpeed * 1.10) + crossDir * (cos(w.time * 0.028) * 24.0);

    // 4D space-time evolution coordinates:
    // Worley cells continuously evolve through 3D/4D space, causing organic expansion, contraction, merging, and dissipation
    w.morphMacro = 0.25 + w.time * 0.0042;
    w.morphMeso  = 0.75 + w.time * 0.0095;
    w.morphMicro = 1.25 + w.time * 0.0210;

    return w;
}

// Exact divergence-free 3D turbulent displacement field (nabla . u == 0)
// Preserves natural cloud contours without wavy scalloped edge distortion
float3 sampleAtmospheric3DCurl(float3 p, float t) {
    float3 k1 = float3(0.0016, 0.0022, 0.0014);
    float3 a1 = float3(0.0, 1.0, 0.0);
    float3 dir1 = cross(a1, normalize(k1));
    float phase1 = dot(p, k1) - t * 0.045;
    float3 v1 = dir1 * (sin(phase1) * 8.0);

    float3 k2 = float3(-0.0031, 0.0018, 0.0038);
    float3 a2 = float3(1.0, 0.0, -0.5);
    float3 dir2 = cross(normalize(a2), normalize(k2));
    float phase2 = dot(p, k2) - t * 0.085;
    float3 v2 = dir2 * (sin(phase2) * 4.5);

    float3 k3 = float3(0.0072, -0.0055, -0.0068);
    float3 a3 = float3(0.0, 0.0, 1.0);
    float3 dir3 = cross(a3, normalize(k3));
    float phase3 = dot(p, k3) - t * 0.15;
    float3 v3 = dir3 * (sin(phase3) * 2.0);

    return v1 + v2 + v3;
}

// -----------------------------------------------------------------------------
// 1. CONVECTIVE CUMULUS: 6 Overlapping Volumetric Structural Depth Layers
// -----------------------------------------------------------------------------
float cumulusCloudDensity(float3 absWorldPos, float bottomY, float topY,
                          float macroMask, float mesoMask, float microMask,
                          float densityScale, CloudWindState wind, float fluffiness) {
    float3 curlTurb = sampleAtmospheric3DCurl(absWorldPos, wind.time);
    float3 pTurb = absWorldPos + curlTurb;

    float2 advectedXZMacro = pTurb.xz + wind.macro * 0.25;
    float2 advectedXZMeso  = pTurb.xz + wind.meso  * 0.25;
    float2 advectedXZMicro = pTurb.xz + wind.micro * 0.25;

    // Undulating LCL base altitude (Layer 6 organic undulation)
    float baseNoise = cloudNoise2D(advectedXZMacro * 0.0022 + float2(13.7, -9.1) + float2(wind.time * 0.008, 0.0)) * 20.0 - 10.0;
    float localBottomY = bottomY + baseNoise;
    float layerThickness = max(topY - bottomY, 50.0);
    float localTopY = localBottomY + layerThickness;
    float h = (pTurb.y - localBottomY) / layerThickness;
    if (h <= -0.05 || h >= 1.25) return 0.0;

    float knuckleContrast = 0.85 + 0.55 * fluffiness;

    // Multi-octave convective cauliflower billows across 3D space with thermal boiling updrafts
    float boilTime = wind.time * 0.038;
    float3 convectiveOffset = float3(
        sin(boilTime * 1.1 + pTurb.y * 0.012) * 0.16,
        boilTime * 0.22,
        cos(boilTime * 0.9 + pTurb.y * 0.012) * 0.16
    );
    float2 billowCurl = cloudCurlNoise2D(advectedXZMeso * 0.008) * 6.0;
    float3 pBillow = float3((advectedXZMeso.x + billowCurl.x) * 0.022,
                            (pTurb.y - localBottomY) * 0.032,
                            (advectedXZMeso.y + billowCurl.y) * 0.022) + convectiveOffset;
    float b0 = cloudWorley8(pBillow);
    float b1 = cloudWorley8(pBillow * 2.3 + float3(7.3, -4.1, 11.2) + convectiveOffset * 0.8);
    float b2 = cloudWorley8(pBillow * 5.2 + float3(-13.1, 9.7, 5.4) + convectiveOffset * 1.4);
    float rawCauliflower = b0 * 0.48 + b1 * 0.34 + b2 * 0.18;
    float cauliflower = clamp(pow(clamp(remap(rawCauliflower, 0.12, 0.88, 0.0, 1.0), 0.0, 1.0), knuckleContrast), 0.0, 1.0);

    // Layer 6: Underside / Lower Volume (Dense, horizontally extended, soft shaded underside)
    float l6Profile = smoothstep(-0.04, 0.04, h) * smoothstep(0.38, 0.14, h);
    float l6Spread = 1.0 + 0.30 * (1.0 - clamp(h * 3.0, 0.0, 1.0));
    float3 pL6 = float3(advectedXZMacro * 0.0055 * l6Spread, (pTurb.y - localBottomY) * 0.010) + float3(0.0, 0.0, wind.morphMacro * 0.6);
    float l6Noise = cloudNoise3D(pL6);
    float l6Density = l6Profile * smoothstep(0.28, 0.68, l6Noise) * 1.35;

    // Layer 3: Main Cloud Body (Convective spheres modulated by cauliflower knuckles)
    float l3Profile = smoothstep(0.08, 0.25, h) * smoothstep(0.95, 0.65, h);
    float3 pBody = float3(advectedXZMacro * 0.012, (pTurb.y - localBottomY) * 0.018) + float3(0.0, wind.time * 0.004, wind.morphMacro);
    float bodyWorley = cloudWorley8(pBody);
    float bodyPerlin = cloudNoise3D(pBody * 0.85 + float3(4.1, -8.3, 11.7) + float3(0.0, 0.0, wind.time * 0.006));
    float l3Shape = clamp(remap(bodyPerlin, (1.0 - (bodyWorley * 0.55 + cauliflower * 0.45)) * 0.35, 1.0, 0.0, 1.0), 0.0, 1.0);
    float l3Density = l3Profile * smoothstep(0.25, 0.65, l3Shape) * (1.25 + 0.35 * cauliflower);

    // Layer 4: Upper Illuminated Lobes (Multi-octave cauliflower convolutions bubbling upward)
    float l4Profile = smoothstep(0.30, 0.55, h) * smoothstep(1.22, 0.80, h);
    float l4Density = l4Profile * cauliflower * 1.75;

    // Layer 5: Cloud Surface Crevices & Billow Interstices
    // Preserves solid continuous core in the cloud center without punching hollow holes
    float combinedMass = max(l6Density, max(l3Density, l4Density));
    float creviceDepth = (1.0 - cauliflower) * 0.12 * smoothstep(0.35, 0.85, h);
    float erodedMass = max(0.0, combinedMass - creviceDepth);
    float primaryDensity = erodedMass * macroMask;

    // Layer 2: Background Meso Cloud Formations (Full 3D cauliflower lobes for secondary clouds)
    float l2Profile = smoothstep(0.04, 0.22, h) * smoothstep(1.05, 0.65, h);
    float3 pMeso = float3((advectedXZMeso.x - billowCurl.y) * 0.018, (pTurb.y - localBottomY) * 0.026, (advectedXZMeso.y + billowCurl.x) * 0.018) + float3(0.0, 0.0, wind.morphMeso);
    float mb0 = cloudWorley8(pMeso);
    float mb1 = cloudWorley8(pMeso * 2.2 + float3(-5.3, 8.1, 14.7) + float3(0.0, 0.0, wind.morphMeso * 1.5));
    float mesoCauli = clamp(pow(clamp(remap(mb0 * 0.65 + mb1 * 0.35, 0.15, 0.85, 0.0, 1.0), 0.0, 1.0), knuckleContrast * 0.95), 0.0, 1.0);
    float l2Perlin = cloudNoise3D(pMeso * 0.65 + float3(18.2, -7.4, 3.9) + float3(0.0, 0.0, wind.time * 0.008));
    float l2Shape = clamp(remap(l2Perlin, (1.0 - mesoCauli) * 0.35, 1.0, 0.0, 1.0), 0.0, 1.0);
    float l2Density = mesoMask * l2Profile * smoothstep(0.28, 0.68, l2Shape) * (1.30 * mesoCauli + 0.25);

    // Layer 1: Distant Micro Cloud Formations (Crisp, puffy detached cumulus humilis)
    float l1Profile = smoothstep(0.06, 0.25, h) * smoothstep(0.85, 0.55, h);
    float3 pMicro = float3(advectedXZMicro * 0.032, (pTurb.y - localBottomY) * 0.040) + float3(0.0, 0.0, wind.morphMicro);
    float microWorley = cloudWorley8(pMicro);
    float microCauli = clamp(pow(microWorley, knuckleContrast * 0.85), 0.0, 1.0);
    float l1Perlin = cloudNoise3D(pMicro * 0.7 + float3(-12.4, 25.1, 9.8) + float3(0.0, 0.0, wind.time * 0.014));
    float l1Shape = clamp(remap(l1Perlin, (1.0 - microCauli) * 0.35, 1.0, 0.0, 1.0), 0.0, 1.0);
    float l1Density = microMask * l1Profile * smoothstep(0.30, 0.68, l1Shape) * (1.10 * microCauli + 0.20);

    // Blend all 6 volumetric structures into one continuous 3D cloud field
    float d = max(primaryDensity, max(l2Density, l1Density));
    if (d <= 0.001) return 0.0;

    // High-frequency subtle edge erosion (vapor fringes dissolving and re-condensing in shear winds)
    float erosionNoise = cloudNoise3D(float3(advectedXZMicro * 0.055, wind.time * 0.035));
    float edgeFringe = smoothstep(0.005, 0.25, d) * (1.0 - smoothstep(0.25, 0.65, d));
    d = max(0.0, d - erosionNoise * 0.08 * edgeFringe);
    if (d <= 0.001) return 0.0;

    float solidCore = pow(clamp(d, 0.0, 1.0), lerp(1.30, 1.05, clamp((fluffiness - 1.0) * 0.25 + 0.25, 0.0, 1.0)));
    return solidCore * densityScale * 7.5;
}

// -----------------------------------------------------------------------------
// Cirrus: High-Altitude Wispy Ice Crystal Filaments & Cloud Veil (3D Volumetric)
// -----------------------------------------------------------------------------
float cirrusCloudDensity(float3 absWorldPos, float cirrusBase, float cirrusTop, float coverage,
                         float densityScale, CloudWindState wind) {
    float h = (absWorldPos.y - cirrusBase) / (cirrusTop - cirrusBase);
    if (h <= 0.0 || h >= 1.0) return 0.0;
    float profile = 4.0 * h * (1.0 - h);

    float2 p = (absWorldPos.xz + wind.micro * 0.65) * 0.00060;
    float2 curl = cloudCurlNoise2D(p * 2.6 + float2(wind.time * 0.003, 0.0));
    float cirrusNoise = cloudNoise2D(p * 2.2 + curl * 0.28 + float2(0.0, wind.time * 0.002));
    float filaments = pow(abs(cloudNoise2D(p * 6.5 + curl * 0.45 + float2(wind.time * 0.005, 0.0)) * 2.0 - 1.0), 1.3);

    float veil = smoothstep(0.35, 0.76, cirrusNoise * 0.55 + filaments * 0.45);
    if (veil <= 0.001) return 0.0;

    float d = veil * profile * clamp(coverage * 1.35, 0.20, 1.0);
    return d * densityScale * 0.85;
}

// -----------------------------------------------------------------------------
// Noctilucent: Mesospheric Polar Night Clouds (Luminous High Altitude at Night)
// -----------------------------------------------------------------------------
float noctilucentCloudDensity(float3 absWorldPos, float noctBase, float noctTop, float coverage,
                              float densityScale, CloudWindState wind, float nightFactor) {
    float h = (absWorldPos.y - noctBase) / (noctTop - noctBase);
    if (h <= 0.0 || h >= 1.0) return 0.0;
    float profile = 4.0 * h * (1.0 - h) * nightFactor;

    float2 p = (absWorldPos.xz + wind.macro * 0.50) * 0.0018;
    float n0 = cloudNoise2D(p * 3.5 + float2(wind.time * 0.004, 0.0));
    float n1 = cloudNoise2D(p * 7.0 + float2(8.3, -5.1) + float2(0.0, wind.time * 0.006));
    return smoothstep(0.48, 0.80, n0 * 0.65 + n1 * 0.35) * profile * densityScale * 1.8;
}

// -----------------------------------------------------------------------------
// Combined Cloud Density Evaluator (Hierarchical Cellular Clusters + 6 Layers)
// -----------------------------------------------------------------------------
float sampleMultiLayerCloudDensity(float3 absWorldPos, float bottomY, float baseThickness, float coverage,
                                   float densityScale, CloudWindState wind, uint frameIndex, float nightFactor, float mistIntensity, float fluffiness) {
    if (coverage <= 0.01) return 0.0;

    float y = absWorldPos.y;
    float cumulusTop = bottomY + baseThickness;
    float noctBase = cumulusTop + 20.0;
    float noctTop = noctBase + 25.0;

    float maxActiveY = (nightFactor > 0.05) ? noctTop : (cumulusTop + 15.0);
    if (y < bottomY - 20.0 || y > maxActiveY) return 0.0;

    float3 curlTurb = sampleAtmospheric3DCurl(absWorldPos, wind.time);
    float3 pTurb = absWorldPos + curlTurb;

    float2 advectedXZMacro = pTurb.xz + wind.macro * 0.25;
    float2 advectedXZMeso  = pTurb.xz + wind.meso  * 0.25;
    float2 advectedXZMicro = pTurb.xz + wind.micro * 0.25;

    // 1. Hierarchical Voronoi Cellular Clustering (50-70% open blue sky)
    if (y <= cumulusTop + 15.0) {
        // Macro Formations (Large Towers, cell size ~ 1400m):
        float2 macroCellUV = advectedXZMacro * 0.00070;
        float2 macroCurl = cloudCurlNoise2D(macroCellUV * 2.2) * 0.25;
        float macroWorleyRaw = cloudWorley8(float3(macroCellUV + macroCurl, wind.morphMacro));
        float macroWorley = clamp(remap(macroWorleyRaw, 0.12, 0.78, 0.0, 1.0), 0.0, 1.0);
        float macroWeather = cloudNoise3D(float3(macroCellUV * 1.4 + float2(17.3, -29.1), wind.time * 0.0035));
        float macroFormation = macroWorley * (0.60 + 0.40 * macroWeather);

        // Linear, responsive coverage threshold
        float macroThresh = 1.0 - clamp(coverage, 0.05, 0.95);
        float macroMask = smoothstep(macroThresh - 0.10, min(macroThresh + 0.12, 1.0), macroFormation);

        // Meso Formations (Medium Secondary Formations, cell size ~ 550m):
        float2 mesoCellUV = advectedXZMeso * 0.0018;
        float2 mesoCurl = cloudCurlNoise2D(mesoCellUV * 1.8) * 0.20;
        float mesoWorleyRaw = cloudWorley8(float3(mesoCellUV + mesoCurl + float2(43.1, -19.4), wind.morphMeso));
        float mesoWorley = clamp(remap(mesoWorleyRaw, 0.12, 0.78, 0.0, 1.0), 0.0, 1.0);
        float mesoWeather = cloudNoise3D(float3(mesoCellUV * 1.8 + float2(-11.5, 33.7), wind.time * 0.0075));
        float mesoFormation = mesoWorley * (0.55 + 0.45 * mesoWeather);
        float mesoThresh = 1.0 - clamp(coverage * 0.92, 0.05, 0.95);
        float mesoMask = smoothstep(mesoThresh - 0.10, min(mesoThresh + 0.12, 1.0), mesoFormation);

        // Micro Formations (Small Detached Cloud Puffs, cell size ~ 250m):
        float2 microCellUV = advectedXZMicro * 0.0040;
        float microWorleyRaw = cloudWorley8(float3(microCellUV + float2(-71.2, 53.4), wind.morphMicro));
        float microWorley = clamp(remap(microWorleyRaw, 0.12, 0.78, 0.0, 1.0), 0.0, 1.0);
        float microWeather = cloudNoise3D(float3(microCellUV * 1.2 + float2(29.8, -44.1), wind.time * 0.016));
        float microFormation = microWorley * (0.50 + 0.50 * microWeather);
        float microThresh = 1.0 - clamp(coverage * 0.85, 0.05, 0.95);
        float microMask = smoothstep(microThresh - 0.08, min(microThresh + 0.10, 1.0), microFormation);

        float d = 0.0;
        if (max(macroMask, max(mesoMask, microMask)) > 0.001) {
            d = cumulusCloudDensity(absWorldPos, bottomY, cumulusTop, macroMask, mesoMask, microMask, densityScale, wind, fluffiness);
        }

        // Delicate, wispy cloud-attached perimeter mist
        float mist = 0.0;
        if (mistIntensity > 0.01 && y >= bottomY - 12.0 && y <= cumulusTop + 8.0) {
            float maxFormation = max(macroFormation, max(mesoFormation, microFormation));
            float minThresh = min(macroThresh, min(mesoThresh, microThresh));
            float mistFringe = smoothstep(minThresh - 0.015, minThresh, maxFormation) * (1.0 - macroMask);
            if (mistFringe > 0.001) {
                float2 mistUV = (advectedXZMicro + wind.micro * 0.35) * 0.0055;
                float mn0 = cloudNoise2D(mistUV);
                float mn1 = cloudNoise2D(mistUV * 2.8 + float2(13.4, -9.1) + float2(wind.time * 0.008, 0.0));
                float mistFBM = mn0 * 0.65 + mn1 * 0.35;
                float heightFade = smoothstep(bottomY - 12.0, bottomY, y) * smoothstep(cumulusTop + 8.0, cumulusTop - 6.0, y);
                mist = smoothstep(0.52, 0.82, mistFBM) * heightFade * mistFringe * (0.012 * mistIntensity * densityScale);
            }
        }

        return d + mist;
    }

    // 2. Noctilucent: Mesospheric polar night clouds
    if (y >= noctBase && y <= noctTop && nightFactor > 0.05) {
        return noctilucentCloudDensity(absWorldPos, noctBase, noctTop, coverage, densityScale, wind, nightFactor);
    }

    return 0.0;
}

// Fast Coarse Cloud Density Evaluator (for directional sunlight optical depth & rapid empty space skipping)
float sampleCoarseCloudDensity(float3 absWorldPos, float bottomY, float baseThickness, float coverage, float densityScale, CloudWindState wind, float fluffiness) {
    float y = absWorldPos.y;
    float topY = bottomY + baseThickness;

    if (y < bottomY - 18.0 || y > topY + 12.0) return 0.0;

    float3 curlTurb = sampleAtmospheric3DCurl(absWorldPos, wind.time);
    float3 pTurb = absWorldPos + curlTurb;

    float2 advectedXZMacro = pTurb.xz + wind.macro * 0.25;
    float2 advectedXZMeso  = pTurb.xz + wind.meso  * 0.25;
    float2 advectedXZMicro = pTurb.xz + wind.micro * 0.25;

    // Macro Formations:
    float2 macroCellUV = advectedXZMacro * 0.00070;
    float2 macroCurl = cloudCurlNoise2D(macroCellUV * 2.2) * 0.25;
    float macroWorleyRaw = cloudWorley8(float3(macroCellUV + macroCurl, wind.morphMacro));
    float macroWorley = clamp(remap(macroWorleyRaw, 0.12, 0.78, 0.0, 1.0), 0.0, 1.0);
    float macroWeather = cloudNoise3D(float3(macroCellUV * 1.4 + float2(17.3, -29.1), wind.time * 0.0035));
    float macroFormation = macroWorley * (0.60 + 0.40 * macroWeather);

    float macroThresh = 1.0 - clamp(coverage, 0.05, 0.95);
    float macroMask = smoothstep(macroThresh - 0.10, min(macroThresh + 0.12, 1.0), macroFormation);

    // Meso Formations (Layer 2):
    float2 mesoCellUV = advectedXZMeso * 0.0018;
    float2 mesoCurl = cloudCurlNoise2D(mesoCellUV * 1.8) * 0.20;
    float mesoWorleyRaw = cloudWorley8(float3(mesoCellUV + mesoCurl + float2(43.1, -19.4), wind.morphMeso));
    float mesoWorley = clamp(remap(mesoWorleyRaw, 0.12, 0.78, 0.0, 1.0), 0.0, 1.0);
    float mesoWeather = cloudNoise3D(float3(mesoCellUV * 1.8 + float2(-11.5, 33.7), wind.time * 0.0075));
    float mesoFormation = mesoWorley * (0.55 + 0.45 * mesoWeather);
    float mesoThresh = 1.0 - clamp(coverage * 0.92, 0.05, 0.95);
    float mesoMask = smoothstep(mesoThresh - 0.10, min(mesoThresh + 0.12, 1.0), mesoFormation);

    // Micro Formations (Layer 1):
    float2 microCellUV = advectedXZMicro * 0.0040;
    float microWorleyRaw = cloudWorley8(float3(microCellUV + float2(-71.2, 53.4), wind.morphMicro));
    float microWorley = clamp(remap(microWorleyRaw, 0.12, 0.78, 0.0, 1.0), 0.0, 1.0);
    float microWeather = cloudNoise3D(float3(microCellUV * 1.2 + float2(29.8, -44.1), wind.time * 0.016));
    float microFormation = microWorley * (0.50 + 0.50 * microWeather);
    float microThresh = 1.0 - clamp(coverage * 0.85, 0.05, 0.95);
    float microMask = smoothstep(microThresh - 0.08, min(microThresh + 0.10, 1.0), microFormation);

    if (max(macroMask, max(mesoMask, microMask)) <= 0.001) return 0.0;

    float baseNoise = cloudNoise2D(advectedXZMacro * 0.0022 + float2(13.7, -9.1) + float2(wind.time * 0.008, 0.0)) * 20.0 - 10.0;
    float localBottomY = bottomY + baseNoise;
    float localTopY = localBottomY + baseThickness;
    float h = (pTurb.y - localBottomY) / max(baseThickness, 50.0);
    if (h <= -0.05 || h >= 1.25) return 0.0;

    // Fast approximation of 6 layers:
    float l6Profile = smoothstep(-0.04, 0.04, h) * smoothstep(0.38, 0.14, h);
    float l3Profile = smoothstep(0.10, 0.28, h) * smoothstep(0.90, 0.65, h);
    float l4Profile = smoothstep(0.35, 0.58, h) * smoothstep(1.22, 0.82, h);

    float3 pBody = float3(advectedXZMacro * 0.012, (pTurb.y - localBottomY) * 0.018) + float3(0.0, wind.time * 0.004, wind.morphMacro);
    float bodyWorley = cloudWorley8(pBody);
    float bodyPerlin = cloudNoise3D(pBody * 0.85 + float3(4.1, -8.3, 11.7) + float3(0.0, 0.0, wind.time * 0.006));
    float bodyShape = clamp(remap(bodyPerlin, (1.0 - bodyWorley) * 0.30, 1.0, 0.0, 1.0), 0.0, 1.0);

    float boilTime = wind.time * 0.038;
    float3 convectiveOffset = float3(
        sin(boilTime * 1.1 + pTurb.y * 0.012) * 0.16,
        boilTime * 0.22,
        cos(boilTime * 0.9 + pTurb.y * 0.012) * 0.16
    );
    float3 pBillow = float3(advectedXZMeso.x * 0.022, (pTurb.y - localBottomY) * 0.032, advectedXZMeso.y * 0.022) + convectiveOffset;
    float b0 = cloudWorley8(pBillow);
    float knuckleContrast = 0.85 + 0.55 * fluffiness;
    float cauliflower = clamp(pow(b0, knuckleContrast), 0.0, 1.0);

    float combined = max(l6Profile * 1.35, max(l3Profile * smoothstep(0.25, 0.65, bodyShape) * 1.45, l4Profile * cauliflower * 1.70));
    float creviceDepth = (1.0 - cauliflower) * 0.12 * smoothstep(0.35, 0.85, h);
    float eroded = max(0.0, combined - creviceDepth);

    float mesoApprox = mesoMask * smoothstep(0.04, 0.22, h) * smoothstep(1.05, 0.65, h) * 1.20;
    float microApprox = microMask * smoothstep(0.06, 0.25, h) * smoothstep(0.85, 0.55, h) * 0.85;

    float d = max(eroded * macroMask, max(mesoApprox, microApprox));
    float core = pow(clamp(d, 0.0, 1.0), lerp(1.30, 1.05, clamp((fluffiness - 1.0) * 0.25 + 0.25, 0.0, 1.0))) * 7.2;
    return core * densityScale;
}

// Sunlight Optical Depth & Cauliflower Crevice Shadowing
float photonSunOpticalDepth(float3 absWorldPos, float3 lightDir, float bottomY, float topY, float baseThickness,
                            float coverage, float densityScale, CloudWindState wind, float fluffiness, float shadowRes = 2048.0) {
    if (lightDir.y <= -0.15) return 10.0;

    float distToTop = (topY - absWorldPos.y) / max(lightDir.y, 0.08);
    float maxDist = min(distToTop, 600.0);
    if (maxDist <= 0.0) return 0.0;

    float tau = 0.0;
    int steps = (shadowRes <= 512.0) ? 6 : ((shadowRes <= 1024.0) ? 8 : ((shadowRes <= 2048.0) ? 12 : 16));
    float stepLen = maxDist / float(steps);
    float jitter = frac(sin(dot(absWorldPos.xz, float2(12.9898, 78.233))) * 43758.5453);
    for (int i = 0; i < steps; i++) {
        float t = (float(i) + jitter) * stepLen;
        float3 sp = absWorldPos + lightDir * t;
        float d = sampleCoarseCloudDensity(sp, bottomY, baseThickness, coverage, densityScale, wind, fluffiness);
        tau += max(0.0, d) * stepLen * 0.19;
        if (tau >= 9.0) break;
    }
    return clamp(tau, 0.0, 10.0);
}

// Universal Atmospheric Mountain Mist & Valley Fog (Strictly low-altitude mountain passes & valleys)
public float sampleAtmosphericMist(float3 absPos, float2 wind, float time, float mistIntensity, float bottomY) {
    if (mistIntensity <= 0.01 || absPos.y < 50.0 || absPos.y > 130.0) return 0.0;

    float bottomFade = smoothstep(50.0, 68.0, absPos.y);
    float topFade = smoothstep(130.0, 105.0, absPos.y);
    float heightBand = bottomFade * topFade;
    if (heightBand <= 0.001) return 0.0;

    float2 driftUV = (absPos.xz + wind * 0.22 + float2(time * 0.35, time * 0.12)) * 0.0011;
    float n0 = cloudNoise2D(driftUV);
    float n1 = cloudNoise2D(driftUV * 2.6 + float2(13.4, -9.1));
    float mistFbm = n0 * 0.65 + n1 * 0.35;
    return smoothstep(0.40, 0.72, mistFbm) * heightBand * 0.08 * mistIntensity;
}

// -----------------------------------------------------------------------------
// 1. PHOTON REALISTIC CLOUD RAYMARCHER (With Rich Atmospheric Lighting & Translucency)
// -----------------------------------------------------------------------------
CloudResult marchPhotonClouds(float3 rayOrigin, float3 rayDir, float maxDistance,
                              WorldPush pc, bool isPrimaryRay) {
    CloudResult result = emptyCloudResult();

    if (pc.cloudSettings0.x < 0.5) return result;

    SkyState state = skyState(pc);
    float sunElev = state.sunDir.y;
    float nightFactor = smoothstep(-0.08, -0.25, sunElev);

    float bottomY = max(pc.cloudSettings1.x, 64.0);
    float baseThickness = max(pc.cloudSettings1.y, 48.0);
    float topY = bottomY + baseThickness + (nightFactor > 0.05 ? 60.0 : 25.0);

    float coverage = clamp(pc.cloudSettings0.w, 0.0, 1.0);
    float densityScale = clamp(pc.cloudSettings0.z, 0.1, 4.0);

    if (coverage <= 0.001) return result;

    float3 absRayOrigin = rayOrigin + float3(pc.cloudAnchor.x, pc.cloudAnchor.z, pc.cloudAnchor.y);

    float t0, t1;
    if (!intersectCloudSlab(absRayOrigin, rayDir, bottomY, topY, min(maxDistance, CLOUD_MAX_DISTANCE), t0, t1)) {
        return result;
    }

    bool isHybridRt = (pc.flags & (1u << 24u)) != 0u;
    bool isInsideCloud = (absRayOrigin.y >= bottomY && absRayOrigin.y <= topY);
    
    float cloudRes = pc.cloudSettings0.y;
    int baseSteps = 44;
    if (cloudRes >= 512.0) {
        baseSteps = (cloudRes <= 512.0) ? 22 : ((cloudRes <= 1024.0) ? 32 : ((cloudRes <= 2048.0) ? 44 : ((cloudRes <= 4096.0) ? 58 : 72)));
    } else {
        float qualitySetting = clamp(cloudRes, 0.0, 3.0);
        baseSteps = (qualitySetting < 0.5) ? 24 : ((qualitySetting < 1.5) ? 36 : 50);
    }
    if (!isPrimaryRay) baseSteps = min(baseSteps, (cloudRes >= 4096.0) ? 24 : 16);
    int maxTotalSteps = clamp(baseSteps, 16, 80);

    uint2 dispatchPix = DispatchRaysIndex().xy;
    float jitter = cloudIGN(dispatchPix, pc.frameIndex);

    CelestialLight celestial = dominantCelestialLight(state, transmittanceLut);

    // Clouds sit high in the atmosphere (200m - 2500m), where the geometric horizon dips significantly (~1.8 degrees).
    // When the sun is near or slightly below the ground horizon (-0.08 to +0.05), clouds still receive direct sunset sunlight!
    float cloudSunElev = sunElev + 0.038;
    bool isSunHittingClouds = (cloudSunElev > -0.015);
    float3 cloudSunTrans = sampleTransmittance(transmittanceLut, state.viewerRadiusKm + 1.5, max(cloudSunElev, 0.003));
    float cloudSunGate = smoothstep(-0.015, 0.025, cloudSunElev);
    float3 cloudSunIllum = state.sunIlluminance * cloudSunTrans * cloudSunGate;

    float3 effectiveDirectIlluminance = (isSunHittingClouds && cloudSunGate > 0.001) ? max(celestial.illuminance, cloudSunIllum) : celestial.illuminance;
    float3 lightDir = (isSunHittingClouds && cloudSunGate > 0.001) ? state.sunDir : celestial.dir;

    bool isSunUp = (sunElev > -0.12 || isSunHittingClouds);

    float goldenHour = smoothstep(0.24, -0.04, sunElev);
    float twilight = smoothstep(0.04, -0.18, sunElev);

    float3 middayTint = float3(1.02, 1.00, 0.97);
    float3 sunsetTint = float3(1.85, 0.90, 0.35);
    float3 twilightTint = float3(1.45, 0.55, 0.30);
    float3 moonTint = float3(0.85, 0.95, 1.15);

    float3 solarTint = lerp(middayTint, sunsetTint, goldenHour);
    solarTint = lerp(solarTint, twilightTint, twilight);
    float3 directLightTint = isSunUp ? solarTint : moonTint;

    float3 sunRadiance = effectiveDirectIlluminance * directLightTint;

    float3 goldenRimColor = lerp(float3(1.0, 1.0, 1.0), float3(1.80, 0.95, 0.40), goldenHour);
    goldenRimColor = lerp(goldenRimColor, float3(1.50, 0.60, 0.50), twilight);

    float stormFactor = clamp(pc.weatherParams.x + pc.weatherParams.y * 0.5, 0.0, 1.0);
    float stormDarkening = lerp(1.0, 0.20, stormFactor);

    float cosTheta = clamp(dot(rayDir, lightDir), -1.0, 1.0);
    float phase = photonDualLobePhase(cosTheta);

    float3 zenithSky = float3(0.20, 0.38, 0.88);
    float3 zenithSunsetSky = float3(0.40, 0.22, 0.58);
    float3 zenithNightSky = float3(0.10, 0.16, 0.26);

    float3 horizonSky = float3(0.38, 0.58, 0.92);
    float3 horizonSunsetSky = float3(2.20, 0.85, 0.30);
    float3 horizonNightSky = float3(0.08, 0.12, 0.22);

    float skyIllum = max(dot(effectiveDirectIlluminance, float3(0.2126, 0.7152, 0.0722)) * 0.18, 0.06);
    float3 zenithAmbient = lerp(zenithSky, zenithSunsetSky, goldenHour);
    zenithAmbient = lerp(zenithAmbient, zenithNightSky, nightFactor) * (skyIllum / CLOUD_PI) * 1.6 * stormDarkening;

    float3 horizonAmbient = lerp(horizonSky, horizonSunsetSky, goldenHour);
    horizonAmbient = lerp(horizonAmbient, horizonNightSky, nightFactor) * (skyIllum / CLOUD_PI) * 2.0 * stormDarkening;

    float3 groundAmbient = lerp(float3(0.32, 0.38, 0.45), float3(0.50, 0.25, 0.15), goldenHour);
    groundAmbient = lerp(groundAmbient, float3(0.02, 0.03, 0.05), nightFactor) * (skyIllum / CLOUD_PI) * 0.90 * stormDarkening;

    CloudWindState wind = computeCloudWind(pc);

    float absBottomY = bottomY;
    float absTopY = topY;

    float accumulatedTransmittance = 1.0;
    float3 accumulatedRadiance = float3(0.0, 0.0, 0.0);
    float firstHitDist = -1.0;

    float cachedShadowTau = 0.0;
    float mistIntensity = clamp(pc.cloudTuning1.z, 0.0, 3.0);
    float fluffiness = clamp(pc.cloudTuning0.x, 0.1, 10.0);

    float initialCoarse = max(24.0, t0 * 0.025);
    float t = t0 + jitter * initialCoarse;
    bool inCloud = isInsideCloud;
    int consecutiveEmptySteps = 0;

    for (int stepIdx = 0; stepIdx < maxTotalSteps; stepIdx++) {
        if (t >= t1) break;

        float3 absPos = absRayOrigin + rayDir * t;

        // Adaptive distance-based step size: fine steps nearby, capped steps across horizon to avoid barcode pillar artifacts
        float stepScale = (cloudRes <= 512.0) ? 1.3 : ((cloudRes <= 1024.0) ? 1.05 : ((cloudRes <= 2048.0) ? 0.85 : ((cloudRes <= 4096.0) ? 0.70 : 0.55)));
        float curCoarseStep = max(26.0 * stepScale, min(t * 0.022 * stepScale, 70.0));
        float curFineStep = max(8.5 * stepScale, min(t * 0.009 * stepScale, 26.0));

        if (!inCloud) {
            float coarseD = sampleCoarseCloudDensity(absPos, absBottomY, baseThickness, coverage, densityScale, wind, fluffiness);
            if (coarseD > 0.002) {
                inCloud = true;
                consecutiveEmptySteps = 0;
                t = max(t0, t - curCoarseStep * 0.45);
                continue;
            } else {
                t += curCoarseStep;
                continue;
            }
        }

        // Inside active cloud: fine step march
        float density = sampleMultiLayerCloudDensity(absPos, absBottomY, baseThickness, coverage, densityScale, wind, pc.frameIndex, nightFactor, mistIntensity, fluffiness);
        if (density > 0.002) {
            consecutiveEmptySteps = 0;
            if (firstHitDist < 0.0) firstHitDist = t;

            float stepTau = max(0.0, density) * curFineStep * 0.12;
            float stepT = exp(-stepTau);

            if ((stepIdx & 1) == 0 || cachedShadowTau <= 0.0) {
                cachedShadowTau = photonSunOpticalDepth(absPos, lightDir, absBottomY, absTopY, baseThickness,
                                                        coverage, densityScale, wind, fluffiness, cloudRes);
            }

            // Crisp light/shadow relief across cauliflower knuckles
            float localSunOcclusion = exp(-cachedShadowTau * 0.35);

            // Physical direct solar transmission with Nubis powder sugar effect & Beer-Lambert law
            float powder = 1.0 - exp(-cachedShadowTau * (1.6 * fluffiness));
            float beerLaw = exp(-cachedShadowTau * 0.85);
            float beerPowder = 2.0 * beerLaw * powder;
            float directT = max(beerLaw * 0.35, beerPowder);

            // Forward Mie silver lining: brilliant radiant halos around cloud edges facing the sun
            // Physical diffraction spike through cloud water droplets (Airy forward lobe)
            float forwardMieNarrow = pow(max(0.0, cosTheta), 32.0) * 14.0;
            float forwardMieWide   = pow(max(0.0, cosTheta), 6.0)  * 3.5;
            float edgeTranslucency = exp(-cachedShadowTau * 1.20);
            float silverLining = (forwardMieNarrow + forwardMieWide + phase * 1.8) * edgeTranslucency;

            // Subsurface multi-scattering: forward-peaked and energy-preserving
            float multiScatter = exp(-cachedShadowTau * 0.18) * 0.35;

            float3 directLight = sunRadiance * goldenRimColor *
                (directT * phase * localSunOcclusion + silverLining + multiScatter) * stormDarkening;

            // Luminous 3D self-shadowing & crevice ambient occlusion
            float h = clamp((absPos.y - absBottomY) / max(absTopY - absBottomY, 1.0), 0.0, 1.0);
            float underbellyShade = smoothstep(0.04, 0.40, h);
            float creviceAO = exp(-density * (0.18 + 0.08 * clamp(fluffiness, 0.0, 6.0))) * exp(-cachedShadowTau * 0.25);
            float ao = lerp(0.30, 1.0, creviceAO) * lerp(0.36, 1.0, underbellyShade);

            // Ambient illumination: cool deep navy/slate underbellies
            float3 ambientLight = (zenithAmbient * (0.35 + 0.65 * underbellyShade) +
                                   horizonAmbient * (1.0 - underbellyShade) * 0.25 +
                                   groundAmbient * (1.0 - underbellyShade) * 0.20) * ao;

            // Thunderstorm Intra-Cloud Lightning Discharge:
            float flashFactor = (pc.weatherParams.y > 1.0) ? saturate((pc.weatherParams.y - 1.0) * 0.1) : 0.0;
            if (flashFactor > 0.001) {
                float3 lightningColor = float3(0.85, 0.92, 1.45) * (flashFactor * 22.0);
                float cloudDiffusion = exp(-cachedShadowTau * 0.035);
                ambientLight += lightningColor * cloudDiffusion;
            }

            // Layer 1: Distance Rayleigh aerial perspective across 16km horizon
            float aerialHaze = clamp(1.0 - exp(-t / 6500.0), 0.0, 0.85);
            float3 horizonAtmosphere = lerp(zenithAmbient * 1.25, horizonAmbient * 0.95, clamp(1.0 - rayDir.y * 3.0, 0.0, 1.0));
            float3 totalInscatter = lerp(directLight + ambientLight, horizonAtmosphere, aerialHaze);
            float3 stepColor = totalInscatter * (1.0 - stepT);

            accumulatedRadiance += accumulatedTransmittance * stepColor;
            accumulatedTransmittance *= stepT;

            if (accumulatedTransmittance < 0.005) break;
            t += curFineStep;
        } else {
            consecutiveEmptySteps++;
            if (consecutiveEmptySteps >= 3) {
                inCloud = false;
                t += curCoarseStep;
            } else {
                t += curFineStep;
            }
        }
    }

    // Atmospheric aerial perspective extinction across the ray path
    float3 cloudExtinction = sampleTransmittance(transmittanceLut, state.viewerRadiusKm, max(rayDir.y, 0.01));
    result.radiance = accumulatedRadiance * lerp(float3(1.0), cloudExtinction, 0.65);
    result.transmittance = accumulatedTransmittance;
    result.distance = firstHitDist;
    if (firstHitDist > 0.0 && accumulatedTransmittance < 0.95) {
        result.layerCount = 1u;
        result.layers[0].radiance = result.radiance;
        result.layers[0].transmittance = accumulatedTransmittance;
        result.layers[0].distance = firstHitDist;
    }

    return result;
}

// // -----------------------------------------------------------------------------
// 2. SEUS PTGI-STYLE VOLUMETRIC CLOUDS (Organic Billowing Clouds in Stepped Block Formations)
// -----------------------------------------------------------------------------

float sampleBlockyCloudDensity(float3 absWorldPos, float bottomY, float topY, float coverage,
                               float densityScale, float2 wind, float voxelSize,
                               float edgeSoftness, float fluffiness) {
    if (coverage <= 0.01) return 0.0;

    float layerThickness = max(topY - bottomY, 48.0);
    float h = (absWorldPos.y - bottomY) / layerThickness;
    if (h <= 0.0 || h >= 1.0) return 0.0;

    // Dynamic wind advection
    float2 advectedXZ = absWorldPos.xz + wind * 0.25;

    // SEUS PTGI Minecraft block/chunk scale quantization
    float blockSize = clamp(voxelSize, 12.0, 48.0);
    float2 blockCoord = floor(advectedXZ / blockSize);
    float2 cellCenter = (blockCoord + 0.5) * blockSize;
    float2 cellFrac = (advectedXZ - blockCoord * blockSize) / blockSize;

    // 2D Weather map evaluated per block column
    float2 wUV = cellCenter * 0.00125;
    float w0 = cloudNoise2D(wUV);
    float w1 = cloudNoise2D(wUV * 2.2 + float2(17.3, -13.1));
    float weather = 0.62 * w0 + 0.38 * w1;

    float coverageThreshold = 1.0 - clamp(coverage * 0.82, 0.05, 0.90);
    if (weather < coverageThreshold) return 0.0;

    // SEUS PTGI Stepped Vertical Strata: Discrete horizontal terrace tiers rising into plateaus
    float terraceHeight = clamp(blockSize * 0.65, 12.0, 28.0);
    float numTerraces = clamp(floor(layerThickness / terraceHeight), 3.0, 7.0);

    float normWeather = (weather - coverageThreshold) / max(1.0 - coverageThreshold, 1.0e-4);
    // Number of active terraces in this block column (1 to numTerraces)
    float maxTerracesForCell = floor(normWeather * numTerraces * 1.35) + 1.0;
    maxTerracesForCell = min(maxTerracesForCell, numTerraces);

    float currentTerrace = floor(h * numTerraces);
    if (currentTerrace >= maxTerracesForCell) return 0.0;

    float terraceFrac = frac(h * numTerraces);

    // Crisp Chebyshev box bevel along horizontal block borders (solid core with tight edge rounding)
    float2 boxDist = abs(cellFrac - 0.5) * 2.0; // 0 at center, 1 at boundary
    float maxBoxDist = max(boxDist.x, boxDist.y);
    float bevelMargin = clamp(edgeSoftness * 0.22, 0.03, 0.14);
    float hBevel = smoothstep(1.0, 1.0 - bevelMargin, maxBoxDist);

    // Subtle vertical bevel on top surface of each terrace
    float vBevel = 1.0;
    if (currentTerrace == maxTerracesForCell - 1.0) {
        vBevel = smoothstep(1.0, 1.0 - bevelMargin * 1.5, terraceFrac);
    }
    // Crisp flat base at bottom terrace
    float baseBevel = smoothstep(0.0, bevelMargin, h);

    float blockShape = hBevel * vBevel * baseBevel;
    if (blockShape <= 0.001) return 0.0;

    // Subtle volumetric billow micro-texture on block surfaces (SEUS PTGI organic puffy feel)
    float3 pDetail = absWorldPos * 0.020;
    float billowNoise = cloudNoise3D(pDetail) * 0.60 + cloudWorley3D(pDetail * 2.0) * 0.40;
    float billowFactor = lerp(1.0, 0.82 + 0.36 * billowNoise, clamp(fluffiness * 0.35, 0.0, 1.0));

    // Crisp density transition to eliminate blurriness and produce sharp stepped contours
    float blockDensity = smoothstep(0.32, 0.46, blockShape * billowFactor);

    return blockDensity * densityScale * 3.8;
}

// Optical depth for sunlight through block formations
float sampleBlockySunOpticalDepth(float3 absWorldPos, float3 lightDir, float bottomY, float topY,
                                  float coverage, float densityScale, float2 wind,
                                  float voxelSize, float edgeSoftness, float fluffiness, float shadowRes = 2048.0) {
    if (lightDir.y <= -0.15) return 8.0;

    float distToTop = (topY - absWorldPos.y) / max(lightDir.y, 0.08);
    float maxDist = min(distToTop, 600.0);
    if (maxDist <= 0.0) return 0.0;

    float tau = 0.0;
    int steps = (shadowRes <= 512.0) ? 6 : ((shadowRes <= 1024.0) ? 8 : ((shadowRes <= 2048.0) ? 12 : 16));
    float stepLen = maxDist / float(steps);
    float jitter = frac(sin(dot(absWorldPos.xz, float2(12.9898, 78.233))) * 43758.5453);
    for (int i = 0; i < steps; i++) {
        float t = (float(i) + jitter) * stepLen;
        float3 sp = absWorldPos + lightDir * t;
        float d = sampleBlockyCloudDensity(sp, bottomY, topY, coverage, densityScale, wind, voxelSize, edgeSoftness, fluffiness);
        tau += d * stepLen * 0.08;
        if (tau >= 5.0) break;
    }
    return tau;
}

// Physical raymarching of SEUS PTGI-style clouds in 3D block formations
CloudResult marchBlockyClouds(float3 rayOrigin, float3 rayDir, float maxDistance,
                              WorldPush pc, bool isPrimaryRay) {
    CloudResult result = emptyCloudResult();

    if (pc.cloudSettings0.x < 0.5) return result;

    float bottomY = max(pc.cloudSettings1.x, 64.0);
    float baseThickness = max(pc.cloudSettings1.y, 48.0);
    float topY = bottomY + baseThickness;

    float coverage = clamp(pc.cloudSettings0.w, 0.0, 1.0);
    float densityScale = clamp(pc.cloudSettings0.z, 0.1, 4.0);

    if (coverage <= 0.001) return result;

    float voxelSize = clamp(pc.cloudTuning0.y, 6.0, 64.0);
    float powderSetting = clamp(pc.cloudTuning0.z, 0.0, 3.0);
    float edgeSoftness = clamp(pc.cloudTuning0.w, 0.02, 0.40);
    float fluffiness = clamp(pc.cloudTuning0.x, 0.0, 6.0);
    float mistIntensity = clamp(pc.cloudTuning1.z, 0.0, 3.0);

    float3 absRayOrigin = rayOrigin + float3(pc.cloudAnchor.x, pc.cloudAnchor.z, pc.cloudAnchor.y);

    float t0, t1;
    if (!intersectCloudSlab(absRayOrigin, rayDir, bottomY, topY, min(maxDistance, CLOUD_MAX_DISTANCE), t0, t1)) {
        return result;
    }

    bool isHybridRt = (pc.flags & (1u << 24u)) != 0u;
    bool isInsideCloud = (absRayOrigin.y >= bottomY && absRayOrigin.y <= topY);

    float cloudRes = pc.cloudSettings0.y;
    float qualityMultiplier = 1.0;
    if (cloudRes >= 512.0) {
        qualityMultiplier = (cloudRes <= 512.0) ? 0.45 : ((cloudRes <= 1024.0) ? 0.70 : ((cloudRes <= 2048.0) ? 1.0 : ((cloudRes <= 4096.0) ? 1.60 : 2.40)));
    } else {
        float qualitySetting = clamp(cloudRes, 0.0, 3.0);
        qualityMultiplier = (qualitySetting < 0.5) ? 0.60 : ((qualitySetting < 1.5) ? 1.0 : 1.70);
    }

    int baseSteps = isHybridRt
            ? (isInsideCloud ? 12 : (isPrimaryRay ? 16 : 8))
            : (isInsideCloud ? 24 : (isPrimaryRay ? 34 : 16));
    int numSteps = clamp(int(float(baseSteps) * qualityMultiplier), 8, 64);

    float stepSize = (t1 - t0) / float(numSteps);
    uint2 dispatchPix = DispatchRaysIndex().xy;
    float jitter = cloudIGN(dispatchPix, pc.frameIndex);

    SkyState state = skyState(pc);
    CelestialLight celestial = dominantCelestialLight(state, transmittanceLut);

    float sunElev = state.sunDir.y;
    float cloudSunElev = sunElev + 0.038;
    bool isSunHittingClouds = (cloudSunElev > -0.015);
    float3 cloudSunTrans = sampleTransmittance(transmittanceLut, state.viewerRadiusKm + 1.5, max(cloudSunElev, 0.003));
    float cloudSunGate = smoothstep(-0.015, 0.025, cloudSunElev);
    float3 cloudSunIllum = state.sunIlluminance * cloudSunTrans * cloudSunGate;

    float3 effectiveDirectIlluminance = (isSunHittingClouds && cloudSunGate > 0.001) ? max(celestial.illuminance, cloudSunIllum) : celestial.illuminance;
    float3 lightDir = (isSunHittingClouds && cloudSunGate > 0.001) ? state.sunDir : celestial.dir;

    bool isSunUp = (sunElev > -0.12 || isSunHittingClouds);

    // Atmospheric Spectral Coloring (Sunset, Twilight, Noon, Night)
    float goldenHour = smoothstep(0.45, -0.08, sunElev);
    float twilight = smoothstep(0.05, -0.18, sunElev);
    float nightFactor = smoothstep(-0.08, -0.25, sunElev);

    float3 middayTint = float3(1.00, 0.98, 0.95);
    float3 sunsetTint = float3(1.85, 0.90, 0.35);
    float3 twilightTint = float3(1.45, 0.55, 0.30);
    float3 moonTint = float3(0.85, 0.95, 1.15);

    float3 solarTint = lerp(middayTint, sunsetTint, goldenHour);
    solarTint = lerp(solarTint, twilightTint, twilight);
    float3 directLightTint = isSunUp ? solarTint : moonTint;

    float3 sunRadiance = effectiveDirectIlluminance * directLightTint;
    float3 goldenRimColor = lerp(float3(1.0, 1.0, 1.0), float3(1.80, 0.95, 0.40), goldenHour);
    goldenRimColor = lerp(goldenRimColor, float3(1.50, 0.60, 0.50), twilight);

    float stormFactor = clamp(pc.weatherParams.x + pc.weatherParams.y * 0.5, 0.0, 1.0);
    float stormDarkening = lerp(1.0, 0.20, stormFactor);

    float cosTheta = clamp(dot(rayDir, lightDir), -1.0, 1.0);
    float phase = photonDualLobePhase(cosTheta);

    // Directional Atmosphere Sky Ambient
    float3 zenithSky = float3(0.25, 0.45, 0.95);
    float3 zenithSunsetSky = float3(0.40, 0.22, 0.58);
    float3 zenithNightSky = float3(0.12, 0.18, 0.28);

    float3 horizonSky = float3(0.45, 0.65, 0.98);
    float3 horizonSunsetSky = float3(2.20, 0.85, 0.30);
    float3 horizonNightSky = float3(0.10, 0.15, 0.24);

    float skyIllum = max(dot(effectiveDirectIlluminance, float3(0.2126, 0.7152, 0.0722)) * 0.18, 0.06);
    float3 zenithAmbient = lerp(zenithSky, zenithSunsetSky, goldenHour);
    zenithAmbient = lerp(zenithAmbient, zenithNightSky, nightFactor) * (skyIllum / CLOUD_PI) * 1.6 * stormDarkening;

    float3 horizonAmbient = lerp(horizonSky, horizonSunsetSky, goldenHour);
    horizonAmbient = lerp(horizonAmbient, horizonNightSky, nightFactor) * (skyIllum / CLOUD_PI) * 2.0 * stormDarkening;

    float3 groundAmbient = lerp(float3(0.35, 0.42, 0.50), float3(0.50, 0.25, 0.15), goldenHour);
    groundAmbient = lerp(groundAmbient, float3(0.02, 0.03, 0.05), nightFactor) * (skyIllum / CLOUD_PI) * 0.90 * stormDarkening;

    CloudWindState cloudWind = computeCloudWind(pc);
    float2 wind = cloudWind.macro;

    float accumulatedTransmittance = 1.0;
    float3 accumulatedRadiance = float3(0.0, 0.0, 0.0);
    float firstHitDist = -1.0;
    float cachedShadowTau = 0.0;

    for (int i = 0; i < numSteps; i++) {
        float t = t0 + (float(i) + jitter) * stepSize;
        if (t >= t1) break;

        float3 absPos = absRayOrigin + rayDir * t;

        float mist = (absPos.y <= 130.0) ? sampleAtmosphericMist(absPos, wind, pc.cloudAnchor.w, mistIntensity, bottomY) : 0.0;
        float density = sampleBlockyCloudDensity(absPos, bottomY, topY, coverage, densityScale, wind, voxelSize, edgeSoftness, fluffiness) + mist;

        if (density > 0.002) {
            if (firstHitDist < 0.0) firstHitDist = t;

            float stepTau = density * stepSize * 0.06;
            float stepT = exp(-stepTau);

            if (density > 0.01 && (i % 2 == 0 || firstHitDist == t)) {
                cachedShadowTau = sampleBlockySunOpticalDepth(absPos, lightDir, bottomY, topY,
                                                              coverage, densityScale, wind, voxelSize, edgeSoftness, fluffiness, cloudRes);
            }

            // Beer-Powell Powder Sugar Effect on block formation silhouettes
            float powder = 1.0 - exp(-cachedShadowTau * (2.2 * max(powderSetting, 0.1)));
            float beerLaw = exp(-cachedShadowTau);
            float beerPowder = 2.0 * beerLaw * powder;
            float directT = max(beerLaw * 0.35, beerPowder);

            // Forward Mie scattering silver/golden rims on block corners
            float forwardMieNarrow = pow(max(0.0, cosTheta), 32.0) * 12.0;
            float forwardMieWide   = pow(max(0.0, cosTheta), 6.0)  * 3.0;
            float edgeTranslucency = exp(-cachedShadowTau * 0.25);
            float silverLining = (forwardMieNarrow + forwardMieWide + phase * 1.5) * edgeTranslucency;
            float multiScatter1 = exp(-cachedShadowTau * 0.08) * 0.45;
            float multiScatter2 = exp(-cachedShadowTau * 0.02) * 0.25;

            float3 directLight = sunRadiance * goldenRimColor *
                (directT * phase + silverLining + (multiScatter1 + multiScatter2) * 0.32) * stormDarkening;

            float h = clamp((absPos.y - bottomY) / max(topY - bottomY, 1.0), 0.0, 1.0);
            float ao = lerp(0.35, 1.0, exp(-cachedShadowTau * 0.25));
            float heightShade = smoothstep(0.03, 0.75, h);

            float3 ambientLight = (zenithAmbient * (0.60 + 0.40 * heightShade) +
                                   horizonAmbient * (1.0 - heightShade) * 0.45 +
                                   groundAmbient * (1.0 - heightShade) * 0.30) * ao;

            // Thunderstorm Intra-Cloud Lightning Discharge:
            float flashFactor = (pc.weatherParams.y > 1.0) ? saturate((pc.weatherParams.y - 1.0) * 0.1) : 0.0;
            if (flashFactor > 0.001) {
                float3 lightningColor = float3(0.85, 0.92, 1.45) * (flashFactor * 22.0);
                float cloudDiffusion = exp(-cachedShadowTau * 0.035);
                ambientLight += lightningColor * cloudDiffusion;
            }

            float distHaze = clamp(t / 3400.0, 0.0, 0.65);
            float3 totalInscatter = lerp(directLight + ambientLight, horizonAmbient, distHaze * 0.75);
            float3 stepColor = totalInscatter * (1.0 - stepT);

            accumulatedRadiance += accumulatedTransmittance * stepColor;
            accumulatedTransmittance *= stepT;

            if (accumulatedTransmittance < 0.005) break;
        }
    }

    float3 cloudExtinction = sampleTransmittance(transmittanceLut, state.viewerRadiusKm, max(rayDir.y, 0.01));
    result.radiance = accumulatedRadiance * lerp(float3(1.0), cloudExtinction, 0.65);
    result.transmittance = accumulatedTransmittance;
    result.distance = firstHitDist;
    if (firstHitDist > 0.0 && accumulatedTransmittance < 0.95) {
        result.layerCount = 1u;
        result.layers[0].radiance = result.radiance;
        result.layers[0].transmittance = accumulatedTransmittance;
        result.layers[0].distance = firstHitDist;
    }

    return result;
}

// -----------------------------------------------------------------------------
// Entry Points (sampleCloudDensity, sampleCloudShadowAtWorldPos, marchClouds)
// -----------------------------------------------------------------------------
public float sampleCloudDensity(float3 worldPos, float bottomY, float topY, float coverage,
                                float densityScale, float2 wind, WorldPush pc) {
    float3 absPos = worldPos + float3(pc.cloudAnchor.x, pc.cloudAnchor.z, pc.cloudAnchor.y);
    float absBottomY = bottomY;
    float absTopY = topY;

    CloudWindState cloudWind = computeCloudWind(pc);

    bool isBlocky = pc.cloudSettings1.z >= 0.5;
    if (isBlocky) {
        float voxelSize = clamp(pc.cloudTuning0.y, 6.0, 64.0);
        float edgeSoftness = clamp(pc.cloudTuning0.w, 0.02, 0.40);
        float fluffiness = clamp(pc.cloudTuning0.x, 0.0, 6.0);
        return sampleBlockyCloudDensity(absPos, absBottomY, absTopY, coverage, densityScale, cloudWind.macro, voxelSize, edgeSoftness, fluffiness);
    } else {
        SkyState state = skyState(pc);
        float nightFactor = smoothstep(-0.08, -0.25, state.sunDir.y);
        float mistIntensity = clamp(pc.cloudTuning1.z, 0.0, 3.0);
        float fluffiness = clamp(pc.cloudTuning0.x, 0.1, 10.0);
        float baseThickness = max(topY - bottomY, 48.0);
        return sampleMultiLayerCloudDensity(absPos, absBottomY, baseThickness, coverage, densityScale, cloudWind, pc.frameIndex, nightFactor, mistIntensity, fluffiness);
    }
}

public float sampleCloudShadowAtWorldPos(float3 surfacePos, float3 lightDir, WorldPush pc) {
    uint dimId = (pc.flags >> 17u) & 0x03u;
    if (dimId != 0u || pc.cloudSettings0.x < 0.5 || pc.cloudSettings0.w <= 0.001 || lightDir.y <= 0.01 || (pc.flags & 4u) == 0u) return 1.0;

    float3 absSurfacePos = surfacePos + float3(pc.cloudAnchor.x, pc.cloudAnchor.z, pc.cloudAnchor.y);
    float bottomY = pc.cloudSettings1.x;
    float baseThickness = max(pc.cloudSettings1.y, 48.0);
    float topY = bottomY + baseThickness;

    // Smooth continuous altitude and sun elevation transitions to eliminate harsh cutoffs
    float altitudeFade = smoothstep(topY + 16.0, topY - 6.0, absSurfacePos.y);
    float sunElevFade = smoothstep(0.01, 0.08, lightDir.y);
    float weatherFade = 1.0 - clamp(pc.weatherParams.x * 0.85, 0.0, 0.90);
    float shadowStrength = altitudeFade * sunElevFade * weatherFade;
    if (shadowStrength <= 0.001) return 1.0;

    float absBottomY = bottomY;
    float absTopY = topY;

    float distToCloud = (absBottomY - absSurfacePos.y) / max(lightDir.y, 0.01);
    if (distToCloud < 0.0) distToCloud = 0.0;
    float3 cloudHit = absSurfacePos + lightDir * distToCloud;

    CloudWindState wind = computeCloudWind(pc);
    float shadowRes = floor(pc.cloudTuning1.x);

    const float2 filterOffsets[4] = {
        float2(-0.5, -0.5),
        float2( 0.5, -0.5),
        float2(-0.5,  0.5),
        float2( 0.5,  0.5)
    };

    bool isBlocky = pc.cloudSettings1.z >= 0.5;
    float tau = 0.0;
    if (isBlocky) {
        float voxelSize = clamp(pc.cloudTuning0.y, 6.0, 64.0);
        float edgeSoftness = clamp(pc.cloudTuning0.w, 0.02, 0.40);
        float fluffiness = clamp(pc.cloudTuning0.x, 0.0, 10.0);
        float filterRadius = voxelSize * 0.40;
        for (int k = 0; k < 4; k++) {
            float3 tapPos = cloudHit + float3(filterOffsets[k].x, 0.0, filterOffsets[k].y) * filterRadius;
            tau += sampleBlockySunOpticalDepth(tapPos, lightDir, absBottomY, absTopY,
                                               pc.cloudSettings0.w, pc.cloudSettings0.z, wind.macro,
                                               voxelSize, edgeSoftness, fluffiness, shadowRes);
        }
        tau *= 0.25;
    } else {
        float fluffiness = clamp(pc.cloudTuning0.x, 0.1, 10.0);
        float filterRadius = 56.0;
        for (int k = 0; k < 4; k++) {
            float3 tapPos = cloudHit + float3(filterOffsets[k].x, 0.0, filterOffsets[k].y) * filterRadius;
            tau += photonSunOpticalDepth(tapPos, lightDir, absBottomY, absTopY, baseThickness,
                                          pc.cloudSettings0.w, pc.cloudSettings0.z, wind, fluffiness, shadowRes);
        }
        tau *= 0.25;
    }

    float shadowTrans = clamp(exp(-max(0.0, tau) * 0.35), 0.0, 1.0);
    float minCloudLight = lerp(1.0, 0.55, shadowStrength);
    return lerp(minCloudLight, 1.0, shadowTrans);
}

public CloudResult marchClouds(float3 rayOrigin, float3 rayDir, float maxDistance,
                                WorldPush pc, bool isPrimaryRay) {
    uint dimId = (pc.flags >> 17u) & 0x03u;
    if (dimId != 0u || pc.cloudSettings0.x <= 0.001) {
        return emptyCloudResult();
    }
    bool isBlocky = pc.cloudSettings1.z >= 0.5;
    if (isBlocky) {
        return marchBlockyClouds(rayOrigin, rayDir, maxDistance, pc, isPrimaryRay);
    } else {
        return marchPhotonClouds(rayOrigin, rayDir, maxDistance, pc, isPrimaryRay);
    }
}

public CloudResult emptyCloudResult() {
    CloudResult r;
    r.layerCount = 0u;
    r.distance = -1.0;
    r.radiance = float3(0.0, 0.0, 0.0);
    r.transmittance = 1.0;
    r.layerCount = 0u;
    return r;
}
