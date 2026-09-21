// Maps the display-res scene-linear ACEScg RT image to sRGB SDR and, when enabled, PQ/BT.2020 HDR,
// with 9 distinct Tonemappers, interactive Bloom, Lens Flare, Depth of Field, Motion Blur, Color Grading, and Vignette.

import display_common;
import bindings;

[[vk::push_constant]] DisplayPush pc;

static const float3 BT709_LUMA = float3(0.2126, 0.7152, 0.0722);
static const float3 BT2020_LUMA = float3(0.2627, 0.6780, 0.0593);
static const float3 ACESCG_LUMA = float3(0.27222872, 0.67408177, 0.05368952);

// ACEScg (AP1/D60) to Linear Rec.709 (BT.709/D65)
static const float3 ACESCG_TO_BT709_R = float3( 1.70505095, -0.62179214, -0.08325887);
static const float3 ACESCG_TO_BT709_G = float3(-0.13025641,  1.14080477, -0.01054832);
static const float3 ACESCG_TO_BT709_B = float3(-0.02400336, -0.12896897,  1.15297234);

float3 acesCgToLinearBt709(float3 c) {
    float3 rawRec709 = float3(
        dot(c, ACESCG_TO_BT709_R),
        dot(c, ACESCG_TO_BT709_G),
        dot(c, ACESCG_TO_BT709_B)
    );
    float minC = min(rawRec709.r, min(rawRec709.g, rawRec709.b));
    if (minC < 0.0) {
        float luma = max(dot(c, ACESCG_LUMA), 0.0);
        float knee = 0.20 * luma;
        float t = clamp((-minC + knee) / max(luma - minC + knee, 1.0e-5), 0.0, 1.0);
        return max(lerp(rawRec709, float3(luma), t), float3(0.0));
    }
    return rawRec709;
}


// Timothy Lottes (AMD FidelityFX)
float lottesTonemapChannel(float x) {
    float a = 1.6;
    float d = 0.977;
    float b = 0.82;
    float c = 0.18;
    return pow(max(x, 0.0), a) / (pow(max(x, 0.0), a * d) * b + c);
}

float3 lottesTonemap(float3 col) {
    return clamp(float3(lottesTonemapChannel(col.r), lottesTonemapChannel(col.g), lottesTonemapChannel(col.b)), 0.0, 1.0);
}

// 10 Distinct Film & Game Tonemapping Curves (matching Java Tonemapper enum ordinals)
float3 applyTonemapper(float3 col, int tonemapper) {
    switch (tonemapper) {
    case 0: { // AGX_PUNCHY
        float3 v = max(col, float3(0.0));
        float3 x = v / (v + 0.16);
        return pow(x, float3(1.18));
    }
    case 1: { // AGX_BASE
        float3 v = max(col, float3(0.0));
        return v / (v + 0.20);
    }
    case 2: { // ACES_FULL
        float3 a = col * (col + 0.0245786) - 0.000090537;
        float3 b = col * (0.983729 * col + 0.4329510) + 0.238081;
        return clamp(a / b, 0.0, 1.0);
    }
    case 3: { // ACES_LITE
        float3 v = col * 0.62;
        float a = 2.51; float b = 0.03; float c = 2.43; float d = 0.59; float e = 0.14;
        return clamp((v * (a * v + b)) / (v * (c * v + d) + e), 0.0, 1.0);
    }
    case 4: { // REINHARD
        float w2 = 3.5;
        return (col * (1.0 + col / w2)) / (1.0 + col);
    }
    case 5: { // UNREAL_ENGINE
        return col / (col + 0.15) * 1.02;
    }
    case 6: { // SEUS
        float3 seus = pow(max(col, float3(0.0)), float3(1.22));
        return seus / (seus + 0.16);
    }
    case 7: { // KHRONOS_NEUTRAL
        float startCompression = 0.8 - 0.04;
        float desaturation = 0.15;
        float peak = max(col.r, max(col.g, col.b));
        if (peak < startCompression) return clamp(col, 0.0, 1.0);
        float d = 1.0 - startCompression;
        float newPeak = 1.0 - d * d / (peak + d - startCompression);
        col *= newPeak / max(peak, 1.0e-5);
        float g = 1.0 - 1.0 / (desaturation * (peak - newPeak) + 1.0);
        return clamp(lerp(col, float3(newPeak), g), 0.0, 1.0);
    }
    case 8: { // FILMIC_HABLE
        float A = 0.15; float B = 0.50; float C = 0.10; float D = 0.20; float E = 0.02; float F = 0.30;
        float3 v = col * 2.0;
        float3 num = ((v * (A * v + C * B) + D * E) / (v * (A * v + B) + D * F)) - E / F;
        float3 den = float3(((11.2 * (A * 11.2 + C * B) + D * E) / (11.2 * (A * 11.2 + B) + D * F)) - E / F);
        return clamp(num / den, 0.0, 1.0);
    }
    case 9: { // LOTTES_AMD
        return lottesTonemap(col);
    }
    default: {
        float3 v = max(col, float3(0.0));
        float3 x = v / (v + 0.16);
        return pow(x, float3(1.18));
    }
    }
}

