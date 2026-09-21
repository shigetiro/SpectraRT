// Procedural Physically-Based Atmospheric Sky, Stars, Sun/Moon Discs, and Dimensions
module sky_rmiss;

import world_common;
import sky;
import bindings;
import math;

static const float PI_CONST = 3.14159265358979323846;
float pow2(float x) { return x * x; }

float hash13(float3 p3) {
    p3 = frac(p3 * 0.1031);
    p3 += dot(p3, p3.zyx + 31.32);
    return frac((p3.x + p3.y) * p3.z);
}

// Calibrated physical atmosphere constants (Nishita / O'Neil single scattering + Ozone absorption)
static const float  PLANET_RADIUS   = 6371000.0;
static const float  ATMOS_RADIUS    = 6471000.0; // 100 km atmospheric shell
static const float3 RAY_BETA_VEC    = float3(5.5e-6, 13.0e-6, 22.4e-6); // Rayleigh scattering coefficient
static const float  MIE_BETA_VAL    = 21.0e-6; // Mie scattering coefficient
static const float  RAY_SCALE_H_VAL = 8000.0; // Rayleigh density scale height
static const float  MIE_SCALE_H_VAL = 1200.0; // Mie density scale height
static const float  MIE_G_VAL       = 0.758;   // Mie forward scattering anisotropy
static const float3 OZONE_BETA_VEC  = float3(0.650e-6, 1.881e-6, 0.085e-6); // Ozone absorption
static const float  OZONE_CENTER_H_VAL = 25000.0;
static const float  OZONE_WIDTH_H_VAL  = 15000.0;
static const float  SUN_INTENSITY_VAL = 22.0;
static const int    ATMOS_PRIMARY_STEPS_VAL = 16;
static const int    ATMOS_LIGHT_STEPS_VAL   = 8;

// Calibrated top-of-atmosphere disc radiances matching ACEScg display pipeline
static const float3 SUN_DISC_RAD  = float3(24.0, 23.0, 21.5);
static const float3 MOON_DISC_RAD = float3(0.45, 0.55, 0.75);
static const float  SKY_SAT       = 1.2;
static const float  SUN_DISC_HALF_ANG  = 0.00935 * 3.4; // Grand cinematic solar radius (~2.0 degrees)
static const float  MOON_DISC_HALF_ANG = 0.00900 * 3.4; // Grand cinematic lunar radius
static const float3 NIGHT_ZENITH_COL  = float3(0.0010, 0.0020, 0.0055);
static const float3 NIGHT_HORIZON_COL = float3(0.0022, 0.0038, 0.0080);

float ozoneDensity(float h) {
    return max(0.0, 1.0 - abs(h - OZONE_CENTER_H_VAL) / OZONE_WIDTH_H_VAL);
}

float2 raySphere(float3 o, float3 d, float r) {
    float b = dot(o, d);
    float c = dot(o, o) - r * r;
    float disc = b * b - c;
    if (disc < 0.0) return float2(1.0e9, -1.0e9);
    disc = sqrt(disc);
    return float2(-b - disc, -b + disc);
}

// Procedural Physical Atmosphere ray march
float3 proceduralAtmosphere(float3 dir, float3 sunDir) {
    float3 orig = float3(0.0, PLANET_RADIUS + 2000.0, 0.0);
    float2 t = raySphere(orig, dir, ATMOS_RADIUS);
    if (t.x > t.y) return float3(0.0, 0.0, 0.0);
    float tStart = max(t.x, 0.0);
    float tEnd = t.y;
    float segLen = (tEnd - tStart) / float(ATMOS_PRIMARY_STEPS_VAL);

    float odR = 0.0, odM = 0.0, odO = 0.0;
    float3 totalR = float3(0.0, 0.0, 0.0);
    float3 totalM = float3(0.0, 0.0, 0.0);

    for (int i = 0; i < ATMOS_PRIMARY_STEPS_VAL; i++) {
        float3 p = orig + dir * (tStart + segLen * (float(i) + 0.5));
        float h = length(p) - PLANET_RADIUS;
        if (h < 0.0) break;

        float dR = exp(-h / RAY_SCALE_H_VAL) * segLen;
        float dM = exp(-h / MIE_SCALE_H_VAL) * segLen;
        float dO = ozoneDensity(h) * segLen;
        odR += dR;
        odM += dM;
        odO += dO;

        // Optical depth toward sun
        float2 tSun = raySphere(p, sunDir, ATMOS_RADIUS);
        if (tSun.y > 0.0) {
            float sunSeg = tSun.y / float(ATMOS_LIGHT_STEPS_VAL);
            float sunOdR = 0.0, sunOdM = 0.0, sunOdO = 0.0;
            bool hitPlanet = false;
            for (int j = 0; j < ATMOS_LIGHT_STEPS_VAL; j++) {
                float3 pSun = p + sunDir * (sunSeg * (float(j) + 0.5));
                float hSun = length(pSun) - PLANET_RADIUS;
                if (hSun < 0.0) { hitPlanet = true; break; }
                sunOdR += exp(-hSun / RAY_SCALE_H_VAL) * sunSeg;
                sunOdM += exp(-hSun / MIE_SCALE_H_VAL) * sunSeg;
                sunOdO += ozoneDensity(hSun) * sunSeg;
            }
            if (!hitPlanet) {
                float3 tau = RAY_BETA_VEC * (odR + sunOdR)
                           + MIE_BETA_VAL * 1.1 * (odM + sunOdM)
                           + OZONE_BETA_VEC * (odO + sunOdO);
                float3 attn = exp(-tau);
                totalR += dR * attn;
                totalM += dM * attn;
            }
        }
    }

    float cosTheta = dot(dir, sunDir);
    float phaseR = (3.0 / (16.0 * PI_CONST)) * (1.0 + cosTheta * cosTheta);
    float g2 = MIE_G_VAL * MIE_G_VAL;
    float phaseM = (3.0 / (8.0 * PI_CONST)) * ((1.0 - g2) * (1.0 + cosTheta * cosTheta))
                 / ((2.0 + g2) * pow(max(1.0 + g2 - 2.0 * MIE_G_VAL * cosTheta, 0.001), 1.5));

    return (RAY_BETA_VEC * totalR * phaseR + MIE_BETA_VAL * totalM * phaseM) * SUN_INTENSITY_VAL;
}

