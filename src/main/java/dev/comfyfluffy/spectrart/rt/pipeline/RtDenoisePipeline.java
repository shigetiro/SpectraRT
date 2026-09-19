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
 * Spatiotemporal cross-bilateral variance-guided denoiser pipeline.
 *
 * <p>Executes {@code spectrart/shaders/pipelines/denoise/main.comp.spv} on raw 1-SPP ray-traced
 * radiance, utilizing screen-space motion vectors, linear depth, and geometric normals to
 * filter Monte Carlo variance while preserving sharp edges and specular highlights.
 */
public final class RtDenoisePipeline {
    private static final String SHADER_PATH = "/spectrart/shaders/pipelines/denoise/main.comp.spv";
    private static final int PUSH_BYTES = Float.BYTES; // float alpha

    private final RtContext ctx;
    private final long descriptorSetLayout;
    private final long descriptorPool;
    private final long descriptorSet;
    private final long pipelineLayout;
    private final long pipeline;

    // History ping-pong buffers at render resolution
    private RtImage history0;
    private RtImage history1;
    private int historyWidth = -1;
    private int historyHeight = -1;
    private boolean historyPingPong = false;
    private boolean historyValid = false;

    private long boundOutputView;
    private long boundSourceView;
    private long boundHistoryView;
    private long boundMotionView;
    private long boundDepthView;
    private long boundNormalView;
    private boolean destroyed;

    private RtDenoisePipeline(RtContext ctx, long dsl, long pool, long set, long layout, long pipeline) {
        this.ctx = ctx;
        this.descriptorSetLayout = dsl;
        this.descriptorPool = pool;
        this.descriptorSet = set;
        this.pipelineLayout = layout;
        this.pipeline = pipeline;
    }

    public static RtDenoisePipeline create(RtContext ctx) {
        VkDevice vk = ctx.vk();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // 6 Storage Image bindings:
            // 0: outputImage, 1: sourceImage, 2: historyImage, 3: motionImage, 4: depthImage, 5: normalImage
            VkDescriptorSetLayoutBinding.Buffer binds = VkDescriptorSetLayoutBinding.calloc(6, stack);
            for (int i = 0; i < 6; i++) {
                binds.get(i).binding(i)
                        .descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                        .descriptorCount(1)
                        .stageFlags(VK10.VK_SHADER_STAGE_COMPUTE_BIT);
            }

            VkDescriptorSetLayoutCreateInfo dslci = VkDescriptorSetLayoutCreateInfo.calloc(stack).sType$Default().pBindings(binds);
            LongBuffer p = stack.mallocLong(1);
            check(VK10.vkCreateDescriptorSetLayout(vk, dslci, null, p), "vkCreateDescriptorSetLayout(denoiser)");
            long dsl = p.get(0);
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_DESCRIPTOR_SET_LAYOUT, dsl, "denoiser descriptor set layout");