// Log2-Shaper & 3D LUT Sampling for ACES 2.0 / ST.2084 PQ HDR
static const float SHAPER_LO_STOPS = -12.0;
static const float SHAPER_HI_STOPS = 12.0;

float3 linearToShaper(float3 col) {
    float3 stops = log2(max(col, float3(2.44140625e-4))); // 2^(-12)
    return clamp((stops - SHAPER_LO_STOPS) / (SHAPER_HI_STOPS - SHAPER_LO_STOPS), 0.0, 1.0);
}

float3 sample3dLut(Sampler3D lut, float3 shaperUvw, float lutSize) {
    float3 halfTexel = float3(0.5 / lutSize);
    float3 scale = float3((lutSize - 1.0) / lutSize);
    float3 uvw = halfTexel + shaperUvw * scale;
    return lut.SampleLevel(uvw, 0.0).rgb;
}

float3 sampleBloom(int2 outputPixel, uint outputWidth, uint outputHeight) {
    float2 uv = (float2(outputPixel) + 0.5) / float2(outputWidth, outputHeight);
    return bloomImage.SampleLevel(uv, 0.0).rgb;
}

// Color Temperature shift
float3 applyColorTemperature(float3 col, float kelvin) {
    if (abs(kelvin - 6500.0) < 50.0) return col;
    float temp = kelvin / 100.0;
    float3 tCol;
    if (temp <= 66.0) {
        tCol.r = 1.0;
        tCol.g = clamp(0.39008157876901960784 * log(temp) - 0.63184144378862745098, 0.0, 1.0);
        tCol.b = temp <= 19.0 ? 0.0 : clamp(0.54320678911019607843 * log(temp - 10.0) - 1.19625408914, 0.0, 1.0);
    } else {
        tCol.r = clamp(1.29293618606274509804 * pow(temp - 60.0, -0.1332047592), 0.0, 1.0);
        tCol.g = clamp(1.12989086089529411765 * pow(temp - 60.0, -0.0755148492), 0.0, 1.0);
        tCol.b = 1.0;
    }
    return col * (tCol / float3(1.0, 0.95, 0.90));
}

struct DropletResult {
    float2 uvOffset;
    float glint;
    float darkening;
};

