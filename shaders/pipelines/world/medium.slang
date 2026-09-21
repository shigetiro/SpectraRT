// Participating media: SEUS PTGI HRR style physical water absorption and dielectric mediums.
module medium;

import world_common;

// Calibrated physical water absorption spectrum:
// Natural baseline absorption preserving realistic biome water colors without neon turquoise/cyan distortion
public static const float3 WATER_BASE_ABSORB = float3(0.240, 0.160, 0.025);

// Calibrated physical pure ice absorption spectrum:
// Gently absorbs red to create crystal-clear glacial azure ice without crushing red or causing neon green!
public static const float3 ICE_ABSORB_COEFF = float3(0.065, 0.024, 0.008);

public float3 waterExtinction(float3 tint, float clarity) {
    float c = clamp(clarity, 0.05, 1.0);
    // Reference distance at which the biome water color is achieved
    float dVis = 2.8 + 11.2 * c;
    float3 baseExtinction = WATER_BASE_ABSORB * (1.3 - 0.5 * c);
    float3 tintClamped = clamp(tint, float3(0.02), float3(0.98));
    // Physically accurate Beer-Lambert extinction derived directly from the biome water tint
    float3 tintExtinction = -log(tintClamped) / dVis;
    // Balance green and red extinction to prevent green runaway over yellow/brown dirt and sand
    float3 balancedTintExtinction = float3(tintExtinction.r, max(tintExtinction.g, tintExtinction.r * 0.72), tintExtinction.b);
    return max(balancedTintExtinction + baseExtinction * 0.40, float3(0.080, 0.055, 0.012));
}

public static const float VOLUME_TINT_REFERENCE_DISTANCE = 1.8; // blocks - rich stained glass color transmission
public float3 volumeExtinction(float3 tint, float transmission) {
    float3 blockTransmittance = clamp(tint * clamp(transmission, 0.1, 1.0), 1.0e-3, 1.0);
    return -log(blockTransmittance) / VOLUME_TINT_REFERENCE_DISTANCE;
}

public struct Medium {
    public float ior;
    public float3 extinction;
    public float3 scattering;
    public float g;
    public bool water;
};

public struct MediumStack {
    public Medium current;
    public Medium outer;
};

public Medium airMedium() {
    Medium m;
    m.ior = 1.0;
    m.extinction = float3(0.0, 0.0, 0.0);
    m.scattering = float3(0.0, 0.0, 0.0);
    m.g = 0.0;
    m.water = false;
    return m;
}

public MediumStack makeMediumStack(Medium start) {
    MediumStack s;
    s.current = start;
    s.outer = airMedium();
    return s;
}

public void mediumPush(inout MediumStack stack, Medium entered) {
    stack.outer = stack.current;
    stack.current = entered;
}

public void mediumPop(inout MediumStack stack) {
    stack.current = stack.outer;
    stack.outer = airMedium();
}

public Medium makeDielectricMedium(bool isWater, float ior, float3 tint, float transmission, float clarity, bool isIceMaterial = false) {
    Medium m;
    m.ior = ior;
    m.water = isWater;
    m.scattering = float3(0.0, 0.0, 0.0);
    m.g = 0.0;

    bool isIce = !isWater && (isIceMaterial || (ior > 1.28 && ior < 1.325));
    if (isWater) {
        m.extinction = waterExtinction(tint, clarity);
        m.g = 0.65;
    } else if (isIce) {
        // Physical ice: pure glacial Beer-Lambert absorption without self-illumination
        m.scattering = float3(0.0, 0.0, 0.0);
        m.extinction = ICE_ABSORB_COEFF;
        m.g = 0.0;
    } else {
        // Translucent stained glass / dielectrics: pure Beer-Lambert absorption
        m.extinction = volumeExtinction(tint, transmission);
        m.scattering = float3(0.0, 0.0, 0.0);
        m.g = 0.0;
    }
    return m;
}

public Medium makeDielectricMedium(bool isWater, float ior, float3 tint, float transmission) {
    return makeDielectricMedium(isWater, ior, tint, transmission, 0.85, false);
}

public Medium makeDielectricMedium(bool isWater, float ior, float3 tint, float transmission, bool isIceMaterial) {
    return makeDielectricMedium(isWater, ior, tint, transmission, 0.85, isIceMaterial);
}
