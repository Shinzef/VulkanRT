package com.vulkanrt.sys;

import com.vulkanrt.VulkanRTMod;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.JNI;
import org.lwjgl.vulkan.*;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.EXTMemoryObject;
import org.lwjgl.opengl.EXTMemoryObjectWin32;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

import static org.lwjgl.vulkan.VK10.*;
// IMPORT VK11 GLOBALLY to get promoted structs and handle types
import static org.lwjgl.vulkan.VK11.*; 
import static org.lwjgl.vulkan.KHRExternalMemory.*;
import static org.lwjgl.vulkan.KHRExternalMemoryWin32.*;

public class SharedTextureManager {
    private final long device;
    private final long physicalDevice;
    
    // Function Pointers
    private final long vkGetMemoryWin32HandleKHRAddr;
    private final long vkCreateImageAddr;
    private final long vkGetImageMemoryRequirementsAddr;
    private final long vkAllocateMemoryAddr;
    private final long vkBindImageMemoryAddr;
    private final long vkCreateImageViewAddr;
    private final long vkDestroyImageAddr;
    private final long vkFreeMemoryAddr;
    private final long vkDestroyImageViewAddr;

    // Resources
    private long vkImage;
    private long vkDeviceMemory;
    private long vkImageView;
    private int glMemoryObject;
    private int glTexture;
    
    private int width;
    private int height;

    public SharedTextureManager(long device, long physicalDevice) {
        this.device = device;
        this.physicalDevice = physicalDevice;
        
        long getProcAddr = VK.getFunctionProvider().getFunctionAddress("vkGetDeviceProcAddr");
        
        // Load Core
        this.vkCreateImageAddr = getFunc(device, getProcAddr, "vkCreateImage");
        this.vkGetImageMemoryRequirementsAddr = getFunc(device, getProcAddr, "vkGetImageMemoryRequirements");
        this.vkAllocateMemoryAddr = getFunc(device, getProcAddr, "vkAllocateMemory");
        this.vkBindImageMemoryAddr = getFunc(device, getProcAddr, "vkBindImageMemory");
        this.vkCreateImageViewAddr = getFunc(device, getProcAddr, "vkCreateImageView");
        this.vkDestroyImageAddr = getFunc(device, getProcAddr, "vkDestroyImage");
        this.vkFreeMemoryAddr = getFunc(device, getProcAddr, "vkFreeMemory");
        this.vkDestroyImageViewAddr = getFunc(device, getProcAddr, "vkDestroyImageView");
        
        // Load Extension (Win32)
        this.vkGetMemoryWin32HandleKHRAddr = getFunc(device, getProcAddr, "vkGetMemoryWin32HandleKHR");
    }
    
    private long getFunc(long device, long getProcAddr, String name) {
        ByteBuffer nameBuf = MemoryUtil.memUTF8(name);
        long addr = JNI.callPPP(device, MemoryUtil.memAddress(nameBuf), getProcAddr);
        MemoryUtil.memFree(nameBuf);
        if (addr == 0) throw new RuntimeException("Failed to load function: " + name);
        return addr;
    }

    public void createSharedTexture(int w, int h) {
        // Destroy old resources if resizing
        if (vkImage != 0) cleanup();
        
        this.width = w;
        this.height = h;
        
        // --- 1. VULKAN: Create Image ---
        VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc();
        imageInfo.sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO);
        imageInfo.imageType(VK_IMAGE_TYPE_2D);
        imageInfo.extent().width(width);
        imageInfo.extent().height(height);
        imageInfo.extent().depth(1);
        imageInfo.mipLevels(1);
        imageInfo.arrayLayers(1);
        imageInfo.format(VK_FORMAT_R8G8B8A8_UNORM);
        imageInfo.tiling(VK_IMAGE_TILING_OPTIMAL);
        imageInfo.initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
        // Important: STORAGE for Compute Shader write, SAMPLED for potential sampling
        imageInfo.usage(VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT);
        imageInfo.sharingMode(VK_SHARING_MODE_EXCLUSIVE);
        imageInfo.samples(VK_SAMPLE_COUNT_1_BIT);
        
        // External Memory Metadata
        VkExternalMemoryImageCreateInfo externalImageInfo = VkExternalMemoryImageCreateInfo.calloc();
        // Use Core VK11 constant
        externalImageInfo.sType(VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO);
        // Use Core VK11 constant (Dropped _KHR)
        externalImageInfo.handleTypes(VK_EXTERNAL_MEMORY_HANDLE_TYPE_OPAQUE_WIN32_BIT);
        imageInfo.pNext(externalImageInfo.address());
        
        LongBuffer pImage = MemoryUtil.memAllocLong(1);
        JNI.callPPPPI(device, imageInfo.address(), 0L, MemoryUtil.memAddress(pImage), vkCreateImageAddr);
        this.vkImage = pImage.get(0);
        MemoryUtil.memFree(pImage);
        
        externalImageInfo.free();
        imageInfo.free();
        
        // --- 2. VULKAN: Allocate Memory ---
        VkMemoryRequirements memReqs = VkMemoryRequirements.calloc();
        JNI.callPPPV(device, vkImage, memReqs.address(), vkGetImageMemoryRequirementsAddr);
        
        // Use our existing GeometryManager helper to find memory type
        int memTypeIndex = VulkanRTMod.getInstance().getGeometryManager().findMemoryType(
            memReqs.memoryTypeBits(), 
            VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT
        );
        
        VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc();
        allocInfo.sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO);
        allocInfo.allocationSize(memReqs.size());
        allocInfo.memoryTypeIndex(memTypeIndex);
        
        // Enable Export
        VkExportMemoryAllocateInfo exportAllocInfo = VkExportMemoryAllocateInfo.calloc();
        // Use Core VK11 constant
        exportAllocInfo.sType(VK_STRUCTURE_TYPE_EXPORT_MEMORY_ALLOCATE_INFO);
        // Use Core VK11 constant (Dropped _KHR)
        exportAllocInfo.handleTypes(VK_EXTERNAL_MEMORY_HANDLE_TYPE_OPAQUE_WIN32_BIT);
        allocInfo.pNext(exportAllocInfo.address());
        
        LongBuffer pMemory = MemoryUtil.memAllocLong(1);
        if (JNI.callPPPPI(device, allocInfo.address(), 0L, MemoryUtil.memAddress(pMemory), vkAllocateMemoryAddr) != VK_SUCCESS) {
            throw new RuntimeException("Failed to allocate Shared Image Memory");
        }
        this.vkDeviceMemory = pMemory.get(0);
        MemoryUtil.memFree(pMemory);
        
        exportAllocInfo.free();
        allocInfo.free();
        memReqs.free();
        
        // Bind
        JNI.callPJJJI(device, vkImage, vkDeviceMemory, 0L, vkBindImageMemoryAddr);
        
        // --- 3. VULKAN: Create ImageView (For Compute Shader) ---
        VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc();
        viewInfo.sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO);
        viewInfo.image(vkImage);
        viewInfo.viewType(VK_IMAGE_VIEW_TYPE_2D);
        viewInfo.format(VK_FORMAT_R8G8B8A8_UNORM);
        viewInfo.subresourceRange().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT);
        viewInfo.subresourceRange().baseMipLevel(0);
        viewInfo.subresourceRange().levelCount(1);
        viewInfo.subresourceRange().baseArrayLayer(0);
        viewInfo.subresourceRange().layerCount(1);
        
        LongBuffer pView = MemoryUtil.memAllocLong(1);
        JNI.callPPPPI(device, viewInfo.address(), 0L, MemoryUtil.memAddress(pView), vkCreateImageViewAddr);
        this.vkImageView = pView.get(0);
        MemoryUtil.memFree(pView);
        viewInfo.free();
        
        // --- 4. EXPORT: Get Win32 Handle ---
        VkMemoryGetWin32HandleInfoKHR handleInfo = VkMemoryGetWin32HandleInfoKHR.calloc();
        handleInfo.sType(VK_STRUCTURE_TYPE_MEMORY_GET_WIN32_HANDLE_INFO_KHR);
        handleInfo.memory(vkDeviceMemory);
        // Use Core VK11 constant (Dropped _KHR)
        handleInfo.handleType(VK_EXTERNAL_MEMORY_HANDLE_TYPE_OPAQUE_WIN32_BIT);
        
        PointerBuffer pHandle = MemoryUtil.memAllocPointer(1);
        // vkGetMemoryWin32HandleKHR(device, pInfo, pHandle) -> 3 args
        // FIX: Use callPPPI (3 pointer args + func address = 4 parameters)
        if (JNI.callPPPI(device, handleInfo.address(), MemoryUtil.memAddress(pHandle), vkGetMemoryWin32HandleKHRAddr) != VK_SUCCESS) {
            throw new RuntimeException("Failed to retrieve Win32 Handle");
        }
        long win32Handle = pHandle.get(0);
        MemoryUtil.memFree(pHandle);
        handleInfo.free();
        
        VulkanRTMod.LOGGER.info("Exported Shared Memory Handle: " + win32Handle);
        
        // --- 5. OPENGL: Import Handle ---
        // Requires GL_EXT_memory_object_win32
        
        // Create Memory Object
        int[] memObj = new int[1];
        EXTMemoryObject.glCreateMemoryObjectsEXT(memObj);
        this.glMemoryObject = memObj[0];
        
        // Import
        // glImportMemoryWin32HandleEXT(memory, size, handleType, handle)
        // Note: size matches allocationSize. 
        // Note: In older LWJGL/GL versions, handle type constants might also be missing if not imported.
        // Assuming EXTMemoryObjectWin32.GL_HANDLE_TYPE_OPAQUE_WIN32_EXT is available.
        EXTMemoryObjectWin32.glImportMemoryWin32HandleEXT(glMemoryObject, width * height * 4L * 2, EXTMemoryObjectWin32.GL_HANDLE_TYPE_OPAQUE_WIN32_EXT, win32Handle);
        
        // Create Texture
        this.glTexture = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, glTexture);
        
        // Use standard GL parameters
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        
        // Bind Memory to Texture
        // glTexStorageMem2DEXT(target, levels, internalFormat, width, height, memory, offset)
        EXTMemoryObject.glTexStorageMem2DEXT(GL11.GL_TEXTURE_2D, 1, GL11.GL_RGBA8, width, height, glMemoryObject, 0);
        
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        
        VulkanRTMod.LOGGER.info("Created Shared GL Texture: " + glTexture);
    }
    
    public int getGlTextureId() {
        return glTexture;
    }
    
    public long getVulkanImageView() {
        return vkImageView;
    }
    
    public void cleanup() {
        if (glTexture != 0) GL11.glDeleteTextures(glTexture);
        if (glMemoryObject != 0) EXTMemoryObject.glDeleteMemoryObjectsEXT(new int[]{glMemoryObject});
        
        if (vkImageView != 0) JNI.callPJPV(device, vkImageView, 0L, vkDestroyImageViewAddr);
        if (vkImage != 0) JNI.callPJPV(device, vkImage, 0L, vkDestroyImageAddr);
        if (vkDeviceMemory != 0) JNI.callPJPV(device, vkDeviceMemory, 0L, vkFreeMemoryAddr);
        
        vkImageView = 0;
        vkImage = 0;
        vkDeviceMemory = 0;
    }
}