DropletResult sampleDroplets(float2 uv, float time, float rainFactor) {
    DropletResult res;
    res.uvOffset = float2(0.0);
    res.glint = 0.0;
    res.darkening = 0.0;
    if (rainFactor <= 0.02) return res;

    float2 aUv = uv * float2(16.0, 9.0);

    // Layer 1: Fine sliding droplets (falling downwards from screen top to bottom with physical stick-slip hesitation)
    {
        float2 gridUv = aUv * 6.0;
        float2 id = floor(gridUv);
        float2 f = frac(gridUv) - 0.5;

        uint2 u1 = uint2(int2(id) + 32768);
        uint h1 = u1.x * 1597334677u ^ u1.y * 3812015801u;
        h1 = (h1 ^ (h1 >> 16u)) * 0x45d9f3bu;
        float n = float(h1 & 0xFFFFu) / 65535.0;

        if (n > (1.0 - rainFactor * 0.22)) {
            float speed = 0.25 + frac(n * 23.4) * 0.35;
            // Positive time: droplet falls downwards from screen top (y = 0.0) towards screen bottom (y = 1.0)
            float slide = frac(time * speed * 0.22 + n * 17.1);
            // Non-linear surface tension hesitation (water drop stick-slip gravity slide)
            float slideProgress = floor(slide * 4.0) * 0.25 + pow(frac(slide * 4.0), 3.0) * 0.25;
            // yPos moves from top of cell (-0.425) to bottom (+0.425) as time advances
            float yPos = (-0.5 + slideProgress) * 0.85;
            float xPos = sin(slideProgress * 6.28 + n * 12.0) * 0.03;

            float2 toCenter = f - float2(xPos, yPos);
            toCenter.y *= 0.82;
            float dist = length(toCenter);
            // Realistic, delicate camera lens droplet radius (~3x smaller than before)
            float radius = 0.008 + frac(n * 45.2) * 0.005;

            if (dist < radius) {
                float normDist = dist / radius;
                // Plano-convex lens optical refraction: delicate, crisp glass meniscus distortion
                float lens = sqrt(max(0.0, 1.0 - normDist * normDist));
                res.uvOffset += -toCenter * (1.0 - lens) * (0.0028 * rainFactor);

                // Physical meniscus edge darkening (subtle natural shadow boundary)
                float edge = smoothstep(0.72, 0.98, normDist);
                res.darkening += edge * 0.24 * rainFactor;

                // Directional sky glint at upper crescent facing sky (toCenter.y < 0 is towards screen top/sky)
                if (toCenter.y < -radius * 0.25 && abs(toCenter.x) < radius * 0.50) {
                    float glint = smoothstep(0.60, 0.95, normDist) * smoothstep(0.0, 0.45, -toCenter.y / radius);
                    res.glint += pow(glint, 3.0) * 0.20 * rainFactor;
                }
            }

            // Wet refractive rivulet trickle trail behind sliding drop (trail is above the drop: toCenter.y < 0)
            if (toCenter.y < 0.0 && toCenter.y > -0.38 && abs(toCenter.x) < radius * 0.30) {
                float trailFade = (1.0 - (-toCenter.y) / 0.38) * smoothstep(radius * 0.30, 0.0, abs(toCenter.x));
                res.uvOffset += float2(sin(toCenter.y * 48.0) * 0.0006, 0.0006) * (trailFade * rainFactor);
            }
        }
    }

    // Layer 2: Resting micro-beads & condensation droplets
    {
        float2 gridUv2 = aUv * 15.0;
        float2 id2 = floor(gridUv2);
        float2 f2 = frac(gridUv2) - 0.5;

        uint2 u2 = uint2(int2(id2) + 32768);
        uint h2 = u2.x * 2246822519u ^ u2.y * 3266489917u;
        h2 = (h2 ^ (h2 >> 16u)) * 0x45d9f3bu;
        float n2 = float(h2 & 0xFFFFu) / 65535.0;

        if (n2 > (1.0 - rainFactor * 0.18)) {
            float2 dropPos = (float2(frac(n2 * 13.1), frac(n2 * 71.7)) - 0.5) * 0.65;
            float2 toCenter2 = f2 - dropPos;
            float dist2 = length(toCenter2);
            float radius2 = 0.005 + frac(n2 * 19.3) * 0.004;

            if (dist2 < radius2) {
                float normDist2 = dist2 / radius2;
                float lens2 = sqrt(max(0.0, 1.0 - normDist2 * normDist2));
                res.uvOffset += -toCenter2 * (1.0 - lens2) * (0.0018 * rainFactor);

                // Meniscus edge darkening
                float edge2 = smoothstep(0.70, 0.98, normDist2);
                res.darkening += edge2 * 0.18 * rainFactor;

                // Subtle top crescent glint facing sky
                if (toCenter2.y < -radius2 * 0.25 && abs(toCenter2.x) < radius2 * 0.50) {
                    float glint2 = smoothstep(0.60, 0.95, normDist2) * smoothstep(0.0, 0.45, -toCenter2.y / radius2);
                    res.glint += pow(glint2, 3.0) * 0.15 * rainFactor;
                }
            }
        }
    }

    // Layer 3: Fine micro-spray spatter
    {
        float2 gridUv3 = aUv * 28.0;
        float2 id3 = floor(gridUv3);
        float2 f3 = frac(gridUv3) - 0.5;

        uint2 u3 = uint2(int2(id3) + 32768);
        uint h3 = u3.x * 1297334677u ^ u3.y * 2812015801u;
        h3 = (h3 ^ (h3 >> 16u)) * 0x45d9f3bu;
        float n3 = float(h3 & 0xFFFFu) / 65535.0;

        if (n3 > (1.0 - rainFactor * 0.14)) {
            float2 dropPos3 = (float2(frac(n3 * 31.7), frac(n3 * 91.3)) - 0.5) * 0.70;
            float dist3 = length(f3 - dropPos3);
            float radius3 = 0.003 + frac(n3 * 7.1) * 0.003;

            if (dist3 < radius3) {
                float normDist3 = dist3 / radius3;
                float lens3 = sqrt(max(0.0, 1.0 - normDist3 * normDist3));
                res.uvOffset += -(f3 - dropPos3) * (1.0 - lens3) * (0.0010 * rainFactor);
                res.darkening += smoothstep(0.70, 0.98, normDist3) * 0.12 * rainFactor;
            }
        }
    }

    return res;
}

