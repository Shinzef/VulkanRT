package com.vulkanrt.sys;

import com.vulkanrt.VulkanRTMod;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;
import java.nio.ByteBuffer;

import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.KHRAccelerationStructure.VK_DESCRIPTOR_TYPE_ACCELERATION_STRUCTURE_KHR;
import static org.lwjgl.vulkan.KHRAccelerationStructure.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET_ACCELERATION_STRUCTURE_KHR;

public class RayTracingPipeline {

    private final VkDevice device;
    private long descriptorSetLayout;
    private long pipelineLayout;
    private long pipeline;
    private long descriptorPool;
    private long descriptorSet;

    private boolean initialized = false;

    public RayTracingPipeline(VkDevice device) {
        this.device = device;
    }

    public void init() {
        try (MemoryStack stack = stackPush()) {
            // 1. Descriptor Set Layout
            // Binding 0: Storage Image (Output)
            // Binding 1: Acceleration Structure (TLAS)
            // Binding 2: Uniform Buffer (Camera Data) - NEW
            VkDescriptorSetLayoutBinding.Buffer layoutBindings = VkDescriptorSetLayoutBinding.calloc(3, stack);

            // Image Binding
            layoutBindings.get(0)
                    .binding(0)
                    .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                    .descriptorCount(1)
                    .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);

            // AS Binding
            layoutBindings.get(1)
                    .binding(1)
                    .descriptorType(VK_DESCRIPTOR_TYPE_ACCELERATION_STRUCTURE_KHR)
                    .descriptorCount(1)
                    .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);

