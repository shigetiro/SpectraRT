[[vk::binding(0, 0)]] [format("rgba16f")] public RWTexture2D<float4> outputImage;
[[vk::binding(1, 0)]] [format("rgba16f")] public RWTexture2D<float4> sourceImage;

struct PushConstants {
    uint2 renderSize;
    uint2 displaySize;
    float sharpness; // [0.0, 1.0]
    float padding;
};
[[vk::push_constant]] PushConstants pc;

float luma(float3 c) {
    return dot(c, float3(0.2126, 0.7152, 0.0722));
}

// Windowed Sinc / Lanczos-2 weight approximation
float lanczos2(float x) {
    if (x == 0.0) return 1.0;
    float d = abs(x);
    if (d >= 2.0) return 0.0;
    // Fast polynomial approximation of sin(pi*x)/(pi*x) * sin(pi*x/2)/(pi*x/2)
    float d2 = d * d;
    return (1.0 - 0.25 * d2) * (1.0 - 0.5 * d2 + 0.0625 * d2 * d2);
}

[shader("compute")]
[numthreads(16, 16, 1)]
void main(uint3 tid : SV_DispatchThreadID) {
    if (tid.x >= pc.displaySize.x || tid.y >= pc.displaySize.y) return;

    int2 outPix = int2(tid.xy);
    float2 scale = float2(pc.renderSize) / float2(pc.displaySize);
    float2 pos = (float2(outPix) + 0.5) * scale - 0.5;

    int2 p0 = int2(floor(pos));
    float2 f = pos - float2(p0);

    int maxW = int(pc.renderSize.x) - 1;
    int maxH = int(pc.renderSize.y) - 1;

    // Sample 12-tap neighborhood for edge-adaptive reconstruction
    // Inner 2x2 core
    float3 c00 = sourceImage[clamp(p0 + int2(0, 0), int2(0), int2(maxW, maxH))].rgb;
    float3 c10 = sourceImage[clamp(p0 + int2(1, 0), int2(0), int2(maxW, maxH))].rgb;
    float3 c01 = sourceImage[clamp(p0 + int2(0, 1), int2(0), int2(maxW, maxH))].rgb;
    float3 c11 = sourceImage[clamp(p0 + int2(1, 1), int2(0), int2(maxW, maxH))].rgb;

    // Surrounding outer taps
    float3 c_m10 = sourceImage[clamp(p0 + int2(-1, 0), int2(0), int2(maxW, maxH))].rgb;
    float3 c_20  = sourceImage[clamp(p0 + int2( 2, 0), int2(0), int2(maxW, maxH))].rgb;
    float3 c_0m1 = sourceImage[clamp(p0 + int2(0, -1), int2(0), int2(maxW, maxH))].rgb;
    float3 c_1m1 = sourceImage[clamp(p0 + int2(1, -1), int2(0), int2(maxW, maxH))].rgb;
    float3 c_02  = sourceImage[clamp(p0 + int2(0,  2), int2(0), int2(maxW, maxH))].rgb;
    float3 c_12  = sourceImage[clamp(p0 + int2(1,  2), int2(0), int2(maxW, maxH))].rgb;
    float3 c_m11 = sourceImage[clamp(p0 + int2(-1, 1), int2(0), int2(maxW, maxH))].rgb;
    float3 c_21  = sourceImage[clamp(p0 + int2( 2, 1), int2(0), int2(maxW, maxH))].rgb;

    // Luminances for gradient analysis
    float l00 = luma(c00), l10 = luma(c10), l01 = luma(c01), l11 = luma(c11);
    float lm10 = luma(c_m10), l20 = luma(c_20);
    float l0m1 = luma(c_0m1), l1m1 = luma(c_1m1);
    float l02 = luma(c_02), l12 = luma(c_12);
    float lm11 = luma(c_m11), l21 = luma(c_21);

    // Directional edge gradients
    float gx = (l10 - lm10) * (1.0 - f.y) + (l11 - lm11) * f.y + (l20 - l00) * (1.0 - f.y) + (l21 - l01) * f.y;
    float gy = (l01 - l0m1) * (1.0 - f.x) + (l11 - l1m1) * f.x + (l02 - l00) * (1.0 - f.x) + (l12 - l10) * f.x;

    float gLen = sqrt(gx * gx + gy * gy) + 1e-5;
    float2 dir = float2(gx, gy) / gLen;

    // Local bounding box to suppress ringing
    float3 boxMin = min(min(c00, c10), min(c01, c11));
    float3 boxMax = max(max(c00, c10), max(c01, c11));

    // Outer extension of bounding box
    boxMin = min(boxMin, min(min(c_m10, c_20), min(c_0m1, c_12)));
    boxMax = max(boxMax, max(max(c_m10, c_20), max(c_0m1, c_12)));

    // Edge-adaptive Lanczos accumulation across the 12 taps
    float3 accumColor = float3(0.0);
    float accumWeight = 0.0;

    static const int2 tapOffsets[12] = {
        int2(0, 0), int2(1, 0), int2(0, 1), int2(1, 1),
        int2(-1, 0), int2(2, 0), int2(0, -1), int2(1, -1),
        int2(0, 2), int2(1, 2), int2(-1, 1), int2(2, 1)
    };

    float3 tapColors[12] = {
        c00, c10, c01, c11,
        c_m10, c_20, c_0m1, c_1m1,
        c_02, c_12, c_m11, c_21
    };

    for (int i = 0; i < 12; i++) {
        float2 d = float2(tapOffsets[i]) - f;
        // Project distance along edge tangent and gradient normal
        float dt = dot(d, float2(-dir.y, dir.x)); // Along edge (lower blur)
        float dn = dot(d, dir);                   // Across edge (higher sharpen)

        float aniso = lerp(1.0, 1.45, saturate(gLen * 4.0));
        float dist = sqrt(dt * dt * (1.0 / aniso) + dn * dn * aniso);

        float w = lanczos2(dist);
        accumColor += tapColors[i] * w;
        accumWeight += w;
    }

    float3 upscaled = (accumWeight > 1e-4) ? (accumColor / accumWeight) : c00;
    upscaled = clamp(upscaled, boxMin, boxMax);

    // Robust Contrast Adaptive Sharpening (RCAS)
    float sharpness = clamp(pc.sharpness, 0.0, 1.0);
    if (sharpness > 0.01) {
        float3 cCross = (c00 + c10 + c01 + c11) * 0.25;
        float3 rcasMin = min(min(c00, c10), min(c01, c11));
        float3 rcasMax = max(max(c00, c10), max(c01, c11));
        float3 rcasRange = max(float3(1e-4), rcasMax - rcasMin);

        float peakSharpness = sharpness * 0.35;
        float3 delta = upscaled - cCross;
        float3 sharpened = upscaled + delta * peakSharpness;
        upscaled = clamp(sharpened, rcasMin, rcasMax);
    }

    outputImage[outPix] = float4(max(float3(0.0), upscaled), 1.0);
}