float3 proceduralTransmittanceToSpace(float3 dir) {
    float3 orig = float3(0.0, PLANET_RADIUS + 2000.0, 0.0);
    float2 t = raySphere(orig, dir, ATMOS_RADIUS);
    if (t.y <= 0.0) return float3(1.0, 1.0, 1.0);
    float segLen = t.y / 12.0;
    float odR = 0.0, odM = 0.0, odO = 0.0;
    for (int i = 0; i < 12; i++) {
        float3 p = orig + dir * (segLen * (float(i) + 0.5));
        float h = length(p) - PLANET_RADIUS;
        odR += exp(-h / RAY_SCALE_H_VAL) * segLen;
        odM += exp(-h / MIE_SCALE_H_VAL) * segLen;
        odO += ozoneDensity(h) * segLen;
    }
    return exp(-(RAY_BETA_VEC * odR + MIE_BETA_VAL * 1.1 * odM + OZONE_BETA_VEC * odO));
}

// Multi-Layer Dense Twinkling Starfield with Living Dynamic Stars
float3 proceduralStars(float3 dir, float starBrightness, float VdotS, float time) {
    if (starBrightness <= 0.001 || dir.y < 0.0) return float3(0.0, 0.0, 0.0);
    float sunMask = clamp((1.0 - VdotS) * 2.5, 0.0, 1.0);
    float3 starLight = float3(0.0, 0.0, 0.0);

    // Layer 1: Dense fine background stars (Stable, fixed cosmic dust)
    float3 p1 = normalize(dir) * 360.0;
    float3 cell1 = floor(p1);
    float3 f1 = frac(p1) - 0.5;
    float rnd1 = hash13(cell1);
    if (rnd1 > 0.93) {
        float d1 = length(f1);
        float s1 = smoothstep(0.18, 0.01, d1);
        float temp1 = hash13(cell1 + 45.3);
        float3 sCol1 = lerp(float3(0.75, 0.88, 1.0), float3(1.0, 0.82, 0.55), temp1);
        float twinkle = sin(time * 2.5 + rnd1 * 62.8) * 0.25 + 0.75;
        starLight += sCol1 * (s1 * starBrightness * twinkle * (0.8 + 0.8 * rnd1));
    }

    // Layer 2: Major Stars with Living Dynamics (Static, Pulsing, Drifting, and Transient Sparkles)
    float3 p2 = normalize(dir) * 125.0;
    float3 cell2 = floor(p2);
    float rnd2 = hash13(cell2 + 91.7);
    if (rnd2 > 0.972) {
        float3 f2 = frac(p2) - 0.5;
        float typeRnd = hash13(cell2 + 133.7);

        float brightnessMod = 1.0;
        // Category 1 (10%): Pulsating / Flare stars (slowly brightening and dimming)
        if (typeRnd < 0.12) {
            brightnessMod = pow(sin(time * 1.5 + rnd2 * 40.0) * 0.5 + 0.5, 2.5) * 3.5 + 0.2;
        }
        // Category 2 (8%): Transient cosmic stars (gradually fading out and reappearing elsewhere)
        else if (typeRnd < 0.20) {
            brightnessMod = smoothstep(0.2, 0.8, sin(time * 0.6 + rnd2 * 75.0) * 0.5 + 0.5) * 2.2;
        }
        // Category 3 (6%): Drifting cosmic dust stars (subtly moving along gas streams)
        else if (typeRnd < 0.26) {
            float2 drift = float2(sin(time * 0.15 + rnd2 * 30.0), cos(time * 0.12 + rnd2 * 50.0)) * 0.22;
            f2.xy += drift;
            brightnessMod = sin(time * 2.0 + rnd2 * 30.0) * 0.3 + 0.9;
        }
        // Category 4 (76%): Stable permanent stars with subtle atmospheric twinkle
        else {
            brightnessMod = sin(time * 3.5 + rnd2 * 45.0) * 0.3 + 0.85;
        }

        float d2 = length(f2);
        float s2 = smoothstep(0.22, 0.01, d2);
        float3 sCol2 = (rnd2 > 0.99) ? float3(0.65, 0.85, 1.0) : float3(1.0, 0.92, 0.70);
        starLight += sCol2 * (s2 * starBrightness * brightnessMod * 3.0);
    }

    return starLight * sunMask;
}

// ============================================================================
// Multi-Scale 3D Noise Engine (GPU-Optimized Continuous Density Fields)
// ============================================================================

float3 hash33_g(float3 p) {
    p = frac(p * float3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yxz + 33.33);
    return frac((p.xxy + p.yxx) * p.zyx) * 2.0 - 1.0;
}

float gradNoise3D(float3 p) {
    float3 i = floor(p);
    float3 f = frac(p);
    float3 u = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);

    return lerp(
        lerp(
            lerp(dot(hash33_g(i + float3(0, 0, 0)), f - float3(0, 0, 0)),
                 dot(hash33_g(i + float3(1, 0, 0)), f - float3(1, 0, 0)), u.x),
            lerp(dot(hash33_g(i + float3(0, 1, 0)), f - float3(0, 1, 0)),
                 dot(hash33_g(i + float3(1, 1, 0)), f - float3(1, 1, 0)), u.x), u.y),
        lerp(
            lerp(dot(hash33_g(i + float3(0, 0, 1)), f - float3(0, 0, 1)),
                 dot(hash33_g(i + float3(1, 0, 1)), f - float3(1, 0, 1)), u.x),
            lerp(dot(hash33_g(i + float3(0, 1, 1)), f - float3(0, 1, 1)),
                 dot(hash33_g(i + float3(1, 1, 1)), f - float3(1, 1, 1)), u.x), u.y), u.z);
}

float fbm3D(float3 p, int octaves) {
    float val = 0.0;
    float amp = 0.5;
    for (int i = 0; i < octaves; ++i) {
        val += amp * (gradNoise3D(p) * 0.5 + 0.5);
        p = p * 2.05 + float3(1.7, 9.2, 4.1);
        amp *= 0.5;
    }
    return val;
}

float valueNoise(float2 p) {
    return gradNoise3D(float3(p, 0.0)) * 0.5 + 0.5;
}

