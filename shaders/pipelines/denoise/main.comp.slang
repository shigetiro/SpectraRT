import bindings;

struct PushConstants {
    float alpha;
};
[[vk::push_constant]] PushConstants pc;

float luma(float3 c) {
    return dot(c, float3(0.2126, 0.7152, 0.0722));
}

// Convert RGB to YCoCg for robust perceptual clamping without color fringe distortion
float3 rgbToYCoCg(float3 c) {
    return float3(
         0.25 * c.r + 0.5 * c.g + 0.25 * c.b,
         0.5  * c.r             - 0.5  * c.b,
        -0.25 * c.r + 0.5 * c.g - 0.25 * c.b
    );
}

float3 yCoCgToRgb(float3 c) {
    return float3(
        c.x + c.y - c.z,
        c.x       + c.z,
        c.x - c.y - c.z
    );
}

[shader("compute")]
[numthreads(16, 16, 1)]
void main(uint3 tid : SV_DispatchThreadID) {
    uint width, height;
    outputImage.GetDimensions(width, height);
    if (tid.x >= width || tid.y >= height) return;

    int2 pix = int2(tid.xy);
    float4 centerRaw = sourceImage[pix];
    float centerDepth = depthImage[pix];
    float4 centerNormalRough = normalImage[pix];
    float3 centerNormal = centerNormalRough.xyz;
    float centerRough = centerNormalRough.w;
    float2 motion = motionImage[pix]; // In pixel units

    bool hasNormal = dot(centerNormal, centerNormal) > 0.1;

    // 1. Spatial 5x5 Edge-Avoiding Cross-Bilateral Filter (Geometry Guided)
    float3 sumColor = float3(0.0);
    float sumWeight = 0.0;
    
    float3 m1 = float3(0.0);
    float3 m2 = float3(0.0);
    int sampleCount = 0;

    // 5x5 Gaussian weights
    static const float kernel5[5] = { 0.06136, 0.24477, 0.38774, 0.24477, 0.06136 };

    for (int dy = -2; dy <= 2; dy++) {
        float wy = kernel5[dy + 2];
        for (int dx = -2; dx <= 2; dx++) {
            float wx = kernel5[dx + 2];
            int2 samplePix = clamp(pix + int2(dx, dy), int2(0), int2(width - 1, height - 1));
            float3 c = sourceImage[samplePix].rgb;
            float z = depthImage[samplePix];
            float3 n = normalImage[samplePix].xyz;

            // Depth edge-stopping (scale-invariant in reversed-Z)
            float depthDiff = abs(z - centerDepth) / max(centerDepth * 0.06 + 0.005, 0.002);
            float wZ = (centerDepth > 0.0001 && z > 0.0001) ? exp(-min(depthDiff * depthDiff, 16.0)) : 1.0;

            // Normal edge-stopping
            float wN = 1.0;
            if (hasNormal && dot(n, n) > 0.1) {
                float dotN = max(0.0, dot(n, centerNormal));
                wN = pow(dotN, 24.0);
            }

            float w = wZ * wN * wx * wy;
            sumColor += c * w;
            sumWeight += w;

            // Moments for variance bounding box in YCoCg space (using 3x3 inner core)
            if (abs(dx) <= 1 && abs(dy) <= 1) {
                float3 ycocg = rgbToYCoCg(c);
                m1 += ycocg;
                m2 += ycocg * ycocg;
                sampleCount++;
            }
        }
    }

    float3 spatialColor = (sumWeight > 1e-4) ? (sumColor / sumWeight) : centerRaw.rgb;

    // Variance bounding box in YCoCg space
    float3 mu = m1 / float(max(1, sampleCount));
    float3 sigma = sqrt(max(float3(0.0), (m2 / float(max(1, sampleCount))) - (mu * mu)));

    // Motion-adaptive variance bounding box for rock-solid temporal stability during camera movement
    float speed = length(motion);
    float boxGamma = lerp(3.2, 5.5, clamp(speed * 0.15, 0.0, 1.0));
    float3 boxMin = mu - sigma * boxGamma;
    float3 boxMax = mu + sigma * boxGamma;

    // 2. Temporal Reprojection with Bilinear History Fetch
    float2 historyPix = float2(pix) + motion;
    int2 h00 = int2(floor(historyPix));
    int2 h11 = h00 + int2(1, 1);

    float4 denoised;
    if (h00.x < 0 || h11.x >= int(width) || h00.y < 0 || h11.y >= int(height) || centerDepth <= 0.0001) {
        denoised = float4(spatialColor, 1.0);
    } else {
        float2 f = frac(historyPix);
        float4 s00 = historyImage[h00];
        float4 s10 = historyImage[int2(h11.x, h00.y)];
        float4 s01 = historyImage[int2(h00.x, h11.y)];
        float4 s11 = historyImage[h11];
        float4 history = lerp(lerp(s00, s10, f.x), lerp(s01, s11, f.x), f.y);

        if (history.a <= 0.0) {
            denoised = float4(spatialColor, 1.0);
        } else {
            // Clamp history in YCoCg space to eliminate color flicker & artifacts
            float3 historyYCoCg = rgbToYCoCg(history.rgb);
            float3 clampedYCoCg = clamp(historyYCoCg, boxMin, boxMax);
            float3 clampedHistory = max(float3(0.0), yCoCgToRgb(clampedYCoCg));

            float blendAlpha = lerp(clamp(pc.alpha, 0.03, 0.10), 0.06, clamp(speed * 0.10, 0.0, 1.0));
            float3 blended = lerp(clampedHistory, spatialColor, blendAlpha);
            denoised = float4(blended, 1.0);
        }
    }

    if (any(isnan(denoised.rgb)) || any(isinf(denoised.rgb))) {
        denoised = float4(spatialColor, 1.0);
    }

    outputImage[pix] = denoised;
}
