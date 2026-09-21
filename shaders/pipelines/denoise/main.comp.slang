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

    float centerLuma = luma(centerRaw.rgb);

    // 3x3 neighborhood luminance analysis to clamp isolated Monte Carlo fireflies
    float maxNeighborLuma = 0.0;
    for (int fcdy = -1; fcdy <= 1; fcdy++) {
        for (int fcdx = -1; fcdx <= 1; fcdx++) {
            if (fcdx == 0 && fcdy == 0) continue;
            int2 sp = clamp(pix + int2(fcdx, fcdy), int2(0), int2(width - 1, height - 1));
            float l = luma(sourceImage[sp].rgb);
            maxNeighborLuma = max(maxNeighborLuma, l);
        }
    }
    // Clamping threshold: isolated single-ray spikes (fireflies) are clamped to 2.5x the brightest neighbor + headroom
    float maxAllowedLuma = maxNeighborLuma * 2.5 + 0.3;
    if (centerLuma > maxAllowedLuma) {
        centerRaw.rgb *= (maxAllowedLuma / max(centerLuma, 1.0e-4));
        centerLuma = maxAllowedLuma;
    }

    // 1. Spatial 5x5 Cross-Bilateral Filter with Karis Tonemapped Weighting & Luminance Edge-Stopping
    float3 sumColor = float3(0.0);
    float sumWeight = 0.0;

    // 5x5 Gaussian weights
    static const float kernel5[5] = { 0.06136, 0.24477, 0.38774, 0.24477, 0.06136 };

    float tCenterLuma = centerLuma / (1.0 + centerLuma);

    for (int dy = -2; dy <= 2; dy++) {
        float wy = kernel5[dy + 2];
        for (int dx = -2; dx <= 2; dx++) {
            float wx = kernel5[dx + 2];
            int2 samplePix = clamp(pix + int2(dx, dy), int2(0), int2(width - 1, height - 1));
            float3 c = (dx == 0 && dy == 0) ? centerRaw.rgb : sourceImage[samplePix].rgb;
            float z = depthImage[samplePix];
            float3 n = normalImage[samplePix].xyz;

            // Karis tonemapped sample compression prevents extreme radiance spikes from dominating
            float sampleLuma = luma(c);
            float3 tonemappedSample = c / (1.0 + sampleLuma);
            float tSampleLuma = sampleLuma / (1.0 + sampleLuma);

            // Luminance edge-stopping: protects high-contrast texture patterns (leaves, bark, masonry) from blur
            float lumaDiff = abs(tSampleLuma - tCenterLuma);
            float wLuma = exp(-min(lumaDiff * lumaDiff * 24.0, 16.0));

            // Depth edge-stopping (scale-invariant in reversed-Z)
            float wZ = 1.0;
            if (centerDepth > 1.0e-5 && z > 1.0e-5) {
                float depthDiff = abs(z - centerDepth) / max(centerDepth * 0.08 + 0.003, 0.001);
                wZ = exp(-min(depthDiff * depthDiff, 16.0));
            } else if (centerDepth > 1.0e-5 || z > 1.0e-5) {
                // Strictly do not bleed across sky (z=0) and terrain (z>0) boundary
                wZ = 0.0;
            }

            // Normal edge-stopping
            float wN = 1.0;
            if (hasNormal && dot(n, n) > 0.1) {
                float dotN = max(0.0, dot(n, centerNormal));
                wN = pow(dotN, 8.0);
            }

            // Center sample boost: ensures original high-frequency detail is preserved
            float centerBoost = (dx == 0 && dy == 0) ? 2.5 : 1.0;

            float w = wZ * wN * wx * wy * wLuma * centerBoost;
            sumColor += tonemappedSample * w;
            sumWeight += w;
        }
    }

    float3 filteredTonemapped = (sumWeight > 1.0e-5) ? (sumColor / sumWeight) : (centerRaw.rgb / (1.0 + centerLuma));
    float3 spatialColor = filteredTonemapped / max(1.0 - luma(filteredTonemapped), 1.0e-4);

    // 2. Temporal Reprojection with Bilinear History Fetch
    float2 historyPix = float2(pix) + motion;
    int2 h00 = int2(floor(historyPix));
    int2 h11 = h00 + int2(1, 1);

    bool inBounds = (h00.x >= 0 && h11.x < int(width) && h00.y >= 0 && h11.y < int(height));

    float4 denoised;
    if (!inBounds) {
        denoised = float4(spatialColor, 1.0);
    } else {
        float2 f = frac(historyPix);
        float4 s00 = historyImage[h00];
        float4 s10 = historyImage[int2(h11.x, h00.y)];
        float4 s01 = historyImage[int2(h00.x, h11.y)];
        float4 s11 = historyImage[h11];
        float4 history = lerp(lerp(s00, s10, f.x), lerp(s01, s11, f.x), f.y);

        float prevHistoryLength = max(1.0, history.a);

        // Moments for variance bounding box in YCoCg space (using 3x3 core)
        float3 m1 = float3(0.0);
        float3 m2 = float3(0.0);
        for (int cdy = -1; cdy <= 1; cdy++) {
            for (int cdx = -1; cdx <= 1; cdx++) {
                int2 samplePix = clamp(pix + int2(cdx, cdy), int2(0), int2(width - 1, height - 1));
                float3 sc = (cdx == 0 && cdy == 0) ? centerRaw.rgb : sourceImage[samplePix].rgb;
                float3 ycocg = rgbToYCoCg(sc);
                m1 += ycocg;
                m2 += ycocg * ycocg;
            }
        }
        float3 mu = rgbToYCoCg(spatialColor);
        float3 sigma = sqrt(max(float3(0.0), (m2 / 9.0) - (m1 * m1 / 81.0)));

        float speed = length(motion);
        // Generous box gamma to preserve temporal stability and avoid clipping Monte Carlo samples
        float boxGamma = lerp(4.0, 7.0, clamp(speed * 0.10, 0.0, 1.0));
        float3 boxMin = mu - sigma * boxGamma - float3(0.02, 0.01, 0.01);
        float3 boxMax = mu + sigma * boxGamma + float3(0.02, 0.01, 0.01);

        float3 historyYCoCg = rgbToYCoCg(history.rgb);
        float3 clampedYCoCg = clamp(historyYCoCg, boxMin, boxMax);
        float3 clampedHistory = max(float3(0.0), yCoCgToRgb(clampedYCoCg));

        // History length tracking: accumulates up to 32 frames of light
        float newHistoryLength = min(prevHistoryLength + 1.0, 32.0);
        float baseAlpha = 1.0 / newHistoryLength;
        float blendAlpha = lerp(baseAlpha, max(baseAlpha, 0.12), clamp(speed * 0.10, 0.0, 1.0));
        blendAlpha = max(blendAlpha, pc.alpha);

        float3 blended = lerp(clampedHistory, spatialColor, blendAlpha);
        denoised = float4(blended, newHistoryLength);
    }

    if (any(isnan(denoised.rgb)) || any(isinf(denoised.rgb))) {
        denoised = float4(spatialColor, 1.0);
    }

    outputImage[pix] = denoised;
}