// High-Quality Multi-Layer Cinematic Rain Streaks
// Watery, translucent, needle-thin raindrops falling downwards from sky (top) to ground (bottom)
void applyWateryRain(inout float3 exposedAcesCg, float2 uv, float time, float rainFactor, float depth) {
    if (rainFactor <= 0.02) return;

    float windSlant = 0.11;
    float luma = clamp(dot(exposedAcesCg, ACESCG_LUMA), 0.10, 2.0);
    // Translucent watery albedo: cool droplet tint reflecting sky and ambient light
    float3 rainAlbedo = float3(0.70, 0.82, 0.98) * (0.22 + 0.38 * luma);

    float totalRainAlpha = 0.0;

    // Layer 1: Foreground fast needle streaks (depth > 0.8m, close to camera)
    if (depth > 0.8) {
        float depthAtten = smoothstep(0.8, 2.2, depth);
        float numCols = 460.0;
        float2 rUv = float2(uv.x - uv.y * windSlant, uv.y);
        float colId = floor(rUv.x * numCols);
        float colSeed = frac(sin(colId * 127.1 + 31.7) * 43758.5453);
        if (colSeed < 0.28) {
            float speed = 18.0 + colSeed * 6.0;
            // Positive time: raindrops fall downwards from sky (top y=0) to ground (bottom y=1)
            float dropHeadY = frac(time * speed + colSeed * 23.4);
            float distBehind = frac(dropHeadY - rUv.y);
            float streakLen = 0.14;
            if (distBehind < streakLen) {
                float yVal = smoothstep(streakLen, 0.0, distBehind) * smoothstep(0.0, 0.005, distBehind);
                float xFrac = abs(frac(rUv.x * numCols) - 0.5);
                float xVal = smoothstep(0.18, 0.01, xFrac);
                totalRainAlpha += yVal * xVal * 0.45 * depthAtten;
            }
        }
    }

    // Layer 2: Midground rainfall volume (depth > 2.2m, medium distance)
    if (depth > 2.2) {
        float depthAtten2 = smoothstep(2.2, 5.0, depth);
        float numCols2 = 920.0;
        float2 rUv2 = float2(uv.x - uv.y * windSlant, uv.y) + float2(0.23, 0.41);
        float colId2 = floor(rUv2.x * numCols2);
        float colSeed2 = frac(sin(colId2 * 269.5 + 183.3) * 43758.5453);
        if (colSeed2 < 0.36) {
            float speed2 = 24.0 + colSeed2 * 8.0;
            float dropHeadY2 = frac(time * speed2 + colSeed2 * 37.1);
            float distBehind2 = frac(dropHeadY2 - rUv2.y);
            float streakLen2 = 0.09;
            if (distBehind2 < streakLen2) {
                float yVal2 = smoothstep(streakLen2, 0.0, distBehind2) * smoothstep(0.0, 0.004, distBehind2);
                float xFrac2 = abs(frac(rUv2.x * numCols2) - 0.5);
                float xVal2 = smoothstep(0.22, 0.02, xFrac2);
                totalRainAlpha += yVal2 * xVal2 * 0.32 * depthAtten2;
            }
        }
    }

    // Layer 3: Atmospheric background rain curtain / sheets (depth > 5.5m, distant haze)
    if (depth > 5.5) {
        float depthAtten3 = smoothstep(5.5, 14.0, depth);
        float numCols3 = 1600.0;
        float2 rUv3 = float2(uv.x - uv.y * (windSlant * 0.85), uv.y) + float2(0.67, 0.89);
        float colId3 = floor(rUv3.x * numCols3);
        float colSeed3 = frac(sin(colId3 * 419.1 + 83.7) * 43758.5453);
        if (colSeed3 < 0.45) {
            float speed3 = 32.0 + colSeed3 * 10.0;
            float dropHeadY3 = frac(time * speed3 + colSeed3 * 51.3);
            float distBehind3 = frac(dropHeadY3 - rUv3.y);
            float streakLen3 = 0.06;
            if (distBehind3 < streakLen3) {
                float yVal3 = smoothstep(streakLen3, 0.0, distBehind3) * smoothstep(0.0, 0.003, distBehind3);
                float xFrac3 = abs(frac(rUv3.x * numCols3) - 0.5);
                float xVal3 = smoothstep(0.26, 0.03, xFrac3);
                totalRainAlpha += yVal3 * xVal3 * 0.20 * depthAtten3;
            }
        }
    }

    totalRainAlpha = clamp(totalRainAlpha * rainFactor, 0.0, 0.80);
    if (totalRainAlpha > 0.001) {
        // True physical water translucency: slight refraction attenuation + soft specular glint
        exposedAcesCg = lerp(exposedAcesCg, exposedAcesCg * 0.85 + rainAlbedo * 0.55, totalRainAlpha);
    }
}

