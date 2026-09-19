[[vk::binding(0, 0)]] public Sampler2D depthTexture;
[[vk::binding(1, 0)]] public Sampler2D colorTexture;
[[vk::binding(2, 0)]] [format("rg16f")] public RWTexture2D<float2> motionImage;
[[vk::binding(3, 0)]] [format("r32f")] public RWTexture2D<float> gDepth;
[[vk::binding(4, 0)]] [format("rgba16f")] public RWTexture2D<float4> gNormal;
[[vk::binding(5, 0)]] [format("rgba16f")] public RWTexture2D<float4> gAlbedo;

public struct RasterMotionPush {
    public float4x4 invViewProj;
    public float4x4 prevViewProj;
    public float3   camDelta;
    public float    padding;
    public float2   jitter;
    public float2   renderSize;
};

[[vk::push_constant]] RasterMotionPush pc;

// Helper to reconstruct camera-relative 3D position from UV and reversed-Z depth
float3 unprojectPos(float2 uv, float depth, float3 nearP, float3 dir) {
    if (depth <= 1.0e-5) {
        return nearP + dir * 10000.0;
    }
    float2 ndc = float2(uv.x * 2.0 - 1.0, 1.0 - uv.y * 2.0);
    float4 worldPosH = mul(pc.invViewProj, float4(ndc.x, ndc.y, depth, 1.0));
    if (abs(worldPosH.w) <= 1.0e-6) {
        return nearP + dir * 10000.0;
    }
    return worldPosH.xyz / worldPosH.w;
}

// Convert sRGB to ACEScg
static const float3 BT709_TO_ACESCG_R = float3(0.613097, 0.339523, 0.047379);
static const float3 BT709_TO_ACESCG_G = float3(0.070194, 0.916354, 0.013452);
static const float3 BT709_TO_ACESCG_B = float3(0.020616, 0.109570, 0.869814);

float srgbToLinearChannel(float c) {
    return c <= 0.04045 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4);
}

float3 srgbToAcesCg(float3 srgb) {
    float3 lin = float3(srgbToLinearChannel(srgb.r), srgbToLinearChannel(srgb.g), srgbToLinearChannel(srgb.b));
    return float3(
        dot(lin, BT709_TO_ACESCG_R),
        dot(lin, BT709_TO_ACESCG_G),
        dot(lin, BT709_TO_ACESCG_B)
    );
}

[shader("compute")]
[numthreads(16, 16, 1)]
void main(uint3 dispatchId : SV_DispatchThreadID) {
    int2 pix = int2(dispatchId.xy);
    if (pix.x >= int(pc.renderSize.x) || pix.y >= int(pc.renderSize.y)) {
        return;
    }

    float2 texelSize = 1.0 / pc.renderSize;
    float2 uv = (float2(pix) + 0.5) * texelSize;
    float depth = depthTexture.SampleLevel(uv, 0.0).r;

    // Store reversed-Z depth for DLSS / DLSS-FG / debug view
    gDepth[pix] = depth;

    // Sample raster color and write ACEScg albedo
    float4 col = colorTexture.SampleLevel(uv, 0.0);
    gAlbedo[pix] = float4(srgbToAcesCg(clamp(col.rgb, 0.0, 1.0)), 1.0);

    float2 ndc = float2(uv.x * 2.0 - 1.0, 1.0 - uv.y * 2.0);

    // Unproject primary near & far ray endpoints (reversed-Z: near=1.0, far=0.0)
    float4 nearH = mul(pc.invViewProj, float4(ndc.x, ndc.y, 1.0, 1.0));
    float4 farH = mul(pc.invViewProj, float4(ndc.x, ndc.y, 0.0, 1.0));
    float3 nearP = nearH.xyz / nearH.w;
    float3 farP = farH.xyz / farH.w;
    float3 dir = normalize(farP - nearP);

    // Unproject depth to reconstruct camera-relative 3D position
    float3 hitCamRel = unprojectPos(uv, depth, nearP, dir);

    // Reconstruct geometric surface normal from depth buffer neighborhood
    float3 normal = float3(0.0, 0.0, 0.0);
    if (depth > 1.0e-5) {
        float2 uvR = uv + float2(texelSize.x, 0.0);
        float2 uvL = uv - float2(texelSize.x, 0.0);
        float2 uvD = uv + float2(0.0, texelSize.y);
        float2 uvU = uv - float2(0.0, texelSize.y);

        float dR = depthTexture.SampleLevel(uvR, 0.0).r;
        float dL = depthTexture.SampleLevel(uvL, 0.0).r;
        float dD = depthTexture.SampleLevel(uvD, 0.0).r;
        float dU = depthTexture.SampleLevel(uvU, 0.0).r;

        float3 pC = hitCamRel;
        float3 pR = unprojectPos(uvR, dR, nearP, dir);
        float3 pL = unprojectPos(uvL, dL, nearP, dir);
        float3 pD = unprojectPos(uvD, dD, nearP, dir);
        float3 pU = unprojectPos(uvU, dU, nearP, dir);

        // Select the smallest depth delta on each axis to avoid crossing depth discontinuities / silhouettes
        float3 dx = (abs(dR - depth) < abs(dL - depth)) ? (pR - pC) : (pC - pL);
        float3 dy = (abs(dD - depth) < abs(dU - depth)) ? (pD - pC) : (pC - pU);

        float3 n = cross(dy, dx);
        float len = length(n);
        if (len > 1.0e-6) {
            normal = n / len;
            // Ensure normal faces towards camera
            if (dot(normal, dir) > 0.0) {
                normal = -normal;
            }
        }
    }
    gNormal[pix] = float4(normal, 0.0);

    // Reproject to previous frame's clip space
    float4 prevClip = mul(pc.prevViewProj, float4(hitCamRel + pc.camDelta, 1.0));
    float2 motionPixels;
    if (prevClip.w > 0.0) {
        float2 prevNdc = prevClip.xy / prevClip.w;
        motionPixels = float2(
            (prevNdc.x - ndc.x) * 0.5 * pc.renderSize.x,
            (ndc.y - prevNdc.y) * 0.5 * pc.renderSize.y
        ) - pc.jitter;
    } else {
        motionPixels = float2(0.0, 0.0);
    }

    motionImage[pix] = motionPixels;
}
