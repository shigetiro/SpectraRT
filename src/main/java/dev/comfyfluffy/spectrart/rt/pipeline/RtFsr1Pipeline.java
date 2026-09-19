package dev.comfyfluffy.spectrart.rt.pipeline;

import dev.comfyfluffy.spectrart.rt.RtContext;
import dev.comfyfluffy.spectrart.rt.RtDebugLabels;
import dev.comfyfluffy.spectrart.rt.accel.RtImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.*;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;

import static dev.comfyfluffy.spectrart.rt.RtContext.check;

/**
 * AMD FidelityFX Super Resolution 1.0 (FSR 1) spatial upscaler pipeline.
 *
 * <p>Executes Edge-Adaptive Spatial Upsampling (EASU) with integrated Robust Contrast-Adaptive
 * Sharpening (RCAS) from render resolution to display resolution.
 */
public final class RtFsr1Pipeline {
    private static final String SHADER_PATH = "/spectrart/shaders/pipelines/fsr1/main.comp.spv";
    private static final int PUSH_BYTES = 24; // uint2 renderSize, uint2 displaySize, float sharpness, float pad

    private final RtContext ctx;
    private final long descriptorSetLayout;
    private final long descriptorPool;
    private final long descriptorSet;
    private final long pipelineLayout;
    private final long pipeline;

    private long boundOutputView;
    private long boundSourceView;
    private boolean destroyed;

    private RtFsr1Pipeline(RtContext ctx, long dsl, long pool, long set, long layout, long pipeline) {
        this.ctx = ctx;
        this.descriptorSetLayout = dsl;
        this.descriptorPool = pool;
        this.descriptorSet = set;
        this.pipelineLayout = layout;
        this.pipeline = pipeline;
    }

    public static RtFsr1Pipeline create(RtContext ctx) {
        VkDevice vk = ctx.vk();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDescriptorSetLayoutBinding.Buffer binds = VkDescriptorSetLayoutBinding.calloc(2, stack);
            // 0: outputImage (storage), 1: sourceImage (storage)
            binds.get(0).binding(0).descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                    .descriptorCount(1).stageFlags(VK10.VK_SHADER_STAGE_COMPUTE_BIT);
            binds.get(1).binding(1).descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                    .descriptorCount(1).stageFlags(VK10.VK_SHADER_STAGE_COMPUTE_BIT);

            VkDescriptorSetLayoutCreateInfo dslci = VkDescriptorSetLayoutCreateInfo.calloc(stack).sType$Default().pBindings(binds);
            LongBuffer p = stack.mallocLong(1);
            check(VK10.vkCreateDescriptorSetLayout(vk, dslci, null, p), "vkCreateDescriptorSetLayout(fsr1)");
            long dsl = p.get(0);
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_DESCRIPTOR_SET_LAYOUT, dsl, "fsr1 descriptor set layout");