// Screen-Space Dendritic Frost & Ice Growth
// Crystalline dendritic frost creeping inward from screen edges when freezing or in sub-zero snowy biomes
struct FrostResult {
    float2 uvDistortion;
    float frostMask;
    float glint;
};

FrostResult sampleScreenFrost(float2 uv, float time, float freezeFactor) {
    FrostResult res;
    res.uvDistortion = float2(0.0);
    res.frostMask = 0.0;
    res.glint = 0.0;
    if (freezeFactor <= 0.01) return res;

    // Edge distance (normalized to 16:9 aspect ratio)
    float2 edgeDist = min(uv, 1.0 - uv);
    float edge = min(edgeDist.x * 1.777, edgeDist.y);

    // Dynamic dendritic crystal growth: reaches inward as freezeFactor increases
    float maxReach = clamp(freezeFactor * 0.42, 0.04, 0.45);
    float borderRamp = 1.0 - smoothstep(0.0, maxReach, edge);
    if (borderRamp <= 0.001) return res;

    float2 pFrost = uv * float2(24.0, 13.5);
    // Multi-octave hexagonal/dendritic crystal branching structure
    float f1 = sin(pFrost.x * 2.8 + sin(pFrost.y * 3.4)) * cos(pFrost.y * 2.8 - sin(pFrost.x * 3.4));
    float f2 = sin(pFrost.x * 7.2 - pFrost.y * 5.6) * cos(pFrost.y * 7.2 + pFrost.x * 5.6);
    float f3 = sin(pFrost.x * 17.5 + pFrost.y * 15.0) * cos(pFrost.y * 17.5 - pFrost.x * 15.0);
    float crystalNoise = f1 * 0.50 + f2 * 0.35 + f3 * 0.15;

    // Dendritic threshold creeping inward
    float frostThreshold = lerp(0.92, -0.45, pow(borderRamp, 1.4));
    float mask = smoothstep(frostThreshold, frostThreshold + 0.22, crystalNoise);
    mask = saturate(mask * smoothstep(0.0, 0.08, freezeFactor) * borderRamp);

    if (mask > 0.001) {
        // Micro-faceting refractive distortion
        float2 frostNormal = float2(cos(pFrost.x * 9.0 + f2), sin(pFrost.y * 9.0 - f1)) * 0.007 * mask;
        res.uvDistortion = frostNormal;
        res.frostMask = mask;
        // Hexagonal crystalline sparkle glints
        float glintPattern = pow(max(0.0, sin(pFrost.x * 28.0) * cos(pFrost.y * 28.0)), 10.0);
        res.glint = glintPattern * 2.2 * mask;
    }
    return res;
}

