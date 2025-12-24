package com.vulkanrt.sys;

import com.vulkanrt.VulkanRTMod;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.JNI;
import org.lwjgl.vulkan.*;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;

import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.util.shaderc.Shaderc.shaderc_compute_shader;

public class RayTracingPipeline {
    private final long device;
    
    private long pipeline;
    private long pipelineLayout;
    private long descriptorSetLayout;
    private long descriptorPool;
    private long descriptorSet;
    
    private long commandPool;
    private VkCommandBuffer commandBuffer; // Keep object for VK10 calls
    private long queue; 
    
    // Core Function Pointers (Only keeping ones we use via JNI for creation)
    private final long vkCreateShaderModuleAddr;
    private final long vkCreateDescriptorSetLayoutAddr;
    private final long vkCreatePipelineLayoutAddr;
    private final long vkCreateComputePipelinesAddr;
    private final long vkDestroyShaderModuleAddr;
    private final long vkCreateDescriptorPoolAddr;
    private final long vkAllocateDescriptorSetsAddr;
    private final long vkUpdateDescriptorSetsAddr;
    private final long vkCreateCommandPoolAddr;
    private final long vkAllocateCommandBuffersAddr;
    
    // Cleanup Pointers
    private final long vkDestroyPipelineAddr;
    private final long vkDestroyPipelineLayoutAddr;
    private final long vkDestroyDescriptorSetLayoutAddr;
    private final long vkDestroyDescriptorPoolAddr;
    private final long vkDestroyCommandPoolAddr;

    public RayTracingPipeline(long device) {
        this.device = device;
        
        long getProcAddr = VK.getFunctionProvider().getFunctionAddress("vkGetDeviceProcAddr");
        
        // Load Pointers
        this.vkCreateShaderModuleAddr = getFunc(device, getProcAddr, "vkCreateShaderModule");
        this.vkCreateDescriptorSetLayoutAddr = getFunc(device, getProcAddr, "vkCreateDescriptorSetLayout");
        this.vkCreatePipelineLayoutAddr = getFunc(device, getProcAddr, "vkCreatePipelineLayout");
        this.vkCreateComputePipelinesAddr = getFunc(device, getProcAddr, "vkCreateComputePipelines");
        this.vkDestroyShaderModuleAddr = getFunc(device, getProcAddr, "vkDestroyShaderModule");
        this.vkCreateDescriptorPoolAddr = getFunc(device, getProcAddr, "vkCreateDescriptorPool");
        this.vkAllocateDescriptorSetsAddr = getFunc(device, getProcAddr, "vkAllocateDescriptorSets");
        this.vkUpdateDescriptorSetsAddr = getFunc(device, getProcAddr, "vkUpdateDescriptorSets");
        this.vkCreateCommandPoolAddr = getFunc(device, getProcAddr, "vkCreateCommandPool");
        this.vkAllocateCommandBuffersAddr = getFunc(device, getProcAddr, "vkAllocateCommandBuffers");
        
        this.vkDestroyPipelineAddr = getFunc(device, getProcAddr, "vkDestroyPipeline");
        this.vkDestroyPipelineLayoutAddr = getFunc(device, getProcAddr, "vkDestroyPipelineLayout");
        this.vkDestroyDescriptorSetLayoutAddr = getFunc(device, getProcAddr, "vkDestroyDescriptorSetLayout");
        this.vkDestroyDescriptorPoolAddr = getFunc(device, getProcAddr, "vkDestroyDescriptorPool");
        this.vkDestroyCommandPoolAddr = getFunc(device, getProcAddr, "vkDestroyCommandPool");
        
        // Get Queue (Family 0)
        long vkGetDeviceQueueAddr = getFunc(device, getProcAddr, "vkGetDeviceQueue");
        PointerBuffer pQueue = MemoryUtil.memAllocPointer(1);
        JNI.callPPPPV(device, 0L, 0L, MemoryUtil.memAddress(pQueue), vkGetDeviceQueueAddr);
        this.queue = pQueue.get(0);
        MemoryUtil.memFree(pQueue);

        createPipeline();
        createCommandResources();
        updateDescriptorSets();
    }
    