// ----------------------------------------------------------------------------
// 1. Procedural Deep-Space Cosmic Nebula (Hubble & JWST Astro-Palette)
// ----------------------------------------------------------------------------
float3 sampleNebula(float3 dir, float intensity, float time, float starAngle) {
    if (intensity <= 0.001 || dir.y < 0.005) return float3(0.0, 0.0, 0.0);

    float horizonFade = smoothstep(0.01, 0.15, dir.y);

    // Coordinate rotation locked to celestial sphere & stars + subtle continuous cosmic flow
    float angle = starAngle + time * 0.002;
    float cosA = cos(angle);
    float sinA = sin(angle);
    float3 rotDir = float3(dir.x * cosA - dir.z * sinA, dir.y, dir.x * sinA + dir.z * cosA);

    // Multi-scale 3D cosmic gas filaments and ionization cavities
    float3 warpPos = rotDir * 2.4 + float3(
        gradNoise3D(rotDir * 1.6 + float3(1.2, 4.3, 0.5)),
        gradNoise3D(rotDir * 1.6 + float3(7.8, 2.1, 8.4)),
        gradNoise3D(rotDir * 1.6 + float3(3.5, 6.7, 1.9))
    ) * 0.55;

    float gasNoise = fbm3D(warpPos * 1.6, 4);
    float gasCavity = smoothstep(0.18, 0.68, fbm3D(warpPos * 3.0 + float3(3.7, 1.2, 8.9), 3));
    
    // High-contrast interstellar molecular dark dust extinction lanes (Barnard absorption)
    float dustDensity = smoothstep(0.36, 0.80, fbm3D(warpPos * 2.6 + float3(11.2, 5.4, 3.1), 3));
    float3 dustExtinction = exp(-float3(2.2, 3.8, 6.5) * dustDensity * 1.6);

    // Volumetric gas emission density
    float gasDensity = pow(gasNoise, 2.2) * gasCavity;

    // Multi-spectral astrophotography emission:
    // H-Alpha (656.3 nm) crimson/magenta + [O III] (500.7 nm) cyan + deep cosmic indigo
    float3 colHAlpha = float3(0.92, 0.10, 0.48); // Brilliant H-alpha Hydrogen emission
    float3 colOxygen = float3(0.05, 0.85, 0.95); // Ionized Oxygen [O III] core glow
    float3 colNavy   = float3(0.08, 0.12, 0.38); // Deep space cosmic background dust

    float3 gasColor = lerp(colNavy, lerp(colOxygen, colHAlpha, smoothstep(0.32, 0.72, gasNoise)), gasNoise);
    float3 totalEmission = gasColor * gasDensity * dustExtinction;

    return max(float3(0.0), totalEmission * (horizonFade * intensity * 0.55));
}

// ----------------------------------------------------------------------------
// 2. Photorealistic Multi-Ribbon Aurora Borealis (Dynamic Polar Ionization)
// ----------------------------------------------------------------------------
float3 sampleAurora(float3 dir, float nightFactor, float time, float intensity, float speed) {
    if (nightFactor <= 0.001 || dir.y <= 0.005 || intensity <= 0.001) return float3(0.0, 0.0, 0.0);

    float elev = asin(clamp(dir.y, 0.0, 1.0));
    // Coordinate mapping relative to North (-Z in Minecraft)
    // Azimuth is 0 looking North, +PI/2 East, -PI/2 West
    float azimuth = atan2(dir.x, -dir.z);

    // Continuous arch across the northern sky dome: smooth fade towards the south
    float northMask = smoothstep(2.9, 1.2, abs(azimuth));
    if (northMask <= 0.001) return float3(0.0, 0.0, 0.0);

    float t = time * 0.40 * max(speed, 0.2); // Dynamic waving speed

    // Ribbon 1: Primary low-to-mid undulating geomagnetic curtain
    float wave1 = 0.20 + 0.09 * sin(azimuth * 1.5 + t * 0.7) 
                       + 0.04 * cos(azimuth * 3.2 - t * 0.5) 
                       + 0.02 * sin(azimuth * 6.5 + t * 1.1);
    float d1 = elev - wave1;
    float w1 = 0.065 + 0.020 * sin(azimuth * 2.2 - t * 0.3);
    float ribbon1 = exp(-(d1 * d1) / (2.0 * w1 * w1));

    // Ribbon 2: Secondary mid-altitude drifting curtain
    float wave2 = 0.38 + 0.11 * cos(azimuth * 1.3 - t * 0.6) 
                       - 0.06 * sin(azimuth * 2.8 + t * 0.8) 
                       + 0.03 * cos(azimuth * 5.4 - t * 1.2);
    float d2 = elev - wave2;
    float w2 = 0.085 + 0.025 * cos(azimuth * 1.8 + t * 0.35);
    float ribbon2 = exp(-(d2 * d2) / (2.0 * w2 * w2)) * 0.85;

    // Ribbon 3: High-altitude corona / zenith fringe
    float wave3 = 0.58 + 0.14 * sin(azimuth * 1.1 + t * 0.4) 
                       + 0.06 * cos(azimuth * 2.2 - t * 0.6);
    float d3 = elev - wave3;
    float w3 = 0.120 + 0.035 * sin(azimuth * 1.4 + t * 0.25);
    float ribbon3 = exp(-(d3 * d3) / (2.0 * w3 * w3)) * 0.55;

    float combinedRibbons = ribbon1 + ribbon2 + ribbon3;
    if (combinedRibbons <= 0.001) return float3(0.0);

    // Multi-octave vertical magnetic field ray striations (electron precipitation pillars)
    float flute1 = gradNoise3D(float3(azimuth * 14.0 + t * 0.6, elev * 20.0, t * 0.35));
    float flute2 = gradNoise3D(float3(azimuth * 28.0 - t * 0.8, elev * 40.0, -t * 0.45));
    float flute3 = gradNoise3D(float3(azimuth * 56.0 + t * 1.2, elev * 80.0, t * 0.70));
    float striations = pow(clamp(flute1 * 0.55 + flute2 * 0.30 + flute3 * 0.15 + 0.5, 0.0, 1.0), 1.5) * 1.6 + 0.35;

    // Traveling solar storm surge pulses
    float surge = sin(azimuth * 2.0 + t * 0.8) * 0.25 + 0.85;

    // Continuous physical atmospheric ionization altitude color spectrum:
    // Low: Neon Emerald Green (557.7 nm O_I) -> Mid: Cyan & Turquoise -> High: Royal Violet (N_2^+) -> Apex: Ruby Crimson & Pink (630.0 nm O_I)
    float hRatio = clamp((elev - 0.06) / 0.55, 0.0, 1.0);
    float3 colBase = float3(0.04, 1.0, 0.42);  // Neon Emerald Green
    float3 colMid  = float3(0.06, 0.86, 0.98); // Luminous Cyan & Turquoise
    float3 colHigh = float3(0.74, 0.12, 0.98); // Royal Violet & Electric Indigo
    float3 colApex = float3(0.98, 0.20, 0.65); // Ruby Crimson & Rose Pink

    float3 col;
    if (hRatio < 0.28) {
        col = lerp(colBase, colMid, hRatio / 0.28);
    } else if (hRatio < 0.65) {
        col = lerp(colMid, colHigh, (hRatio - 0.28) / 0.37);
    } else {
        col = lerp(colHigh, colApex, (hRatio - 0.65) / 0.35);
    }

    float horizFade = smoothstep(0.01, 0.06, elev) * smoothstep(1.55, 1.15, elev);
    return col * (combinedRibbons * striations * surge * northMask * horizFade * nightFactor * intensity * 0.45);
}

