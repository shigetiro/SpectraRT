package dev.comfyfluffy.spectrart.rt.pipeline;

import dev.comfyfluffy.spectrart.rt.RtContext;
import dev.comfyfluffy.spectrart.rt.RtDebugLabels;
import org.joml.Matrix4fc;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.*;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;

import static dev.comfyfluffy.spectrart.rt.RtContext.check;

public final class RtRasterMotionPipeline {
    private static final String SHADER_PATH = "/spectrart/shaders/pipelines/raster_motion/main.comp.spv";
    private static final int PUSH_BYTES = 160;

    private final RtContext ctx;
    private final long descriptorSetLayout;
    private final long descriptorPool;
    private final long descriptorSet;
    private final long pipelineLayout;
    private final long pipeline;
    private long boundDepthView;
    private long boundColorView;
    private long boundMotionView;
    private long boundGDepthView;
    private long boundGNormalView;
    private long boundGAlbedoView;
    private boolean destroyed;

    private RtRasterMotionPipeline(RtContext ctx, long dsl, long pool, long set, long layout, long pipeline) {
        this.ctx = ctx;
        this.descriptorSetLayout = dsl;
        this.descriptorPool = pool;
        this.descriptorSet = set;
        this.pipelineLayout = layout;
        this.pipeline = pipeline;
    }

    public static RtRasterMotionPipeline create(RtContext ctx) {
        VkDevice vk = ctx.vk();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDescriptorSetLayoutBinding.Buffer binds = VkDescriptorSetLayoutBinding.calloc(6, stack);
            // 0: depth image (combined image sampler), 1: color image (combined image sampler),
            // 2: motion vector output (storage), 3: gDepth (storage), 4: gNormal (storage), 5: gAlbedo (storage)
            binds.get(0).binding(0).descriptorType(VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).stageFlags(VK10.VK_SHADER_STAGE_COMPUTE_BIT);
            binds.get(1).binding(1).descriptorType(VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).stageFlags(VK10.VK_SHADER_STAGE_COMPUTE_BIT);
            binds.get(2).binding(2).descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                    .descriptorCount(1).stageFlags(VK10.VK_SHADER_STAGE_COMPUTE_BIT);
            binds.get(3).binding(3).descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                    .descriptorCount(1).stageFlags(VK10.VK_SHADER_STAGE_COMPUTE_BIT);
            binds.get(4).binding(4).descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                    .descriptorCount(1).stageFlags(VK10.VK_SHADER_STAGE_COMPUTE_BIT);
            binds.get(5).binding(5).descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                    .descriptorCount(1).stageFlags(VK10.VK_SHADER_STAGE_COMPUTE_BIT);

            VkDescriptorSetLayoutCreateInfo dslci = VkDescriptorSetLayoutCreateInfo.calloc(stack).sType$Default().pBindings(binds);
            LongBuffer p = stack.mallocLong(1);
            check(VK10.vkCreateDescriptorSetLayout(vk, dslci, null, p), "vkCreateDescriptorSetLayout(raster motion)");
            long dsl = p.get(0);
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_DESCRIPTOR_SET_LAYOUT, dsl, "raster motion descriptor set layout");

            VkDescriptorPoolSize.Buffer poolSizes = VkDescriptorPoolSize.calloc(2, stack);
            poolSizes.get(0).type(VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(2);
            poolSizes.get(1).type(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).descriptorCount(4);
            VkDescriptorPoolCreateInfo dpci = VkDescriptorPoolCreateInfo.calloc(stack).sType$Default().maxSets(1).pPoolSizes(poolSizes);
            check(VK10.vkCreateDescriptorPool(vk, dpci, null, p), "vkCreateDescriptorPool(raster motion)");
            long pool = p.get(0);
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_DESCRIPTOR_POOL, pool, "raster motion descriptor pool");