            VkDescriptorPoolSize.Buffer poolSizes = VkDescriptorPoolSize.calloc(1, stack);
            poolSizes.get(0).type(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).descriptorCount(6);
            VkDescriptorPoolCreateInfo dpci = VkDescriptorPoolCreateInfo.calloc(stack).sType$Default().maxSets(1).pPoolSizes(poolSizes);
            check(VK10.vkCreateDescriptorPool(vk, dpci, null, p), "vkCreateDescriptorPool(denoiser)");
            long pool = p.get(0);
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_DESCRIPTOR_POOL, pool, "denoiser descriptor pool");

            VkDescriptorSetAllocateInfo dsai = VkDescriptorSetAllocateInfo.calloc(stack).sType$Default()
                    .descriptorPool(pool).pSetLayouts(stack.longs(dsl));
            LongBuffer pSet = stack.mallocLong(1);
            check(VK10.vkAllocateDescriptorSets(vk, dsai, pSet), "vkAllocateDescriptorSets(denoiser)");
            long set = pSet.get(0);
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_DESCRIPTOR_SET, set, "denoiser descriptor set");

            VkPushConstantRange.Buffer pushRange = VkPushConstantRange.calloc(1, stack);
            pushRange.get(0).stageFlags(VK10.VK_SHADER_STAGE_COMPUTE_BIT).offset(0).size(PUSH_BYTES);
            VkPipelineLayoutCreateInfo plci = VkPipelineLayoutCreateInfo.calloc(stack).sType$Default()
                    .pSetLayouts(stack.longs(dsl)).pPushConstantRanges(pushRange);
            check(VK10.vkCreatePipelineLayout(vk, plci, null, p), "vkCreatePipelineLayout(denoiser)");
            long layout = p.get(0);
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_PIPELINE_LAYOUT, layout, "denoiser pipeline layout");

            long module = loadModule(vk, stack);
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_SHADER_MODULE, module, "denoiser shader module");
            VkPipelineShaderStageCreateInfo stage = VkPipelineShaderStageCreateInfo.calloc(stack).sType$Default()
                    .stage(VK10.VK_SHADER_STAGE_COMPUTE_BIT).module(module).pName(stack.UTF8("main"));
            VkComputePipelineCreateInfo.Buffer cpci = VkComputePipelineCreateInfo.calloc(1, stack).sType$Default()
                    .stage(stage).layout(layout);
            check(VK10.vkCreateComputePipelines(vk, 0L, cpci, null, p), "vkCreateComputePipelines(denoiser)");
            long pipeline = p.get(0);
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_PIPELINE, pipeline, "denoiser compute pipeline");
            VK10.vkDestroyShaderModule(vk, module, null);

            return new RtDenoisePipeline(ctx, dsl, pool, set, layout, pipeline);
        }
    }

    public void ensureResources(int width, int height) {
        if (history0 != null && historyWidth == width && historyHeight == height) {
            return;
        }
        destroyHistory();
        historyWidth = width;
        historyHeight = height;
        history0 = ctx.createStorageImage(width, height, VK10.VK_FORMAT_R16G16B16A16_SFLOAT, "denoiser history 0 " + width + "x" + height);
        history1 = ctx.createStorageImage(width, height, VK10.VK_FORMAT_R16G16B16A16_SFLOAT, "denoiser history 1 " + width + "x" + height);
        historyPingPong = false;
        historyValid = false;
        boundOutputView = 0L;
        boundSourceView = 0L;
        boundHistoryView = 0L;
        boundMotionView = 0L;
        boundDepthView = 0L;
        boundNormalView = 0L;
    }

    public void requestResetHistory() {
        historyValid = false;
    }

    public void dispatch(VkCommandBuffer cmd, int width, int height,
                         RtImage output, RtImage source,
                         RtImage motion, RtImage depth, RtImage normal,
                         float alpha) {
        if (destroyed || width <= 0 || height <= 0) return;
        ensureResources(width, height);

        RtImage readHistory = historyPingPong ? history1 : history0;
        RtImage writeHistory = historyPingPong ? history0 : history1;

        // If history is not valid (first frame or reset), point readHistory to source
        long readHistView = historyValid ? readHistory.view : source.view;

        updateDescriptors(output.view, source.view, readHistView, motion.view, depth.view, normal.view);

        try (RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, "denoise evaluate");
             MemoryStack stack = MemoryStack.stackPush()) {
            VK10.vkCmdBindPipeline(cmd, VK10.VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
            VK10.vkCmdBindDescriptorSets(cmd, VK10.VK_PIPELINE_BIND_POINT_COMPUTE, pipelineLayout, 0,
                    stack.longs(descriptorSet), null);

            ByteBuffer pc = stack.malloc(PUSH_BYTES);
            pc.putFloat(historyValid ? alpha : 1.0f); // if no history, use 1.0f blend (full fresh spatial)
            pc.flip();
            VK10.vkCmdPushConstants(cmd, pipelineLayout, VK10.VK_SHADER_STAGE_COMPUTE_BIT, 0, pc);

            int groupX = (width + 15) / 16;
            int groupY = (height + 15) / 16;
            VK10.vkCmdDispatch(cmd, groupX, groupY, 1);

            // Copy denoised result into writeHistory for the next frame
            copyImage(cmd, stack, output, writeHistory, width, height);

            historyPingPong = !historyPingPong;
            historyValid = true;
        }
    }

    private void updateDescriptors(long outputView, long sourceView, long historyView,
                                   long motionView, long depthView, long normalView) {
        if (outputView == boundOutputView && sourceView == boundSourceView
                && historyView == boundHistoryView && motionView == boundMotionView
                && depthView == boundDepthView && normalView == boundNormalView) {
            return;
        }

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(6, stack);

            writeStorage(writes.get(0), descriptorSet, 0, outputView, stack);
            writeStorage(writes.get(1), descriptorSet, 1, sourceView, stack);
            writeStorage(writes.get(2), descriptorSet, 2, historyView, stack);
            writeStorage(writes.get(3), descriptorSet, 3, motionView, stack);
            writeStorage(writes.get(4), descriptorSet, 4, depthView, stack);
            writeStorage(writes.get(5), descriptorSet, 5, normalView, stack);

            VK10.vkUpdateDescriptorSets(ctx.vk(), writes, null);
        }

        boundOutputView = outputView;
        boundSourceView = sourceView;
        boundHistoryView = historyView;
        boundMotionView = motionView;
        boundDepthView = depthView;
        boundNormalView = normalView;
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

    private static void copyImage(VkCommandBuffer cmd, MemoryStack stack, RtImage src, RtImage dst, int width, int height) {
        VkImageMemoryBarrier.Buffer barriers = VkImageMemoryBarrier.calloc(2, stack);

        // Transition src to TRANSFER_SRC
        barriers.get(0).sType$Default()
                .srcAccessMask(VK10.VK_ACCESS_SHADER_WRITE_BIT)
                .dstAccessMask(VK10.VK_ACCESS_TRANSFER_READ_BIT)
                .oldLayout(VK10.VK_IMAGE_LAYOUT_GENERAL)
                .newLayout(VK10.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL)
                .srcQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED)
                .dstQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED)
                .image(src.image);
        barriers.get(0).subresourceRange()
                .aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT)
                .baseMipLevel(0).levelCount(1)
                .baseArrayLayer(0).layerCount(1);

        // Transition dst to TRANSFER_DST
        barriers.get(1).sType$Default()
                .srcAccessMask(0)
                .dstAccessMask(VK10.VK_ACCESS_TRANSFER_WRITE_BIT)
                .oldLayout(VK10.VK_IMAGE_LAYOUT_UNDEFINED)
                .newLayout(VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
                .srcQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED)
                .dstQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED)
                .image(dst.image);
        barriers.get(1).subresourceRange()
                .aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT)
                .baseMipLevel(0).levelCount(1)
                .baseArrayLayer(0).layerCount(1);

        VK10.vkCmdPipelineBarrier(cmd,
                VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                VK10.VK_PIPELINE_STAGE_TRANSFER_BIT,
                0, null, null, barriers);

        VkImageCopy.Buffer copy = VkImageCopy.calloc(1, stack);
        copy.srcSubresource().aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).layerCount(1);
        copy.dstSubresource().aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).layerCount(1);
        copy.extent().width(width).height(height).depth(1);

        VK10.vkCmdCopyImage(cmd,
                src.image, VK10.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                dst.image, VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                copy);

        // Restore src and dst back to GENERAL
        barriers.get(0).srcAccessMask(VK10.VK_ACCESS_TRANSFER_READ_BIT)
                .dstAccessMask(VK10.VK_ACCESS_SHADER_READ_BIT | VK10.VK_ACCESS_SHADER_WRITE_BIT)
                .oldLayout(VK10.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL)
                .newLayout(VK10.VK_IMAGE_LAYOUT_GENERAL);
        barriers.get(1).srcAccessMask(VK10.VK_ACCESS_TRANSFER_WRITE_BIT)
                .dstAccessMask(VK10.VK_ACCESS_SHADER_READ_BIT | VK10.VK_ACCESS_SHADER_WRITE_BIT)
                .oldLayout(VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
                .newLayout(VK10.VK_IMAGE_LAYOUT_GENERAL);

        VK10.vkCmdPipelineBarrier(cmd,
                VK10.VK_PIPELINE_STAGE_TRANSFER_BIT,
                VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                0, null, null, barriers);
    }

    private void destroyHistory() {
        if (history0 != null) {
            history0.destroy();
            history0 = null;
        }
        if (history1 != null) {
            history1.destroy();
            history1 = null;
        }
        historyWidth = -1;
        historyHeight = -1;
        historyValid = false;
    }

    public void destroy() {
        if (destroyed) return;
        destroyed = true;
        destroyHistory();
        VkDevice vk = ctx.vk();
        VK10.vkDestroyPipeline(vk, pipeline, null);
        VK10.vkDestroyPipelineLayout(vk, pipelineLayout, null);
        VK10.vkDestroyDescriptorPool(vk, descriptorPool, null);
        VK10.vkDestroyDescriptorSetLayout(vk, descriptorSetLayout, null);
    }

    private static long loadModule(VkDevice vk, MemoryStack stack) {
        try (InputStream in = RtDenoisePipeline.class.getResourceAsStream(SHADER_PATH)) {
            if (in == null) {
                throw new IllegalStateException("Missing denoiser compute shader: " + SHADER_PATH);
            }
            byte[] bytes = in.readAllBytes();
            ByteBuffer buf = MemoryUtil.memAlloc(bytes.length);
            try {
                buf.put(bytes).flip();
                VkShaderModuleCreateInfo smci = VkShaderModuleCreateInfo.calloc(stack).sType$Default().pCode(buf);
                LongBuffer p = stack.mallocLong(1);
                check(VK10.vkCreateShaderModule(vk, smci, null, p), "vkCreateShaderModule(denoiser)");
                return p.get(0);
            } finally {
                MemoryUtil.memFree(buf);
            }
        } catch (IOException e) {
            throw new RuntimeException("Failed to load denoiser compute shader: " + SHADER_PATH, e);
        }
    }
}