// ----------------------------------------------------------------------------
// 3. Procedural Milky Way Galaxy (Cosmic Core Bulge & Interstellar Dust Lanes)
// ----------------------------------------------------------------------------
float3 sampleMilkyWay(float3 dir, float intensity, float starAngle) {
    if (intensity <= 0.001 || dir.y < 0.005) return float3(0.0, 0.0, 0.0);

    float horizonFade = smoothstep(0.01, 0.12, dir.y);

    // Rotate locked to celestial sphere
    float cosA = cos(starAngle);
    float sinA = sin(starAngle);
    float3 rotDir = float3(dir.x * cosA - dir.z * sinA, dir.y, dir.x * sinA + dir.z * cosA);

    // Milky Way galactic equator plane (inclined ~60 degrees relative to celestial pole)
    float galacticPlane = rotDir.y * 0.50 + rotDir.x * 0.866;
    float distFromPlane = abs(galacticPlane);
    float bandWidth = 0.28;
    float bandGlow = exp(-(distFromPlane * distFromPlane) / (2.0 * bandWidth * bandWidth));
    if (bandGlow <= 0.001) return float3(0.0);

    // Galactic Core Bulge (Sagittarius A* center)
    float3 corePos = normalize(float3(0.70, -0.20, 0.69));
    float coreAngle = dot(rotDir, corePos);
    float coreBulge = pow(max(coreAngle, 0.0), 12.0) * 4.0;

    // Multi-octave cosmic stellar clouds & dust filament modulation
    float stellarCloud = fbm3D(rotDir * 3.5, 4);
    float dustLanes = smoothstep(0.40, 0.82, fbm3D(rotDir * 5.0 + float3(4.2, 1.9, 7.3), 3));
    float dustExtinction = 1.0 - dustLanes * 0.85;

    // Spectrum: warm galactic core starlight + cool blue stellar arms
    float3 coreColor = float3(1.0, 0.82, 0.60);
    float3 armColor = float3(0.65, 0.80, 1.00);
    float3 galaxyColor = lerp(armColor, coreColor, clamp(coreBulge * 0.5, 0.0, 1.0));

    float totalLuminance = (bandGlow * stellarCloud * 1.5 + coreBulge) * dustExtinction;
    return galaxyColor * (totalLuminance * horizonFade * intensity * 0.65);
}

// ----------------------------------------------------------------------------
// 4. Atmospheric Optical Rainbows (Primary 42° & Secondary 51° Dispersion Arcs)
// ----------------------------------------------------------------------------
float3 sampleRainbow(float3 dir, float3 sunDir, float sunUp, float rainLevel, float intensity) {
    if (intensity <= 0.001 || sunUp <= 0.02 || dir.y <= 0.005 || rainLevel <= 0.005) return float3(0.0);

    // Angle relative to anti-solar center (-sunDir)
    float cosTheta = dot(dir, -normalize(sunDir));
    float theta = acos(clamp(cosTheta, -1.0, 1.0));

    // Primary Rainbow Arc centered at 42 degrees (~0.733 rad)
    float primaryDist = abs(theta - 0.733);
    float primaryMask = smoothstep(0.040, 0.0, primaryDist);

    // Secondary Rainbow Arc centered at 51 degrees (~0.890 rad)
    float secondaryDist = abs(theta - 0.890);
    float secondaryMask = smoothstep(0.050, 0.0, secondaryDist) * 0.40;

    if (primaryMask + secondaryMask <= 0.001) return float3(0.0);

    // Spectral dispersion across primary arc: Red on outside (larger angle), Violet on inside
    float primaryPhase = clamp((theta - (0.733 - 0.035)) / 0.070, 0.0, 1.0);
    float3 primaryColor = float3(
        smoothstep(0.4, 0.9, primaryPhase) + smoothstep(0.2, 0.0, primaryPhase) * 0.5,
        smoothstep(0.2, 0.7, primaryPhase) * (1.0 - smoothstep(0.7, 0.95, primaryPhase)),
        smoothstep(0.0, 0.4, primaryPhase) * (1.0 - smoothstep(0.4, 0.7, primaryPhase)) + smoothstep(0.65, 0.9, primaryPhase) * 0.4
    );

    // Inverted secondary arc spectrum
    float secondaryPhase = clamp((theta - (0.890 - 0.045)) / 0.090, 0.0, 1.0);
    float3 secondaryColor = float3(
        smoothstep(0.0, 0.4, secondaryPhase),
        smoothstep(0.2, 0.7, secondaryPhase) * (1.0 - smoothstep(0.7, 0.95, secondaryPhase)),
        smoothstep(0.4, 0.9, secondaryPhase)
    );

    float horizFade = smoothstep(0.01, 0.08, dir.y);
    float3 rainbowRadiance = (primaryColor * primaryMask + secondaryColor * secondaryMask) * (rainLevel * intensity * horizFade * sunUp * 3.5);
    return max(float3(0.0), rainbowRadiance);
}