[shader("compute")]
[numthreads(16, 16, 1)]
void main(uint3 dispatchId : SV_DispatchThreadID) {
    int2 pix = int2(dispatchId.xy);
    uint w, h;
    outputImage.GetDimensions(w, h);
    if (pix.x >= int(w) || pix.y >= int(h)) {
        return;
    }

    float2 uv = (float2(pix) + 0.5) / float2(float(w), float(h));

    // 0. Screen-Space Dendritic Frost & Refraction
    FrostResult frost = sampleScreenFrost(uv, pc.time, pc.freezeFactor);
    uv += frost.uvDistortion;

    // 0b. Camera Rain Droplets (Refractive Lens Water Rivulets & Optical Menisci)
    DropletResult dropResult;
    dropResult.uvOffset = float2(0.0);
    dropResult.glint = 0.0;
    dropResult.darkening = 0.0;
    if ((pc.postFlags & 32) != 0 && (pc.postFlags & 128) == 0 && pc.rainFactor > 0.01) {
        dropResult = sampleDroplets(uv, pc.time, pc.rainFactor);
        uv += dropResult.uvOffset;
    }

    // 1. Base HDR Radiance Sample with Chromatic Aberration
    float3 exposedAcesCg;
    float exposure = max(exposureImage[int2(0, 0)], 0.0);

    if ((pc.postFlags & 2) != 0) {
        float2 caOffset = (uv - 0.5) * 0.0042;
        int2 pixR = clamp(int2((uv + caOffset) * float2(w, h)), int2(0), int2(w - 1, h - 1));
        int2 pixB = clamp(int2((uv - caOffset) * float2(w, h)), int2(0), int2(w - 1, h - 1));
        exposedAcesCg = float3(rtImage[pixR].r, rtImage[pix].g, rtImage[pixB].b) * exposure;
    } else {
        int2 uvPix = clamp(int2(uv * float2(w, h)), int2(0), int2(w - 1, h - 1));
        exposedAcesCg = max(rtImage[uvPix].rgb * exposure, float3(0.0));
    }
    if (dropResult.darkening > 0.001) {
        exposedAcesCg *= (1.0 - dropResult.darkening * 0.35);
    }
    if (dropResult.glint > 0.001) {
        exposedAcesCg += float3(dropResult.glint);
    }
    if (frost.frostMask > 0.001) {
        float3 iceTint = float3(0.82, 0.92, 1.05);
        exposedAcesCg = lerp(exposedAcesCg, exposedAcesCg * 0.40 + iceTint * (0.65 + frost.glint), frost.frostMask * 0.85);
    }

    uint depthW, depthH;
    depthImage.GetDimensions(depthW, depthH);
    int2 dPix = clamp(int2(uv * float2(depthW, depthH)), int2(0), int2(int(depthW) - 1, int(depthH) - 1));
    float rawDepth = max(depthImage[dPix], 1.0e-5);
    // Linear distance in meters from camera (near plane Z_near = 0.05m)
    float depth = clamp(0.05 / rawDepth, 0.05, 500.0);

    // 1b. Multi-Layer 3D Cinematic Rain Streaks
    // 1b. Multi-Layer 3D Cinematic Watery Rain Streaks (with roof & cave occlusion)
    if ((pc.postFlags & 256) != 0 && (pc.postFlags & 128) == 0 && pc.rainFactor > 0.01) {
        applyWateryRain(exposedAcesCg, uv, pc.time, pc.rainFactor, depth);
    }

    // 2. Depth of Field (True Optical Auto-Focus & Thin-Lens Bokeh)
    if ((pc.postFlags & 8) != 0) {
        // Auto-Focus: Dynamically focus on the center crosshair block
        int2 centerDPix = int2(int(depthW) / 2, int(depthH) / 2);
        float centerRaw = max(depthImage[centerDPix], 1.0e-5);
        float centerDist = clamp(0.05 / centerRaw, 0.2, 500.0);
        float focusDist = pc.dofFocusDist > 0.05 ? pc.dofFocusDist : centerDist;
        float focalLen = clamp(pc.dofFocalLen, 10.0, 150.0);

        // Focal depth bracket: In-focus region (around focusDist) remains 100% pin-sharp
        float focusRange = max(0.50, focusDist * 0.12);
        float coc = abs(depth - focusDist);
        if (coc > focusRange) {
            float blurAmount = (coc - focusRange) / (depth + focusDist * 0.5) * (focalLen * 0.00035);
            float blurRadius = clamp(blurAmount, 0.0, 0.025);

            if (blurRadius > 0.0004) {
                float3 dofAcc = exposedAcesCg;
                float dofWeight = 1.0;
                const float2 bokehKernel[16] = {
                    float2(0.00, 1.00), float2(0.383, 0.924), float2(0.707, 0.707), float2(0.924, 0.383),
                    float2(1.00, 0.00), float2(0.924, -0.383), float2(0.707, -0.707), float2(0.383, -0.924),
                    float2(0.00, -1.00), float2(-0.383, -0.924), float2(-0.707, -0.707), float2(-0.924, -0.383),
                    float2(-1.00, 0.00), float2(-0.924, 0.383), float2(-0.707, 0.707), float2(-0.383, 0.924)
                };
                for (int k = 0; k < 16; k++) {
                    float2 bUv = uv + bokehKernel[k] * blurRadius;
                    int2 bPix = clamp(int2(bUv * float2(w, h)), int2(0), int2(w - 1, h - 1));
                    int2 bDPix = clamp(int2(bUv * float2(depthW, depthH)), int2(0), int2(int(depthW) - 1, int(depthH) - 1));
                    float tapRaw = max(depthImage[bDPix], 1.0e-5);
                    float tapDepth = clamp(0.05 / tapRaw, 0.05, 500.0);
                    float tapCoc = abs(tapDepth - focusDist);
                    float tapBlur = tapCoc > focusRange ? clamp((tapCoc - focusRange) / (tapDepth + focusDist * 0.5) * (focalLen * 0.00035), 0.0, 0.025) : 0.0;

                    // Bilateral Bokeh Occlusion: Background taps (tapDepth > depth) must NOT bleed over sharp foreground edges!
                    float depthDiff = (tapDepth - depth) / max(depth, 0.1);
                    float bgBleedWeight = exp(-max(0.0, depthDiff) * 8.0);
                    float tapWeight = (tapDepth <= depth) ? clamp(tapBlur / max(blurRadius, 1.0e-4), 0.0, 1.0) : bgBleedWeight;
                    float3 tap = max(rtImage[bPix].rgb * exposure, float3(0.0));
                    dofAcc += tap * tapWeight;
                    dofWeight += tapWeight;
                }
                exposedAcesCg = dofAcc / max(dofWeight, 1.0e-5);
            }
        }
    }

    // 3. Motion Blur
    if ((pc.postFlags & 16) != 0 && pc.motionBlurStrength > 0.01) {
        float2 mDir = (uv - 0.5) * (pc.motionBlurStrength * 0.008);
        float3 mbAcc = exposedAcesCg;
        float mbWeight = 1.0;
        for (int m = 1; m <= 6; m++) {
            float2 mUv = uv - mDir * (float(m) / 6.0);
            int2 mPix = clamp(int2(mUv * float2(w, h)), int2(0), int2(w - 1, h - 1));
            mbAcc += max(rtImage[mPix].rgb * exposure, float3(0.0));
            mbWeight += 1.0;
        }
        exposedAcesCg = mbAcc / mbWeight;
    }

    // 4. Interactive High-Dynamic-Range Bloom (Lamps, Torches, Sun & Emissives)
    if (pc.bloomStrength > 0.0001) {
        exposedAcesCg += sampleBloom(pix, w, h) * pc.bloomStrength;
    }

    // 5. Cinematic Anamorphic Lens Flare with Chromatic Dispersion & Thresholding
    if ((pc.postFlags & 4) != 0) {
        float3 flare = float3(0.0);

        // High luminance threshold: only extreme highlights (sun disc, intense specular, bright lamps) trigger flares
        const float FLARE_THRESHOLD = 9.5;
        const float GHOST_DISPERSAL = 0.32;

        // Optical reflection mirrors across the lens optical axis (0.5, 0.5)
        float2 flipUv = 1.0 - uv;
        float2 toCenter = 0.5 - flipUv;

        // Center crosshair mask to eliminate singular radial artifacts at screen center
        float centerDist = length(uv - 0.5);
        float centerMask = smoothstep(0.025, 0.09, centerDist);

        // A. Multi-Element Mirrored Chromatic Ghosting
        for (int g = 1; g <= 4; g++) {
            float gScale = float(g) * GHOST_DISPERSAL;
            float2 ghostUv = flipUv + toCenter * gScale;

            // Strict boundary windowing so ghosts smoothly fade before screen edges
            float2 borderDist = smoothstep(float2(0.0), float2(0.08), ghostUv) * smoothstep(float2(1.0), float2(0.92), ghostUv);
            float borderWeight = borderDist.x * borderDist.y;
            if (borderWeight <= 0.001) continue;

            // Radial chromatic dispersion (R, G, B offset along radial axis)
            float2 chromaOffset = toCenter * (0.006 * float(g));
            float3 ghostSample;
            ghostSample.r = bloomImage.SampleLevel(clamp(ghostUv + chromaOffset, 0.002, 0.998), 2.0).r;
            ghostSample.g = bloomImage.SampleLevel(clamp(ghostUv, 0.002, 0.998), 2.0).g;
            ghostSample.b = bloomImage.SampleLevel(clamp(ghostUv - chromaOffset, 0.002, 0.998), 2.0).b;

            float3 thresholded = max(ghostSample - float3(FLARE_THRESHOLD), float3(0.0));
            float ghostAtten = borderWeight / float(g + 1);
            flare += thresholded * (ghostAtten * 0.45);
        }

        // B. Cinematic Anamorphic Horizontal Light Streak (strictly thresholded on direct light sources)
        float3 streak = float3(0.0);
        const float STREAK_SPREAD[6] = { 0.015, 0.035, 0.070, 0.120, 0.190, 0.280 };
        const float STREAK_WEIGHT[6] = { 0.32,  0.25,  0.18,  0.12,  0.08,  0.05 };

        for (int s = 0; s < 6; s++) {
            float dx = STREAK_SPREAD[s];
            float wStreak = STREAK_WEIGHT[s];

            float2 uvPos = float2(clamp(uv.x + dx, 0.005, 0.995), uv.y);
            float2 uvNeg = float2(clamp(uv.x - dx, 0.005, 0.995), uv.y);

            float3 sPos = max(bloomImage.SampleLevel(uvPos, 2.0).rgb - float3(FLARE_THRESHOLD * 1.15), float3(0.0));
            float3 sNeg = max(bloomImage.SampleLevel(uvNeg, 2.0).rgb - float3(FLARE_THRESHOLD * 1.15), float3(0.0));

            float3 anamorphicTint = lerp(float3(1.0), float3(0.55, 0.80, 1.25), float(s) / 5.0);
            streak += (sPos + sNeg) * (wStreak * anamorphicTint);
        }
        flare += streak * 0.40;

        exposedAcesCg += flare * (0.60 * centerMask);
    }

    // 6. Color Temperature
    if (pc.colorTemp > 1000.0) {
        exposedAcesCg = applyColorTemperature(exposedAcesCg, pc.colorTemp);
    }

    // 7. Color Grading (Brightness, Contrast, Saturation)
    if (abs(pc.brightness - 1.0) > 0.001) {
        exposedAcesCg *= max(pc.brightness, 0.0);
    }

    if (abs(pc.contrast - 1.0) > 0.001) {
        float pivot = 0.18;
        exposedAcesCg = max(float3(0.0), pow(max(exposedAcesCg / pivot, float3(1.0e-5)), float3(max(pc.contrast, 0.1))) * pivot);
    }

    if (abs(pc.saturation - 1.0) > 0.001) {
        float lumaVal = dot(exposedAcesCg, ACESCG_LUMA);
        exposedAcesCg = max(float3(0.0), lerp(float3(lumaVal), exposedAcesCg, max(pc.saturation, 0.0)));
    }

    // 8. Cinematic Vignette
    float vigFactor = 1.0;
    if ((pc.postFlags & 1) != 0) {
        float2 vigCoord = (uv - 0.5) * float2(1.0, float(h) / float(w));
        float vigDist = dot(vigCoord, vigCoord);
        vigFactor = clamp(1.0 - vigDist * 0.85, 0.0, 1.0);
    }

    // 9. SDR Output (Applies active Tonemapper or ACES 2.0 SDR Tone LUT)
    float3 sdrOut;
    if (pc.tonemapper == 2 && pc.lutSize > 1.0) {
        // ACES 2.0 Full Pipeline: Scene-referred linear -> log2 shaper -> optional Look LUT -> 3D SDR Tone LUT
        float3 shaperUvw = linearToShaper(exposedAcesCg);
        if (pc.lookEnabled != 0 && pc.lookLutSize > 1.0) {
            shaperUvw = sample3dLut(lookLut, shaperUvw, pc.lookLutSize);
        }
        sdrOut = sample3dLut(toneLut, shaperUvw, pc.lutSize);
    } else {
        // High-dynamic-range procedural film tonemappers (AgX, SEUS, Reinhard, Filmic, etc.)
        float3 linear709 = acesCgToLinearBt709(exposedAcesCg);
        sdrOut = applyTonemapper(linear709, pc.tonemapper);
    }
    sdrOut *= vigFactor;
    outputImage[pix] = float4(sdrOut, 1.0);

    // 10. HDR Output (ST.2084 PQ REC.2020 via baked HDR 3D LUT)
    if (pc.hdrEnabled != 0) {
        float3 hdrShaperUvw = linearToShaper(exposedAcesCg);
        if (pc.lookEnabled != 0 && pc.lookLutSize > 1.0) {
            hdrShaperUvw = sample3dLut(lookLut, hdrShaperUvw, pc.lookLutSize);
        }
        float3 hdrOut = (pc.lutSize > 1.0) ? sample3dLut(hdrToneLut, hdrShaperUvw, pc.lutSize) : sdrOut;
        hdrOut *= vigFactor;
        hdrImage[pix] = float4(hdrOut, 1.0);
    }
}
