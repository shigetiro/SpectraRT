// Participating media: SEUS PTGI HRR style physical water absorption and dielectric mediums.
module medium;

import world_common;

// Calibrated physical water absorption spectrum (Smith & Baker 1981 / Pope & Fry 1997 / Jerlov Type I/II):
// Strong red absorption, weak green absorption, minimal blue absorption -> crystal azure/cyan water
public static const float3 WATER_ABSORB_COEFF = float3(0.380, 0.065, 0.020);

// Calibrated physical pure ice absorption spectrum:
// Gently absorbs red to create crystal-clear glacial azure ice without crushing red or causing neon green!
public static const float3 ICE_ABSORB_COEFF = float3(0.065, 0.024, 0.008);

public float3 waterExtinction(float3 tint, float clarity) {
    float c = clamp(clarity, 0.05, 1.0);
    float dVis = 4.0 + 16.0 * c;
    float3 baseExtinction = WATER_ABSORB_COEFF * (1.6 - 0.8 * c);
    float3 tintClamped = clamp(tint, float3(0.04), float3(0.96));
    float3 tintExtinction = -log(tintClamped) / dVis;
    return max(baseExtinction + tintExtinction * 0.5, float3(0.035, 0.012, 0.005));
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