// ----------------------------------------------------------------------------
// 5. Atmospheric Cirrus Cloud Mist, Wisps, Wolkenschleier, and Horizon Haze
// ----------------------------------------------------------------------------
float3 sampleAtmosphericSkyMist(float3 dir, float3 sunDir, float3 moonDir, float day, float time, float rainFactor, float mistIntensity) {
    if (dir.y <= 0.01 || mistIntensity <= 0.001) return float3(0.0);

    // High physical planar ceiling projection at H ~ 9,000 m (prevents radial loops / concentric dough worms)
    float planarDist = 9000.0 / max(dir.y, 0.08);
    float2 skyXZ = dir.xz * planarDist;
    float2 veilUV = (skyXZ + float2(time * 8.0, time * 3.5)) * 0.00010;

    // Multi-octave natural wispy FBM noise (NO ridged noise, NO domain warping loops)
    float n0 = gradNoise3D(float3(veilUV * 1.5, 0.3));
    float n1 = gradNoise3D(float3(veilUV * 3.6 + float2(17.4, -8.3), 1.7));
    float n2 = gradNoise3D(float3(veilUV * 8.5 + float2(-31.1, 14.7), 3.2));
    float fbm = n0 * 0.55 + n1 * 0.30 + n2 * 0.15;

    // Organic, delicate, semi-transparent ice-crystal veil
    float cirrusDensity = smoothstep(0.46, 0.78, fbm);
    cirrusDensity = pow(cirrusDensity, 1.4) * 0.32;

    // Elevation mask: spans gracefully from above horizon (10 deg) to near-zenith (78 deg)
    float elevMask = smoothstep(0.02, 0.15, dir.y) * smoothstep(0.92, 0.65, dir.y);
    float totalDensity = cirrusDensity * elevMask * (1.0 - rainFactor * 0.85);

    // Subtle diffuse horizon atmospheric mist
    float horizonHaze = exp(-dir.y * 14.0) * 0.12 * (1.0 - rainFactor * 0.5);
    totalDensity += horizonHaze;

    if (totalDensity <= 0.001) return float3(0.0);

    // Dynamic solar & lunar lighting on high-altitude ice crystals:
    // 1. Forward-scattering Mie lobe towards sun (creates gentle, realistic silver/golden sun halo)
    float cosSun = dot(dir, normalize(sunDir));
    float sunPhase = pow(max(cosSun * 0.5 + 0.5, 0.0), 4.0) * 0.5 + pow(max(cosSun, 0.0), 32.0) * 0.5 + 0.15;

    // 2. Sunrise/sunset dramatic color progression on high-altitude cirrus veil:
    float sunAlt = sunDir.y;
    float sunsetFactor = clamp(1.0 - abs(sunAlt - 0.04) * 3.5, 0.0, 1.0);
    float3 noonColor = float3(0.85, 0.92, 1.00);
    float3 sunsetColor = float3(1.00, 0.50, 0.20);
    float3 dawnColor = float3(0.96, 0.34, 0.48);
    float3 cloudSunColor = lerp(noonColor, lerp(dawnColor, sunsetColor, smoothstep(-0.1, 0.15, sunAlt)), sunsetFactor);

    // 3. Moonlit silver radiance at night
    float cosMoon = dot(dir, normalize(moonDir));
    float moonPhase = pow(max(cosMoon * 0.5 + 0.5, 0.0), 3.0) * 0.7 + 0.3;
    float3 moonlitColor = float3(0.14, 0.22, 0.38);

    float3 illuminatedMist = lerp(moonlitColor * moonPhase, cloudSunColor * sunPhase, day);

    return illuminatedMist * (totalDensity * mistIntensity * 0.10);
}

// Detailed 3D Textured Moon Surface with Spherical Terminator & Earthshine
float3 sampleDetailedMoon(float2 uv, float3 dir, float3 moonTrans, float day, float moonUp, float celestialVisibility, float moonIlluminance, float moonPhaseIndex) {
    float r = length(uv);
    if (r >= 1.0) return float3(0.0);
    float z = sqrt(max(0.0, 1.0 - r * r));
    float3 N = float3(uv.x, uv.y, z);

    // Multi-octave natural lunar basalt seas (Ocean of Storms, Sea of Serenity)
    float n1 = valueNoise(uv * 2.8 + float2(0.4, 0.7));
    float n2 = valueNoise(uv * 6.2 - float2(1.2, 0.5));
    float n3 = valueNoise(uv * 14.0 + float2(0.8, -1.1));
    float mareMask = smoothstep(0.30, 0.75, n1 * 0.55 + n2 * 0.30 + n3 * 0.15);

    // Natural fractal crater rims & impact topography
    float craterField = pow(valueNoise(uv * 22.0 + float2(-0.3, 0.6)), 2.2) * 0.25;
    float microCraters = valueNoise(uv * 45.0) * 0.10;

    float3 brightHighlands = float3(0.90, 0.93, 0.98);
    float3 darkBasalt = float3(0.40, 0.44, 0.48);
    float3 moonBase = lerp(darkBasalt, brightHighlands, mareMask);
    float3 lunarAlbedo = moonBase * (0.85 + craterField + microCraters);

    // Astronomical lunar terminator & spherical 3D sunlight vector
    // Minecraft phase index: 0=full, 1=waning gibbous, 2=third quarter, 3=waning crescent, 4=new, 5=waxing crescent, 6=first quarter, 7=waxing gibbous
    float phaseAngle = moonPhaseIndex * (2.0 * PI_CONST / 8.0);
    float3 lunarLightDir = normalize(float3(sin(phaseAngle), 0.0, cos(phaseAngle)));

    // Spherical cosine illumination across lunar curvature
    float NdotL = dot(N, lunarLightDir);
    // Smooth terminator transition avoiding harsh raster step
    float directTerminator = smoothstep(-0.04, 0.06, NdotL);
    float directIllum = directTerminator * max(0.0, (NdotL + 0.1) / 1.1);

    // Lunar regolith Lommel-Seeliger retroreflective scattering (no limb darkening on the illuminated moon)
    float retroScatter = directIllum / max(0.1, NdotL + z);
    float directSunlight = clamp(retroScatter * 1.3, 0.0, 1.8);

    // Planetary Earthshine (reflected sunlight from Earth softly illuminating the dark side)
    float earthPhaseFraction = 1.0 - abs(moonPhaseIndex - 4.0) / 4.0;
    float3 earthshineColor = float3(0.04, 0.07, 0.12) * (0.15 + 0.85 * earthPhaseFraction);
    float earthshineIllum = (1.0 - directTerminator) * 0.06;

    float3 finalLunarRadiance = lunarAlbedo * (directSunlight + earthshineColor * earthshineIllum);

    float3 moonDiscRad = float3(0.55, 0.65, 0.85) * max(moonIlluminance, 0.05) * 8.0;
    return moonDiscRad * finalLunarRadiance * moonTrans * pow2(1.0 - day) * moonUp * celestialVisibility;
}

