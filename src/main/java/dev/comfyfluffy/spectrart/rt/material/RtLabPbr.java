package dev.comfyfluffy.spectrart.rt.material;

/**
 * CPU reference decoder for LabPBR 1.3 and OldPBR / SEUS specular textures.
 * Performs calibrated physical material decoding (GGX roughness, physical metalness,
 * dielectric F0 normalization, emission, and subsurface scattering).
 */
public final class RtLabPbr {
    private RtLabPbr() {
    }

    public enum PbrFormat {
        AUTO_DETECT,
        LAB_PBR_1_3,
        OLD_PBR_SEUS
    }

    private static final float[][] METAL_N = {
            {2.9114f, 2.9497f, 2.5845f}, // 230: Iron
            {0.18299f, 0.42108f, 1.3734f}, // 231: Gold
            {1.3456f, 0.96521f, 0.61722f}, // 232: Aluminum
            {3.1071f, 3.1812f, 2.3230f}, // 233: Chrome
            {0.27105f, 0.67693f, 1.3164f}, // 234: Copper
            {1.9100f, 1.8300f, 1.4400f}, // 235: Lead
            {2.3757f, 2.0847f, 1.8453f}, // 236: Platinum
            {0.15943f, 0.14512f, 0.13547f}  // 237: Silver
    };
    private static final float[][] METAL_K = {
            {3.0893f, 2.9318f, 2.7670f},
            {3.4242f, 2.3459f, 1.7704f},
            {7.4746f, 6.3995f, 5.3031f},
            {3.3314f, 3.3291f, 3.1350f},
            {3.6092f, 2.6248f, 2.2921f},
            {3.5100f, 3.4000f, 3.1800f},
            {4.2655f, 3.7153f, 3.1365f},
            {3.9291f, 3.1900f, 2.3808f}
    };

    /** Decode normalized LabPBR 1.3 channels and linear albedo into physical surface parameters. */
    public static Specular decodeSpec(float red, float green, float blue, float alpha,
                                      float albedoR, float albedoG, float albedoB) {
        float smoothness = clamp01(red);
        // LabPBR red is perceptual smoothness; roughness = (1 - perceptualSmoothness)^2 is GGX alpha
        float roughness = (1.0f - smoothness) * (1.0f - smoothness);
        float g = clamp01(green) * 255.0f;
        float metalness;
        float f0r;
        float f0g;
        float f0b;
        if (g < 229.5f) {
            metalness = 0.0f;
            // LabPBR 1.3 spec: Green channel 0-229 encodes dielectric F0 reflectance [0.0 - 0.16].
            // Standard dielectrics (stone, grass, foliage, wood, dirt) have F0 approx 0.04 (4%).
            float dielectricF0 = (g <= 1.0f) ? 0.04f : ((green <= 0.16f) ? green : Math.min(0.16f, (g / 229.0f) * 0.16f));
            f0r = f0g = f0b = dielectricF0;
        } else if (g < 237.5f) {
            metalness = 1.0f;
            int metal = Math.round(g) - 230;
            f0r = metalF0(metal, 0);
            f0g = metalF0(metal, 1);
            f0b = metalF0(metal, 2);
        } else {
            // 238-255: Custom metallic material with albedo-tinted F0
            metalness = 1.0f;
            f0r = clamp01(albedoR);
            f0g = clamp01(albedoG);
            f0b = clamp01(albedoB);
        }

        // LabPBR alpha: 0-254 = emission [0.0 - 1.0], 255 = non-emissive
        float a = clamp01(alpha) * 255.0f;
        float emission = a < 254.5f ? a / 254.0f : 0.0f;
        // LabPBR blue: 0-64 = porosity, 65-255 = Subsurface Scattering
        float b = clamp01(blue) * 255.0f;
        float sss = b > 64.5f ? (b - 65.0f) / 190.0f : 0.0f;
        return new Specular(roughness, metalness, f0r, f0g, f0b, emission, sss);
    }

    /** Decode OldPBR / SEUS format: R=Smoothness, G=Metallic, B=Emissive, A=SSS */
    public static Specular decodeOldPbr(float red, float green, float blue, float alpha,
                                        float albedoR, float albedoG, float albedoB) {
        float smoothness = clamp01(red);
        float roughness = (1.0f - smoothness) * (1.0f - smoothness);
        float metalness = clamp01(green);
        float emission = clamp01(blue);
        float sss = clamp01(alpha);
        float f0r = metalness > 0.5f ? clamp01(albedoR) : 0.04f;
        float f0g = metalness > 0.5f ? clamp01(albedoG) : 0.04f;
        float f0b = metalness > 0.5f ? clamp01(albedoB) : 0.04f;
        return new Specular(roughness, metalness, f0r, f0g, f0b, emission, sss);
    }

    private static float metalF0(int metal, int channel) {
        if (metal < 0 || metal >= METAL_N.length) return 0.04f;
        float n = METAL_N[metal][channel];
        float k = METAL_K[metal][channel];
        float nm1 = n - 1.0f;
        float np1 = n + 1.0f;
        return (nm1 * nm1 + k * k) / (np1 * np1 + k * k);
    }

    private static float clamp01(float value) {
        return Math.max(0.0f, Math.min(1.0f, value));
    }

    public record Specular(float roughness, float metalness,
                           float f0r, float f0g, float f0b,
                           float emission, float sss) {
    }
}