            VkDescriptorPoolSize.Buffer poolSizes = VkDescriptorPoolSize.calloc(1, stack);
            poolSizes.get(0).type(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).descriptorCount(2);
            VkDescriptorPoolCreateInfo dpci = VkDescriptorPoolCreateInfo.calloc(stack).sType$Default().maxSets(1).pPoolSizes(poolSizes);
            check(VK10.vkCreateDescriptorPool(vk, dpci, null, p), "vkCreateDescriptorPool(fsr1)");
            long pool = p.get(0);
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_DESCRIPTOR_POOL, pool, "fsr1 descriptor pool");

            VkDescriptorSetAllocateInfo dsai = VkDescriptorSetAllocateInfo.calloc(stack).sType$Default()
                    .descriptorPool(pool).pSetLayouts(stack.longs(dsl));
            LongBuffer pSet = stack.mallocLong(1);
            check(VK10.vkAllocateDescriptorSets(vk, dsai, pSet), "vkAllocateDescriptorSets(fsr1)");
            long set = pSet.get(0);
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_DESCRIPTOR_SET, set, "fsr1 descriptor set");

            VkPushConstantRange.Buffer pushRange = VkPushConstantRange.calloc(1, stack);
            pushRange.get(0).stageFlags(VK10.VK_SHADER_STAGE_COMPUTE_BIT).offset(0).size(PUSH_BYTES);
            VkPipelineLayoutCreateInfo plci = VkPipelineLayoutCreateInfo.calloc(stack).sType$Default()
                    .pSetLayouts(stack.longs(dsl)).pPushConstantRanges(pushRange);
            check(VK10.vkCreatePipelineLayout(vk, plci, null, p), "vkCreatePipelineLayout(fsr1)");
            long layout = p.get(0);
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_PIPELINE_LAYOUT, layout, "fsr1 pipeline layout");

            long module = loadModule(vk, stack);
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_SHADER_MODULE, module, "fsr1 shader module");
            VkPipelineShaderStageCreateInfo stage = VkPipelineShaderStageCreateInfo.calloc(stack).sType$Default()
                    .stage(VK10.VK_SHADER_STAGE_COMPUTE_BIT).module(module).pName(stack.UTF8("main"));
            VkComputePipelineCreateInfo.Buffer cpci = VkComputePipelineCreateInfo.calloc(1, stack).sType$Default()
                    .stage(stage).layout(layout);
            check(VK10.vkCreateComputePipelines(vk, 0L, cpci, null, p), "vkCreateComputePipelines(fsr1)");
            long pipeline = p.get(0);
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_PIPELINE, pipeline, "fsr1 compute pipeline");
            VK10.vkDestroyShaderModule(vk, module, null);

            return new RtFsr1Pipeline(ctx, dsl, pool, set, layout, pipeline);
        }
    }

    public void dispatch(VkCommandBuffer cmd, RtImage source, RtImage output,
                         int renderW, int renderH, int displayW, int displayH, float sharpness) {
        if (destroyed || renderW <= 0 || renderH <= 0 || displayW <= 0 || displayH <= 0) return;

        updateDescriptors(output.view, source.view);

        try (RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, "FSR 1 upscale");
             MemoryStack stack = MemoryStack.stackPush()) {
            VK10.vkCmdBindPipeline(cmd, VK10.VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
            VK10.vkCmdBindDescriptorSets(cmd, VK10.VK_PIPELINE_BIND_POINT_COMPUTE, pipelineLayout, 0,
                    stack.longs(descriptorSet), null);

            ByteBuffer pc = stack.malloc(PUSH_BYTES);
            pc.putInt(renderW);
            pc.putInt(renderH);
            pc.putInt(displayW);
            pc.putInt(displayH);
            pc.putFloat(sharpness);
            pc.putFloat(0.0f);
            pc.flip();
            VK10.vkCmdPushConstants(cmd, pipelineLayout, VK10.VK_SHADER_STAGE_COMPUTE_BIT, 0, pc);

            int groupX = (displayW + 15) / 16;
            int groupY = (displayH + 15) / 16;
            VK10.vkCmdDispatch(cmd, groupX, groupY, 1);
        }
    }

    private void updateDescriptors(long outputView, long sourceView) {
        if (outputView == boundOutputView && sourceView == boundSourceView) {
            return;
        }

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(2, stack);

            writeStorage(writes.get(0), descriptorSet, 0, outputView, stack);
            writeStorage(writes.get(1), descriptorSet, 1, sourceView, stack);

            VK10.vkUpdateDescriptorSets(ctx.vk(), writes, null);
        }

        boundOutputView = outputView;
        boundSourceView = sourceView;
    }

    private static void writeStorage(VkWriteDescriptorSet write, long set, int binding, long view, MemoryStack stack) {
        VkDescriptorImageInfo.Buffer info = VkDescriptorImageInfo.calloc(1, stack)
                .imageView(view)
                .imageLayout(VK10.VK_IMAGE_LAYOUT_GENERAL);
        write.sType$Default()
                .dstSet(set)
                .dstBinding(binding)
                .descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                .descriptorCount(1)
                .pImageInfo(info);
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
        try (InputStream in = RtFsr1Pipeline.class.getResourceAsStream(SHADER_PATH)) {
            if (in == null) {
                throw new IllegalStateException("Missing FSR 1 compute shader: " + SHADER_PATH);
            }
            byte[] bytes = in.readAllBytes();
            ByteBuffer buf = MemoryUtil.memAlloc(bytes.length);
            try {
                buf.put(bytes).flip();
                VkShaderModuleCreateInfo smci = VkShaderModuleCreateInfo.calloc(stack).sType$Default().pCode(buf);
                LongBuffer p = stack.mallocLong(1);
                check(VK10.vkCreateShaderModule(vk, smci, null, p), "vkCreateShaderModule(fsr1)");
                return p.get(0);
            } finally {
                MemoryUtil.memFree(buf);
            }
        } catch (IOException e) {
            throw new RuntimeException("Failed to load FSR 1 compute shader: " + SHADER_PATH, e);
        }
    }
}