// Detailed 3D Textured Sun Surface (Solar Corona, Photosphere Granulation, Limb Darkening & Sunspots)
float3 sampleDetailedSun(float2 uv, float3 dir, float3 sunTrans, float sunUp, float celestialVisibility, float sunIlluminance) {
    float3 sunDiscRad = float3(1.2, 1.15, 1.05) * max(sunIlluminance, 1.0) * 16.0;
    float r = length(uv);
    if (r >= 1.0) {
        // Glowing Outer Solar Corona & Prominences (Soft radiant rim around the sun)
        float coronaDist = (r - 1.0) / 0.35;
        if (coronaDist > 1.0) return float3(0.0);
        float coronaAlpha = exp(-coronaDist * 3.5);
        float3 coronaCol = float3(1.0, 0.85, 0.50);
        return sunDiscRad * coronaCol * (coronaAlpha * 0.45) * sunTrans * sunUp * celestialVisibility;
    }
    float z = sqrt(max(0.0, 1.0 - r * r));

    // Solar Limb Darkening (Physical photosphere darkening towards the edges)
    float limb = (1.0 + 2.2 * z) / 3.2;

    // Convective Plasma Granulation
    float gran1 = valueNoise(uv * 28.0) * 0.15;
    float gran2 = valueNoise(uv * 56.0) * 0.08;
    float granulation = gran1 + gran2 + 0.88;

    // Sunspot Active Regions with Penumbra & Umbra
    float spot1 = smoothstep(0.02, 0.07, length(uv - float2(0.22, -0.15)));
    float spot2 = smoothstep(0.015, 0.05, length(uv - float2(-0.18, 0.28)));
    float sunspots = min(spot1, spot2);

    float3 sunCore = float3(1.0, 0.96, 0.84);
    float3 sunLimb = float3(1.0, 0.78, 0.35);
    float3 sunColor = lerp(sunLimb, sunCore, pow(z, 0.6)) * granulation * (0.30 + 0.70 * sunspots);

    return sunDiscRad * sunColor * sunTrans * sunUp * celestialVisibility * 1.35;
}

float3 applyOverworldWeatherSky(float3 skyCol, float3 dir, WorldPush worldPush) {
    float2 weather = worldPush.weatherParams.xy;
    float weatherFactor = clamp(weather.x + weather.y * 0.5, 0.0, 1.0);
    if (weatherFactor <= 0.001) return skyCol;
    float lum = dot(skyCol, float3(0.2126, 0.7152, 0.0722));
    float stormDarken = 1.0 - clamp(weather.y * 0.40, 0.0, 0.55);
    // Real overcast daylight is diffuse silver-gray retaining ~35-45% of clear sky luminance
    float3 overcastCol = float3(0.68, 0.74, 0.82) * (lum * 0.40 * stormDarken);
    return lerp(skyCol, overcastCol, weatherFactor * 0.85);
}

void storeSkyPayload(inout Payload payload, float3 col) {
    packSky(payload, col);
}


// ============================================================================
// THE END: Cosmic Void Rift, Ethereal Ender Nebulae, Pulsing Pulsars & Gateway Rings
// ============================================================================
float3 sampleEndSky(float3 dir, float time) {
    float t = time * 0.05;

    // 1. Deep Cosmic Void Backdrop with Multi-Spectral Starfield
    float3 voidBackdrop = float3(0.003, 0.0015, 0.006); // Deepest cosmic obsidian-purple
    float3 stars = proceduralStars(dir, 1.0, 0.0, time) * 35.0;

    // 2. Swirling Dual-Vortex Ender Nebulae
    float3 p1 = dir * 2.5 + float3(t * 0.3, t * 0.15, 0.0);
    float3 p2 = dir * 4.2 - float3(0.0, t * 0.25, t * 0.2);
    float nebFbm1 = fbm3D(p1, 4);
    float nebFbm2 = fbm3D(p2 + float3(2.3, 7.1, 5.4), 3);
    float nebDensity = pow(clamp(nebFbm1 * 0.65 + nebFbm2 * 0.35 - 0.10, 0.0, 1.0), 1.8);

    // Dark interstellar molecular void dust extinction
    float voidDust = smoothstep(0.40, 0.85, fbm3D(dir * 3.2 + float3(9.1, 4.2, 1.8), 3));
    float3 dustExtinction = exp(-float3(1.8, 3.2, 5.0) * voidDust * 1.5);

    // Ethereal Bioluminescent Ender Spectrum:
    // Cyan Pearl Glow <-> Cosmic Gateway Magenta <-> Royal Violet
    float colorShift = sin(dir.y * 2.5 + dir.x * 1.8 + t * 0.8) * 0.5 + 0.5;
    float3 colCyan = float3(0.08, 0.95, 0.85);
    float3 colMagenta = float3(0.95, 0.15, 0.82);
    float3 colViolet = float3(0.48, 0.08, 0.92);
    float3 nebColor = lerp(colViolet, lerp(colCyan, colMagenta, colorShift), nebFbm1);

    float3 nebulaLayer = nebColor * nebDensity * dustExtinction * 2.5;

    // 3. Grand Celestial Ender Accretion Ring Arching Across the Sky
    float ringPlane = dir.y * 0.82 + dir.x * 0.57;
    float ringDist = abs(ringPlane);
    float ringCore = exp(-(ringDist * ringDist) / 0.008);
    float ringGlow = exp(-(ringDist * ringDist) / 0.065) * 0.45;
    float ringFilaments = gradNoise3D(dir * 18.0 + float3(t * 0.8, 0.0, t * 0.5)) * 0.5 + 0.5;
    float3 ringColor = float3(0.20, 0.75, 1.0) * (ringCore * ringFilaments * 3.8 + ringGlow * 1.8);

    // 4. Zenith Void Singularity / End Gateway Core (Pulsing cosmic gateway directly above)
    float zenithDist = length(dir.xz);
    float singularityGlow = exp(-(zenithDist * zenithDist) / 0.04) * (dir.y > 0.0 ? dir.y : 0.0);
    float pulse = sin(t * 2.0) * 0.15 + 0.85;
    float3 singularityCol = float3(0.75, 0.20, 1.0) * singularityGlow * pulse * 3.5;

    return voidBackdrop + stars + nebulaLayer + ringColor + singularityCol;
}