            // Camera UBO Binding
            layoutBindings.get(2)
                    .binding(2)
                    .descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
                    .descriptorCount(1)
                    .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);

            VkDescriptorSetLayoutCreateInfo layoutInfo = VkDescriptorSetLayoutCreateInfo.calloc(stack);
            layoutInfo.sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO);
            layoutInfo.pBindings(layoutBindings);

            LongBuffer pLayout = stack.mallocLong(1);
            if (vkCreateDescriptorSetLayout(device, layoutInfo, null, pLayout) != VK_SUCCESS) {
                throw new RuntimeException("Failed to create descriptor set layout");
            }
            descriptorSetLayout = pLayout.get(0);

            // 2. Pipeline Layout
            VkPipelineLayoutCreateInfo pipelineLayoutInfo = VkPipelineLayoutCreateInfo.calloc(stack);
            pipelineLayoutInfo.sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO);
            pipelineLayoutInfo.pSetLayouts(stack.longs(descriptorSetLayout));

            LongBuffer pPipelineLayout = stack.mallocLong(1);
            if (vkCreatePipelineLayout(device, pipelineLayoutInfo, null, pPipelineLayout) != VK_SUCCESS) {
                throw new RuntimeException("Failed to create pipeline layout");
            }
            pipelineLayout = pPipelineLayout.get(0);

            // 3. Shader
            VulkanRTMod.LOGGER.info("Compiling compute shader: shadow.comp");
            ByteBuffer shaderCode = ShaderCompiler.compileShader("shadow.comp");

            VkShaderModuleCreateInfo moduleInfo = VkShaderModuleCreateInfo.calloc(stack);
            moduleInfo.sType(VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO);
            moduleInfo.pCode(shaderCode);

            LongBuffer pShaderModule = stack.mallocLong(1);
            if (vkCreateShaderModule(device, moduleInfo, null, pShaderModule) != VK_SUCCESS) {
                throw new RuntimeException("Failed to create shader module");
            }
            long shaderModule = pShaderModule.get(0);

            VkComputePipelineCreateInfo.Buffer pipelineInfo = VkComputePipelineCreateInfo.calloc(1, stack);
            pipelineInfo.sType(VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO);
            pipelineInfo.stage().sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO);
            pipelineInfo.stage().stage(VK_SHADER_STAGE_COMPUTE_BIT);
            pipelineInfo.stage().module(shaderModule);
            pipelineInfo.stage().pName(stack.UTF8("main"));
            pipelineInfo.layout(pipelineLayout);

            LongBuffer pPipeline = stack.mallocLong(1);
            if (vkCreateComputePipelines(device, VK_NULL_HANDLE, pipelineInfo, null, pPipeline) != VK_SUCCESS) {
                throw new RuntimeException("Failed to create compute pipeline");
            }
            pipeline = pPipeline.get(0);

            vkDestroyShaderModule(device, shaderModule, null);

            // 4. Descriptor Pool
            // Increased pool size to accommodate UBO
            VkDescriptorPoolSize.Buffer poolSizes = VkDescriptorPoolSize.calloc(3, stack);
            poolSizes.get(0).type(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).descriptorCount(1);
            poolSizes.get(1).type(VK_DESCRIPTOR_TYPE_ACCELERATION_STRUCTURE_KHR).descriptorCount(1);
            poolSizes.get(2).type(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER).descriptorCount(1);

            VkDescriptorPoolCreateInfo poolInfo = VkDescriptorPoolCreateInfo.calloc(stack);
            poolInfo.sType(VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO);
            poolInfo.pPoolSizes(poolSizes);
            poolInfo.maxSets(1);

            LongBuffer pDescriptorPool = stack.mallocLong(1);
            if (vkCreateDescriptorPool(device, poolInfo, null, pDescriptorPool) != VK_SUCCESS) {
                throw new RuntimeException("Failed to create descriptor pool");
            }
            descriptorPool = pDescriptorPool.get(0);

            // 5. Descriptor Set
            VkDescriptorSetAllocateInfo allocInfo = VkDescriptorSetAllocateInfo.calloc(stack);
            allocInfo.sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO);
            allocInfo.descriptorPool(descriptorPool);
            allocInfo.pSetLayouts(stack.longs(descriptorSetLayout));

            LongBuffer pDescriptorSet = stack.mallocLong(1);
            if (vkAllocateDescriptorSets(device, allocInfo, pDescriptorSet) != VK_SUCCESS) {
                throw new RuntimeException("Failed to allocate descriptor set");
            }
            descriptorSet = pDescriptorSet.get(0);

            initialized = true;
            VulkanRTMod.LOGGER.info("Ray Tracing Pipeline Initialized!");
        }
    }

    public void updateDescriptorSets(SharedTextureManager textureManager) {
        if (!initialized)
            return;

        long tlas = 0;
        long cameraBuffer = 0;

        // Fetch Managers safely
        if (VulkanRTMod.getInstance() != null) {
            if (VulkanRTMod.getInstance().getAccelerationStructureManager() != null) {
                tlas = VulkanRTMod.getInstance().getAccelerationStructureManager().getTLAS();
            }
            if (VulkanRTMod.getInstance().getCameraManager() != null) {
                cameraBuffer = VulkanRTMod.getInstance().getCameraManager().getBufferHandle();
            }
        }

        try (MemoryStack stack = stackPush()) {
            // Prepare 3 descriptor writes
            VkWriteDescriptorSet.Buffer descriptorWrites = VkWriteDescriptorSet.calloc(3, stack);
            int writeCount = 0;

            // Write 0: The Image (Binding 0)
            VkDescriptorImageInfo.Buffer imageInfo = VkDescriptorImageInfo.calloc(1, stack);
            imageInfo.imageView(textureManager.getVulkanImageView());
            imageInfo.imageLayout(VK_IMAGE_LAYOUT_GENERAL);

            descriptorWrites.get(writeCount)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                    .dstSet(descriptorSet)
                    .dstBinding(0)
                    .dstArrayElement(0)
                    .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                    .descriptorCount(1)
                    .pImageInfo(imageInfo);
            writeCount++;

            // Write 1: The TLAS (Binding 1)
            if (tlas != 0) {
                VkWriteDescriptorSetAccelerationStructureKHR asInfo = VkWriteDescriptorSetAccelerationStructureKHR
                        .calloc(stack);
                asInfo.sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET_ACCELERATION_STRUCTURE_KHR);
                asInfo.pAccelerationStructures(stack.longs(tlas));

                descriptorWrites.get(writeCount)
                        .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                        .pNext(asInfo.address()) // Chain the AS info here
                        .dstSet(descriptorSet)
                        .dstBinding(1)
                        .dstArrayElement(0)
                        .descriptorType(VK_DESCRIPTOR_TYPE_ACCELERATION_STRUCTURE_KHR)
                        .descriptorCount(1);
                writeCount++;
            }

            // Write 2: Camera UBO (Binding 2)
            if (cameraBuffer != 0) {
                VkDescriptorBufferInfo.Buffer bufferInfo = VkDescriptorBufferInfo.calloc(1, stack);
                bufferInfo.buffer(cameraBuffer);
                bufferInfo.offset(0);
                bufferInfo.range(VK_WHOLE_SIZE);

                descriptorWrites.get(writeCount)
                        .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET)
                        .dstSet(descriptorSet)
                        .dstBinding(2)
                        .dstArrayElement(0)
                        .descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
                        .descriptorCount(1)
                        .pBufferInfo(bufferInfo);
                writeCount++;
            }

            // Set the correct limit
            descriptorWrites.limit(writeCount);

            vkUpdateDescriptorSets(device, descriptorWrites, null);
        }
    }

    public void dispatch(VkCommandBuffer commandBuffer, int width, int height) {
        if (!initialized)
            return;

        vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
        vkCmdBindDescriptorSets(commandBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, pipelineLayout, 0,
                MemoryStack.stackGet().longs(descriptorSet), null);

        vkCmdDispatch(commandBuffer, (int) Math.ceil(width / 8.0), (int) Math.ceil(height / 8.0), 1);
    }

    public void cleanup() {
        if (device == null)
            return;

        if (pipeline != 0)
            vkDestroyPipeline(device, pipeline, null);
        if (pipelineLayout != 0)
            vkDestroyPipelineLayout(device, pipelineLayout, null);
        if (descriptorPool != 0)
            vkDestroyDescriptorPool(device, descriptorPool, null);
        if (descriptorSetLayout != 0)
            vkDestroyDescriptorSetLayout(device, descriptorSetLayout, null);

        initialized = false;
    }
}