    private long getFunc(long device, long getProcAddr, String name) {
        ByteBuffer nameBuf = MemoryUtil.memUTF8(name);
        long addr = JNI.callPPP(device, MemoryUtil.memAddress(nameBuf), getProcAddr);
        MemoryUtil.memFree(nameBuf);
        if (addr == 0) throw new RuntimeException("Failed to load function: " + name);
        return addr;
    }

    private void createPipeline() {
        try {
            String shaderSource = "#version 460\n" +
                   "layout(local_size_x = 8, local_size_y = 8) in;\n" +
                   "layout(binding = 0, rgba8) uniform writeonly image2D resultImage;\n" +
                   "void main() {\n" +
                   "    ivec2 coords = ivec2(gl_GlobalInvocationID.xy);\n" +
                   "    imageStore(resultImage, coords, vec4(1.0, 0.0, 0.0, 1.0));\n" +
                   "}";
            ByteBuffer spv = ShaderCompiler.compileShader(shaderSource, shaderc_compute_shader);
            
            VkShaderModuleCreateInfo moduleInfo = VkShaderModuleCreateInfo.calloc();
            moduleInfo.sType(VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO);
            moduleInfo.pCode(spv);
            
            LongBuffer pModule = MemoryUtil.memAllocLong(1);
            JNI.callPPPPI(device, moduleInfo.address(), 0L, MemoryUtil.memAddress(pModule), vkCreateShaderModuleAddr);
            long shaderModule = pModule.get(0);
            MemoryUtil.memFree(pModule);
            moduleInfo.free();
            
            // Layout
            VkDescriptorSetLayoutBinding.Buffer binding = VkDescriptorSetLayoutBinding.calloc(1);
            binding.binding(0);
            binding.descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE);
            binding.descriptorCount(1);
            binding.stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);
            