// ============================================================================
// THE NETHER: Subterranean Volcanic Cavern Vault, Molten Magma Sea & Basalt Fissures
// ============================================================================
float3 sampleNetherSky(float3 dir, float time) {
    float t = time * 0.12;
    float y = clamp(dir.y * 0.5 + 0.5, 0.0, 1.0);

    // 1. Vertical Thermal Ambience: Molten Magma Sea Below <-> Volcanic Ash Vault Above
    float3 magmaSeaGlow = float3(0.85, 0.16, 0.015);  // Burning lava ocean glow
    float3 midCrimson   = float3(0.22, 0.04, 0.015);  // Nether wastes cavern air
    float3 basaltCeil   = float3(0.04, 0.008, 0.012); // High obsidian soot ceiling

    float3 cavernAmbient;
    if (y < 0.45) {
        cavernAmbient = lerp(magmaSeaGlow, midCrimson, y / 0.45);
    } else {
        cavernAmbient = lerp(midCrimson, basaltCeil, (y - 0.45) / 0.55);
    }

    // 2. Intricate Ceiling Molten Fissure Veins & Basalt Fault Cracks
    float3 pCrack = dir * 4.5 + float3(0.0, t * 0.05, 0.0);
    float crackFbm = abs(fbm3D(pCrack, 4) * 2.0 - 1.0);
    float crackVein = 1.0 - smoothstep(0.02, 0.08, crackFbm);
    float3 crackGlow = float3(1.2, 0.45, 0.04) * (crackVein * smoothstep(0.2, 0.8, y) * 0.65);

    // 3. Drifting Thermal Smoke Plumes & Ash Clouds
    float3 pSmoke = dir * 3.0 + float3(t * 0.2, t * 0.4, -t * 0.1);
    float smokeNoise = fbm3D(pSmoke, 3);
    float smokeDensity = pow(smokeNoise, 1.8) * 0.45;
    float3 smokeColor = float3(0.15, 0.03, 0.01);

    // 4. Soul-Fire Teal Vapor Veins (Wisps of ethereal Soul Sand energy)
    float soulWisp = smoothstep(0.55, 0.85, gradNoise3D(dir * 5.0 - float3(t * 0.3, -t * 0.2, t * 0.15)));
    float3 soulColor = float3(0.02, 0.55, 0.65) * (soulWisp * 0.25 * (1.0 - y));

    return cavernAmbient + crackGlow + smokeColor * smokeDensity + soulColor;
}