            VkDescriptorSetAllocateInfo dsai = VkDescriptorSetAllocateInfo.calloc(stack).sType$Default()
                    .descriptorPool(pool).pSetLayouts(stack.longs(dsl));
            LongBuffer pSet = stack.mallocLong(1);
            check(VK10.vkAllocateDescriptorSets(vk, dsai, pSet), "vkAllocateDescriptorSets(raster motion)");
            long set = pSet.get(0);
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_DESCRIPTOR_SET, set, "raster motion descriptor set");

            VkPushConstantRange.Buffer pushRange = VkPushConstantRange.calloc(1, stack);
            pushRange.get(0).stageFlags(VK10.VK_SHADER_STAGE_COMPUTE_BIT).offset(0).size(PUSH_BYTES);
            VkPipelineLayoutCreateInfo plci = VkPipelineLayoutCreateInfo.calloc(stack).sType$Default()
                    .pSetLayouts(stack.longs(dsl)).pPushConstantRanges(pushRange);
            check(VK10.vkCreatePipelineLayout(vk, plci, null, p), "vkCreatePipelineLayout(raster motion)");
            long layout = p.get(0);
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_PIPELINE_LAYOUT, layout, "raster motion pipeline layout");

            long module = loadModule(vk, stack);
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_SHADER_MODULE, module, "raster motion shader module");
            VkPipelineShaderStageCreateInfo stage = VkPipelineShaderStageCreateInfo.calloc(stack).sType$Default()
                    .stage(VK10.VK_SHADER_STAGE_COMPUTE_BIT).module(module).pName(stack.UTF8("main"));
            VkComputePipelineCreateInfo.Buffer cpci = VkComputePipelineCreateInfo.calloc(1, stack).sType$Default()
                    .stage(stage).layout(layout);
            check(VK10.vkCreateComputePipelines(vk, 0L, cpci, null, p), "vkCreateComputePipelines(raster motion)");
            long pipeline = p.get(0);
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_PIPELINE, pipeline, "raster motion compute pipeline");

            VK10.vkDestroyShaderModule(vk, module, null);
            return new RtRasterMotionPipeline(ctx, dsl, pool, set, layout, pipeline);
        }
    }

    public void setImages(long depthView, long depthSampler, long colorView, long colorSampler,
                          long motionView, long gDepthView, long gNormalView, long gAlbedoView) {
        if (boundDepthView == depthView && boundColorView == colorView
                && boundMotionView == motionView && boundGDepthView == gDepthView
                && boundGNormalView == gNormalView && boundGAlbedoView == gAlbedoView) {
            return;
        }
        VkDevice vk = ctx.vk();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(6, stack);

            VkDescriptorImageInfo.Buffer depthInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK10.VK_IMAGE_LAYOUT_DEPTH_STENCIL_READ_ONLY_OPTIMAL)
                    .imageView(depthView)
                    .sampler(depthSampler);
            writes.get(0).sType$Default().dstSet(descriptorSet).dstBinding(0)
                    .descriptorType(VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).pImageInfo(depthInfo);

            VkDescriptorImageInfo.Buffer colorInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK10.VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .imageView(colorView)
                    .sampler(colorSampler);
            writes.get(1).sType$Default().dstSet(descriptorSet).dstBinding(1)
                    .descriptorType(VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).pImageInfo(colorInfo);

            VkDescriptorImageInfo.Buffer motionInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK10.VK_IMAGE_LAYOUT_GENERAL).imageView(motionView);
            writes.get(2).sType$Default().dstSet(descriptorSet).dstBinding(2)
                    .descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).pImageInfo(motionInfo);

            VkDescriptorImageInfo.Buffer gDepthInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK10.VK_IMAGE_LAYOUT_GENERAL).imageView(gDepthView);
            writes.get(3).sType$Default().dstSet(descriptorSet).dstBinding(3)
                    .descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).pImageInfo(gDepthInfo);

            VkDescriptorImageInfo.Buffer gNormalInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK10.VK_IMAGE_LAYOUT_GENERAL).imageView(gNormalView);
            writes.get(4).sType$Default().dstSet(descriptorSet).dstBinding(4)
                    .descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).pImageInfo(gNormalInfo);

            VkDescriptorImageInfo.Buffer gAlbedoInfo = VkDescriptorImageInfo.calloc(1, stack)
                    .imageLayout(VK10.VK_IMAGE_LAYOUT_GENERAL).imageView(gAlbedoView);
            writes.get(5).sType$Default().dstSet(descriptorSet).dstBinding(5)
                    .descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).pImageInfo(gAlbedoInfo);

            VK10.vkUpdateDescriptorSets(vk, writes, null);
            boundDepthView = depthView;
            boundColorView = colorView;
            boundMotionView = motionView;
            boundGDepthView = gDepthView;
            boundGNormalView = gNormalView;
            boundGAlbedoView = gAlbedoView;
        }
    }

    public void dispatch(VkCommandBuffer cmd, int width, int height,
                         Matrix4fc invViewProj, Matrix4fc prevViewProj,
                         float camDeltaX, float camDeltaY, float camDeltaZ,
                         float jitterX, float jitterY) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer pushBuf = stack.malloc(PUSH_BYTES);
            invViewProj.get(0, pushBuf);
            prevViewProj.get(64, pushBuf);
            pushBuf.putFloat(128, camDeltaX);
            pushBuf.putFloat(132, camDeltaY);
            pushBuf.putFloat(136, camDeltaZ);
            pushBuf.putFloat(140, 0f); // padding
            pushBuf.putFloat(144, jitterX);
            pushBuf.putFloat(148, jitterY);
            pushBuf.putFloat(152, (float) width);
            pushBuf.putFloat(156, (float) height);

            VK10.vkCmdBindPipeline(cmd, VK10.VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
            VK10.vkCmdBindDescriptorSets(cmd, VK10.VK_PIPELINE_BIND_POINT_COMPUTE, pipelineLayout, 0, stack.longs(descriptorSet), null);
            VK10.vkCmdPushConstants(cmd, pipelineLayout, VK10.VK_SHADER_STAGE_COMPUTE_BIT, 0, pushBuf);

            int groupX = (width + 15) / 16;
            int groupY = (height + 15) / 16;
            VK10.vkCmdDispatch(cmd, groupX, groupY, 1);
        }
    }

    public void destroy() {
        if (destroyed) return;
        destroyed = true;
        VkDevice vk = ctx.vk();
        VK10.vkDestroyPipeline(vk, pipeline, null);
        VK10.vkDestroyPipelineLayout(vk, pipelineLayout, null);
        VK10.vkDestroyDescriptorPool(vk, descriptorPool, null);
        VK10.vkDestroyDescriptorSetLayout(vk, descriptorSetLayout, null);
    }

    private static long loadModule(VkDevice vk, MemoryStack stack) {
        try (InputStream in = RtRasterMotionPipeline.class.getResourceAsStream(SHADER_PATH)) {
            if (in == null) {
                throw new IllegalStateException("Missing shader bytecode: " + SHADER_PATH);
            }
            byte[] bytes = in.readAllBytes();
            ByteBuffer buf = MemoryUtil.memAlloc(bytes.length);
            buf.put(bytes).flip();
            try {
                VkShaderModuleCreateInfo ci = VkShaderModuleCreateInfo.calloc(stack).sType$Default().pCode(buf);
                LongBuffer p = stack.mallocLong(1);
                check(VK10.vkCreateShaderModule(vk, ci, null, p), "vkCreateShaderModule(raster motion)");
                return p.get(0);
            } finally {
                MemoryUtil.memFree(buf);
            }
        } catch (IOException e) {
            throw new RuntimeException("Failed to read shader " + SHADER_PATH, e);
        }
    }
}
