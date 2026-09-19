[[vk::binding(0, 0)]] [format("rgba16f")] public RWTexture2D<float4> outputImage;
[[vk::binding(1, 0)]] [format("rgba16f")] public RWTexture2D<float4> sourceImage;
[[vk::binding(2, 0)]] [format("rgba16f")] public RWTexture2D<float4> historyImage;
[[vk::binding(3, 0)]] [format("rg16f")] public RWTexture2D<float2> motionImage;
[[vk::binding(4, 0)]] [format("r32f")] public RWTexture2D<float> depthImage;
[[vk::binding(5, 0)]] [format("rgba16f")] public RWTexture2D<float4> normalImage;