[shader("miss")]
void main(inout Payload payload) {
    WorldPush worldPush = ConstPtr<WorldPush>(pc.worldPushAddr)[0];
    float3 dir = normalize(WorldRayDirection());

    SkyState state = skyState(worldPush);
    float day = clamp(state.sunDir.y * 5.0, 0.0, 1.0);
    float3 sd = state.sunDir;
    float SdotU = sd.y;
    float VdotS = dot(dir, sd);
    float sunUp = clamp((SdotU + 0.0625) / 0.125, 0.0, 1.0);
    float celestialVisibility = 1.0 - clamp(worldPush.weatherParams.x + worldPush.weatherParams.y * 0.5, 0.0, 0.95);
    float starBrightness = (1.0 - day) * celestialVisibility;
    bool showCelestial = (payload.flags & PAYLOAD_SHOW_CELESTIAL) != 0u;
    bool isPrimaryRay = (payload.flags & PAYLOAD_PRIMARY_RAY) != 0u;
    float rayRoughness = f16tof32(payload.roughMetal & 0xFFFFu);

    uint dimensionId = (worldPush.flags >> 17u) & 0x03u;
    float3 col;

    if (dimensionId == 1u) {
        // ── THE NETHER SKY ───────────────────────────────────────────
        col = sampleNetherSky(dir, worldPush.waterParams.w);
    } else if (dimensionId == 2u) {
        // ── THE END SKY ──────────────────────────────────────────────
        col = sampleEndSky(dir, worldPush.waterParams.w);
    } else {
        // ── THE OVERWORLD SKY ────────────────────────────────────────
        float3 mdir = dir;
        float downFade = 1.0;
        if (dir.y < 0.0) {
            float2 flat2 = float2(dir.x, dir.z);
            float fl = length(flat2);
            mdir = fl > 1.0e-4 ? float3(flat2.x / fl, 0.0, flat2.y / fl) : float3(1.0, 0.0, 0.0);
            downFade = smoothstep(-0.05, 0.0, dir.y);
        }
        // Precomputed Atmosphere: Hillaire EGSR 2020 Sky-View LUT with real multiple scattering & ozone
        col = sampleSkyViewLut(skyViewLut, state.viewerRadiusKm, mdir, state.sunDir, state.moonDir);
        float rayleighMult = max(frac(worldPush.cloudTuning1.w / 100.0) * 100.0, 0.05);
        float mieMult = max(floor(worldPush.cloudTuning1.w / 100.0), 0.05);
        if (rayleighMult > 0.05) {
            col = col * rayleighMult;
        }
        float lum = dot(col, float3(0.2126, 0.7152, 0.0722));
        col = max(lerp(float3(lum, lum, lum), col, SKY_SAT), float3(0.0, 0.0, 0.0));
        float up = clamp(dir.y, 0.0, 1.0);
        float3 nightAmbient = lerp(NIGHT_HORIZON_COL, NIGHT_ZENITH_COL, up) * max(state.airglowLuminance * 80.0, 0.35);
        col += nightAmbient * (1.0 - day);
        col *= downFade;
        col = applyOverworldWeatherSky(col, dir, worldPush);

        // Atmospheric Sky Cloud Mist, Wisps, Wolkenschleier, and Horizon Haze
        float mistIntensity = max(worldPush.cloudTuning1.z, 0.0);
        float3 skyMist = sampleAtmosphericSkyMist(dir, sd, state.moonDir, day, worldPush.waterParams.w, worldPush.weatherParams.x, mistIntensity);
        col += skyMist;

        col += proceduralStars(dir, starBrightness, VdotS, worldPush.waterParams.w) * max(state.starLuminance, 10.0);
        if (day < 0.20 && (worldPush.flags & 512u) != 0u) {
            float nebIntensity = (1.0 - day * 5.0) * celestialVisibility * max(worldPush.weatherParams.z, 0.0);
            col += sampleNebula(dir, nebIntensity, worldPush.waterParams.w, state.starAngle) * 7.0;
        }
        if (day < 0.20 && (worldPush.flags & (1u << 30u)) != 0u) {
            float galaxyIntensity = (1.0 - day * 5.0) * celestialVisibility * max(worldPush.weatherParams.z, 0.0);
            col += sampleMilkyWay(dir, galaxyIntensity, state.starAngle) * 6.0;
        }
        if (day < 0.20 && (worldPush.flags & 16384u) != 0u) {
            float aurFade = (1.0 - day * 5.0) * celestialVisibility;
            float aurIntensity = max(worldPush.weatherParams.w, 0.0);
            float aurSpeed = max(worldPush.cloudSettings1.w, 0.1);
            col += sampleAurora(dir, aurFade, worldPush.waterParams.w, aurIntensity, aurSpeed) * 10.0;
        }
        if ((worldPush.flags & (1u << 31u)) != 0u) {
            float rainbowIntensity = max(worldPush.weatherParams.z, 0.0);
            col += sampleRainbow(dir, sd, sunUp, worldPush.weatherParams.x, rainbowIntensity);
        }

        // Detailed Textured Sun & Moon Discs (Overworld only)
        if (showCelestial) {
            // Atmospheric Forward Mie Scattering Sun Halo (Solar Corona & Radiant Glare)
            if (VdotS > 0.0 && sunUp > 0.001) {
                float goldenHour = smoothstep(0.25, -0.05, sd.y);
                float g = 0.82;
                float g2 = g * g;
                float miePhase = (1.0 - g2) / (4.0 * PI_CONST * pow(max(1.0 + g2 - 2.0 * g * VdotS, 1.0e-4), 1.5));
                float wideGlare = pow(max(VdotS, 0.0), 12.0) * 0.45;
                float innerCorona = pow(max(VdotS, 0.0), 96.0) * 2.5;
                float3 sunTrans = sampleTransmittance(transmittanceLut, state.viewerRadiusKm, max(dir.y, 0.0));
                float3 mieSunColor = lerp(float3(1.0, 0.94, 0.82), float3(1.6, 0.70, 0.25), goldenHour);
                float3 mieGlare = state.sunIlluminance * sunTrans * mieSunColor * (miePhase * 0.022 + wideGlare + innerCorona) * (0.35 * celestialVisibility * sunUp);
                col += mieGlare;
            }

            float sunAngleCos = cos(SUN_DISC_HALF_ANG);
            if (VdotS > sunAngleCos) {
                float3 sunDirNorm = normalize(sd);
                float3 sTanX = normalize(cross(sunDirNorm, float3(0.0, 1.0, 0.0)));
                float3 sTanY = cross(sTanX, sunDirNorm);
                float2 sunUV = float2(dot(dir - sunDirNorm, sTanX), dot(dir - sunDirNorm, sTanY)) / max(sin(SUN_DISC_HALF_ANG), 1.0e-5);
                float3 sunTrans = sampleTransmittance(transmittanceLut, state.viewerRadiusKm, max(dir.y, 0.0));
                float3 sunRadiance = sampleDetailedSun(sunUV, dir, sunTrans, sunUp, celestialVisibility, state.sunIlluminance);

                // Multiple Importance Sampling (Power Heuristic):
                // On primary eye ray or mirror reflection (rayRoughness < 0.005), BSDF receives full energy (misBsdf = 1.0).
                // On glossy reflections, balance against the Sun NEE estimator to eliminate double-counting and fireflies.
                if (!isPrimaryRay && rayRoughness >= 0.005) {
                    float pLight = evalCelestialLightPdf(SUN_DISC_HALF_ANG);
                    float pSpec = evalGgxVndfPdf(1.0, max(dir.y, 0.05), rayRoughness);
                    float misBsdf = powerHeuristic(pSpec, pLight);
                    sunRadiance *= misBsdf;
                }
                col += sunRadiance;
            }

            float moonUp = clamp((state.moonDir.y + 0.0625) / 0.125, 0.0, 1.0);
            float VdotM = dot(dir, state.moonDir);
            float moonAngleCos = cos(MOON_DISC_HALF_ANG);
            if (moonUp > 0.0 && VdotM > moonAngleCos) {
                float3 moonDirNorm = normalize(state.moonDir);
                float3 mTanX = normalize(cross(moonDirNorm, float3(0.0, 1.0, 0.0)));
                float3 mTanY = cross(mTanX, moonDirNorm);
                float2 moonUV = float2(dot(dir - moonDirNorm, mTanX), dot(dir - moonDirNorm, mTanY)) / max(sin(MOON_DISC_HALF_ANG), 1.0e-5);
                float3 moonTrans = sampleTransmittance(transmittanceLut, state.viewerRadiusKm, max(dir.y, 0.0));
                float3 moonRadiance = sampleDetailedMoon(moonUV, dir, moonTrans, day, moonUp, celestialVisibility, state.moonIlluminance, state.moonPhaseIndex);

                // Multiple Importance Sampling (Power Heuristic) for Moon:
                if (!isPrimaryRay && rayRoughness >= 0.005) {
                    float pLight = evalCelestialLightPdf(MOON_DISC_HALF_ANG);
                    float pSpec = evalGgxVndfPdf(1.0, max(dir.y, 0.05), rayRoughness);
                    float misBsdf = powerHeuristic(pSpec, pLight);
                    moonRadiance *= misBsdf;
                }
                col += moonRadiance;
            }
        }
    }

    storeSkyPayload(payload, bt709ToAcesCg(col));
}