            VkDescriptorSetLayoutCreateInfo layoutInfo = VkDescriptorSetLayoutCreateInfo.calloc();
            layoutInfo.sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO);
            layoutInfo.pBindings(binding);
            
            LongBuffer pLayout = MemoryUtil.memAllocLong(1);
            JNI.callPPPPI(device, layoutInfo.address(), 0L, MemoryUtil.memAddress(pLayout), vkCreateDescriptorSetLayoutAddr);
            this.descriptorSetLayout = pLayout.get(0);
            MemoryUtil.memFree(pLayout);
            layoutInfo.free();
            binding.free();
            
            // Pipeline Layout
            VkPipelineLayoutCreateInfo pipelineLayoutInfo = VkPipelineLayoutCreateInfo.calloc();
            pipelineLayoutInfo.sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO);
            LongBuffer pSetLayouts = MemoryUtil.memAllocLong(1);
            pSetLayouts.put(0, descriptorSetLayout);
            pipelineLayoutInfo.pSetLayouts(pSetLayouts);
            
            LongBuffer pPipelineLayout = MemoryUtil.memAllocLong(1);
            JNI.callPPPPI(device, pipelineLayoutInfo.address(), 0L, MemoryUtil.memAddress(pPipelineLayout), vkCreatePipelineLayoutAddr);
            this.pipelineLayout = pPipelineLayout.get(0);
            MemoryUtil.memFree(pPipelineLayout);
            MemoryUtil.memFree(pSetLayouts);
            pipelineLayoutInfo.free();
            
            // Pipeline
            VkComputePipelineCreateInfo.Buffer pipelineInfo = VkComputePipelineCreateInfo.calloc(1);
            pipelineInfo.sType(VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO);
            pipelineInfo.layout(pipelineLayout);
            pipelineInfo.stage().sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO);
            pipelineInfo.stage().stage(VK_SHADER_STAGE_COMPUTE_BIT);
            pipelineInfo.stage().module(shaderModule);
            pipelineInfo.stage().pName(MemoryUtil.memUTF8("main"));
            
            LongBuffer pPipeline = MemoryUtil.memAllocLong(1);
            JNI.callPPPPPPI(device, 0L, 1L, pipelineInfo.address(), 0L, MemoryUtil.memAddress(pPipeline), vkCreateComputePipelinesAddr);
            this.pipeline = pPipeline.get(0);
            
            VulkanRTMod.LOGGER.info("Ray Tracing Compute Pipeline Created: " + pipeline);
            
            MemoryUtil.memFree(pPipeline);
            pipelineInfo.free();
            JNI.callPJPV(device, shaderModule, 0L, vkDestroyShaderModuleAddr);
            
        } catch (Exception e) {
            VulkanRTMod.LOGGER.error("Failed to create RT Pipeline", e);
        }
    }
    
    private void createCommandResources() {
        VkCommandPoolCreateInfo poolInfo = VkCommandPoolCreateInfo.calloc();
        poolInfo.sType(VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO);
        poolInfo.queueFamilyIndex(0);
        poolInfo.flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT);
        
        LongBuffer pPool = MemoryUtil.memAllocLong(1);
        JNI.callPPPPI(device, poolInfo.address(), 0L, MemoryUtil.memAddress(pPool), vkCreateCommandPoolAddr);
        this.commandPool = pPool.get(0);
        MemoryUtil.memFree(pPool);
        poolInfo.free();
        
        VkCommandBufferAllocateInfo allocInfo = VkCommandBufferAllocateInfo.calloc();
        allocInfo.sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO);
        allocInfo.commandPool(commandPool);
        allocInfo.level(VK_COMMAND_BUFFER_LEVEL_PRIMARY);
        allocInfo.commandBufferCount(1);
        
        PointerBuffer pCmd = MemoryUtil.memAllocPointer(1);
        // FIX: callPPPI (Device, Info, pCmd)
        JNI.callPPPI(device, allocInfo.address(), MemoryUtil.memAddress(pCmd), vkAllocateCommandBuffersAddr);
        
        // Wrap in object for VK10 calls
        this.commandBuffer = new VkCommandBuffer(pCmd.get(0), new VkDevice(device, new VkDevice(device, VK.getCapabilities()), VK.getCapabilities()));
        MemoryUtil.memFree(pCmd);
        allocInfo.free();
        
        // Descriptor Pool
        VkDescriptorPoolSize.Buffer poolSizes = VkDescriptorPoolSize.calloc(1);
        poolSizes.type(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE);
        poolSizes.descriptorCount(1);
        
        VkDescriptorPoolCreateInfo descPoolInfo = VkDescriptorPoolCreateInfo.calloc();
        descPoolInfo.sType(VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO);
        descPoolInfo.pPoolSizes(poolSizes);
        descPoolInfo.maxSets(1);
        
        LongBuffer pDescPool = MemoryUtil.memAllocLong(1);
        JNI.callPPPPI(device, descPoolInfo.address(), 0L, MemoryUtil.memAddress(pDescPool), vkCreateDescriptorPoolAddr);
        this.descriptorPool = pDescPool.get(0);
        MemoryUtil.memFree(pDescPool);
        descPoolInfo.free();
        poolSizes.free();
        
        // Descriptor Set
        VkDescriptorSetAllocateInfo setAllocInfo = VkDescriptorSetAllocateInfo.calloc();
        setAllocInfo.sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO);
        setAllocInfo.descriptorPool(descriptorPool);
        LongBuffer pSetLayouts = MemoryUtil.memAllocLong(1);
        pSetLayouts.put(0, descriptorSetLayout);
        setAllocInfo.pSetLayouts(pSetLayouts);
        
        LongBuffer pSet = MemoryUtil.memAllocLong(1);
        // FIX: callPPPI (Device, Info, pSet)
        JNI.callPPPI(device, setAllocInfo.address(), MemoryUtil.memAddress(pSet), vkAllocateDescriptorSetsAddr);
        this.descriptorSet = pSet.get(0);
        MemoryUtil.memFree(pSet);
        MemoryUtil.memFree(pSetLayouts);
        setAllocInfo.free();
    }
    
    private void updateDescriptorSets() {
        SharedTextureManager tm = VulkanRTMod.getInstance().getTextureManager();
        if (tm == null) return;
        long imageView = tm.getVulkanImageView();
        
        VkDescriptorImageInfo.Buffer imageInfo = VkDescriptorImageInfo.calloc(1);
        imageInfo.imageLayout(VK_IMAGE_LAYOUT_GENERAL);
        imageInfo.imageView(imageView);
        
        VkWriteDescriptorSet.Buffer write = VkWriteDescriptorSet.calloc(1);
        write.sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET);
        write.dstSet(descriptorSet);
        write.dstBinding(0);
        write.dstArrayElement(0);
        write.descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE);
        write.descriptorCount(1);
        write.pImageInfo(imageInfo);
        
        JNI.callPPPPI(device, 1, write.address(), 0, vkUpdateDescriptorSetsAddr);
        
        write.free();
        imageInfo.free();
    }
    
    public void dispatch(int width, int height) {
        if (pipeline == 0 || commandBuffer == null) return;
        
        // Use VK10 wrappers for standard command buffer recording
        // This avoids manual JNI signature matching for complex calls
        
        VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc();
        beginInfo.sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO);
        beginInfo.flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT);
        
        vkBeginCommandBuffer(commandBuffer, beginInfo);
        beginInfo.free();
        
        vkCmdBindPipeline(commandBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
        
        LongBuffer pSets = MemoryUtil.memAllocLong(1);
        pSets.put(0, descriptorSet);
        
        vkCmdBindDescriptorSets(commandBuffer, VK_PIPELINE_BIND_POINT_COMPUTE, pipelineLayout, 0, pSets, null);
        
        MemoryUtil.memFree(pSets);
        
        int groupX = (width + 7) / 8;
        int groupY = (height + 7) / 8;
        vkCmdDispatch(commandBuffer, groupX, groupY, 1);
        
        vkEndCommandBuffer(commandBuffer);
        
        // Submit
        VkSubmitInfo submitInfo = VkSubmitInfo.calloc();
        submitInfo.sType(VK_STRUCTURE_TYPE_SUBMIT_INFO);
        PointerBuffer pCmds = MemoryUtil.memAllocPointer(1);
        pCmds.put(commandBuffer.address());
        pCmds.flip();
        submitInfo.pCommandBuffers(pCmds);
        
        // We can use the Queue object wrapper here if we created it, 
        // or just use JNI for the simple queue submit.
        // Let's use JNI for submit as it is simple.
        JNI.callPJPI(queue, submitInfo.address(), 0L, vkQueueSubmitAddr);
        JNI.callPI(queue, vkQueueWaitIdleAddr);
        
        MemoryUtil.memFree(pCmds);
        submitInfo.free();
    }
    
    public void destroy() {
        if (descriptorPool != 0) JNI.callPJPV(device, descriptorPool, 0L, vkDestroyDescriptorPoolAddr);
        if (pipeline != 0) JNI.callPJPV(device, pipeline, 0L, vkDestroyPipelineAddr);
        if (pipelineLayout != 0) JNI.callPJPV(device, pipelineLayout, 0L, vkDestroyPipelineLayoutAddr);
        if (descriptorSetLayout != 0) JNI.callPJPV(device, descriptorSetLayout, 0L, vkDestroyDescriptorSetLayoutAddr);
        if (commandPool != 0) JNI.callPJPV(device, commandPool, 0L, vkDestroyCommandPoolAddr);
    }
}