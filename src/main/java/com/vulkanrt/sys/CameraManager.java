package com.vulkanrt.sys;

import com.vulkanrt.VulkanRTMod;
import org.joml.Matrix4f;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.FloatBuffer;
import java.nio.LongBuffer;

import static org.lwjgl.vulkan.VK10.*;

public class CameraManager {
    private final VkDevice device;           // Changed from long to VkDevice
    private final VkPhysicalDevice physicalDevice; // Changed from long to VkPhysicalDevice
    
    // Vulkan Handles
    private long buffer;
    private long memory;
    private final long size = 144; 
    
    // CPU-side Cache
    private final FloatBuffer hostBuffer;

    // Constructor now accepts VkDevice objects
    public CameraManager(VkDevice device, VkPhysicalDevice physicalDevice) {
        this.device = device;
        this.physicalDevice = physicalDevice;
        this.hostBuffer = MemoryUtil.memAllocFloat((int)(size / 4));
        
        createUniformBuffer();
    }

    private void createUniformBuffer() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkBufferCreateInfo bufInfo = VkBufferCreateInfo.calloc(stack);
            bufInfo.sType(VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO);
            bufInfo.size(size);
            bufInfo.usage(VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT);
            bufInfo.sharingMode(VK_SHARING_MODE_EXCLUSIVE);

            LongBuffer pBuffer = stack.mallocLong(1);
            // Now passing 'device' (VkDevice object) correctly
            if (vkCreateBuffer(device, bufInfo, null, pBuffer) != VK_SUCCESS) {
                throw new RuntimeException("Failed to create Camera UBO");
            }
            buffer = pBuffer.get(0);

            VkMemoryRequirements memReqs = VkMemoryRequirements.calloc(stack);
            vkGetBufferMemoryRequirements(device, buffer, memReqs);

            VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack);
            allocInfo.sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO);
            allocInfo.allocationSize(memReqs.size());
            
            int memType = VulkanRTMod.getInstance().getGeometryManager()
                .findMemoryType(memReqs.memoryTypeBits(), 
                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
                
            allocInfo.memoryTypeIndex(memType);

            LongBuffer pMemory = stack.mallocLong(1);
            if (vkAllocateMemory(device, allocInfo, null, pMemory) != VK_SUCCESS) {
                throw new RuntimeException("Failed to allocate Camera Memory");
            }
            memory = pMemory.get(0);

            vkBindBufferMemory(device, buffer, memory, 0);
        }
    }

    public void update(Matrix4f viewMatrix, Matrix4f projMatrix, float sunX, float sunY, float sunZ) {
        Matrix4f viewInv = new Matrix4f(viewMatrix).invert();
        Matrix4f projInv = new Matrix4f(projMatrix).invert();
        
        hostBuffer.clear();
        viewInv.get(0, hostBuffer); 
        projInv.get(16, hostBuffer);
        
        hostBuffer.put(32, sunX);
        hostBuffer.put(33, sunY);
        hostBuffer.put(34, sunZ);
        hostBuffer.put(35, 0.0f);
        
        PointerBuffer pData = MemoryUtil.memAllocPointer(1);
        vkMapMemory(device, memory, 0, size, 0, pData);
        long addr = pData.get(0);
        MemoryUtil.memCopy(MemoryUtil.memAddress(hostBuffer), addr, size);
        vkUnmapMemory(device, memory);
        MemoryUtil.memFree(pData);
    }

    public long getBufferHandle() { return buffer; }
    
    public void cleanup() {
        vkDestroyBuffer(device, buffer, null);
        vkFreeMemory(device, memory, null);
        MemoryUtil.memFree(hostBuffer);
    }
}