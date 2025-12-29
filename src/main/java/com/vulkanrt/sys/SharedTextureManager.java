package com.vulkanrt.sys;

import com.vulkanrt.VulkanRTMod;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.vulkan.*;
import org.lwjgl.system.MemoryStack;

import java.nio.LongBuffer;
import java.nio.ByteBuffer;

import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.VK11.*;
import static org.lwjgl.system.MemoryStack.stackPush;

// OpenGL Extensions for Interop
import static org.lwjgl.opengl.EXTMemoryObject.*;
import static org.lwjgl.opengl.EXTMemoryObjectWin32.*;
import static org.lwjgl.vulkan.KHRExternalMemoryWin32.*;
// import static org.lwjgl.system.windows.Kernel32.CloseHandle;

public class SharedTextureManager {

    private static int glTextureId = 0;
    private static int glMemoryObject = 0;
    private static int width, height;
    private static boolean isFallback = true;

    private static long vkDeviceHandle = 0;
    private static long vkMemoryHandle = 0;
    private static long allocatedSize = 0;

    private final VkDevice device;
    private final VkPhysicalDevice physicalDevice;

    private long imageHandle;
    private long imageMemoryHandle;
    private long imageViewHandle;

    // Constants
    private static final int VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO_KHR = 1000072000;
    private static final int VK_STRUCTURE_TYPE_EXPORT_MEMORY_ALLOCATE_INFO_KHR = 1000072002;

    // SWITCH TO KMT HANDLE (0x4) INSTEAD OF NT HANDLE (0x1)
    private static final int HANDLE_TYPE_BIT = 0x00000004; // VK_EXTERNAL_MEMORY_HANDLE_TYPE_OPAQUE_WIN32_KMT_BIT_KHR
    private static final int GL_HANDLE_TYPE = 0x9588; // GL_HANDLE_TYPE_OPAQUE_WIN32_KMT_EXT

    // Essential for NVIDIA Driver Stability
    private static final int GL_DEDICATED_MEMORY_OBJECT_EXT = 0x9581;

    public SharedTextureManager(VkDevice device, VkPhysicalDevice physicalDevice) {
        this.device = device;
        this.physicalDevice = physicalDevice;
    }

    public void createSharedTexture(int w, int h) {
        VulkanRTMod.LOGGER.info("SharedTexture: Creating Shared Texture " + w + "x" + h);
        SharedTextureManager.width = w;
        SharedTextureManager.height = h;

        if (imageHandle != 0) {
            vkDestroyImage(device, imageHandle, null);
            vkFreeMemory(device, imageMemoryHandle, null);
            vkDestroyImageView(device, imageViewHandle, null);
        }

        try (MemoryStack stack = stackPush()) {
            VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack);
            imageInfo.sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO);
            imageInfo.imageType(VK_IMAGE_TYPE_2D);
            imageInfo.extent().width(w);
            imageInfo.extent().height(h);
            imageInfo.extent().depth(1);
            imageInfo.mipLevels(1);
            imageInfo.arrayLayers(1);
            imageInfo.format(VK_FORMAT_R8G8B8A8_UNORM);
            imageInfo.tiling(VK_IMAGE_TILING_OPTIMAL);
            imageInfo.initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
            imageInfo.usage(VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT
                    | VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_STORAGE_BIT);
            imageInfo.sharingMode(VK_SHARING_MODE_EXCLUSIVE);
            imageInfo.samples(VK_SAMPLE_COUNT_1_BIT);

            VkExternalMemoryImageCreateInfo externalInfo = VkExternalMemoryImageCreateInfo.calloc(stack);
            externalInfo.sType(VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO_KHR);
            externalInfo.handleTypes(HANDLE_TYPE_BIT);
            imageInfo.pNext(externalInfo.address());

            LongBuffer pImage = stack.mallocLong(1);
            if (vkCreateImage(device, imageInfo, null, pImage) != VK_SUCCESS) {
                throw new RuntimeException("Failed to create Vulkan Image");
            }
            imageHandle = pImage.get(0);

            VkMemoryRequirements memReqs = VkMemoryRequirements.calloc(stack);
            vkGetImageMemoryRequirements(device, imageHandle, memReqs);

            VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc(stack);
            allocInfo.sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO);
            allocInfo.allocationSize(memReqs.size());
            allocInfo.memoryTypeIndex(
                    findMemoryType(stack, memReqs.memoryTypeBits(), VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT));

            VkExportMemoryAllocateInfo exportInfo = VkExportMemoryAllocateInfo.calloc(stack);
            exportInfo.sType(VK_STRUCTURE_TYPE_EXPORT_MEMORY_ALLOCATE_INFO_KHR);
            exportInfo.handleTypes(HANDLE_TYPE_BIT);
            allocInfo.pNext(exportInfo.address());

            VkMemoryDedicatedAllocateInfo dedicatedInfo = VkMemoryDedicatedAllocateInfo.calloc(stack);
            dedicatedInfo.sType(VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO);
            dedicatedInfo.image(imageHandle);
            dedicatedInfo.buffer(VK_NULL_HANDLE);

            exportInfo.pNext(dedicatedInfo.address());

            LongBuffer pMemory = stack.mallocLong(1);
            if (vkAllocateMemory(device, allocInfo, null, pMemory) != VK_SUCCESS) {
                throw new RuntimeException("Failed to allocate Image Memory");
            }
            imageMemoryHandle = pMemory.get(0);
            VulkanRTMod.LOGGER.info("SharedTexture: Memory Allocated. Handle: " + imageMemoryHandle);

            vkBindImageMemory(device, imageHandle, imageMemoryHandle, 0);

            VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack);
            viewInfo.sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO);
            viewInfo.image(imageHandle);
            viewInfo.viewType(VK_IMAGE_VIEW_TYPE_2D);
            viewInfo.format(VK_FORMAT_R8G8B8A8_UNORM);
            viewInfo.subresourceRange().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT);
            viewInfo.subresourceRange().baseMipLevel(0);
            viewInfo.subresourceRange().levelCount(1);
            viewInfo.subresourceRange().baseArrayLayer(0);
            viewInfo.subresourceRange().layerCount(1);

            LongBuffer pView = stack.mallocLong(1);
            if (vkCreateImageView(device, viewInfo, null, pView) != VK_SUCCESS) {
                throw new RuntimeException("Failed to create Image View");
            }
            imageViewHandle = pView.get(0);

            vkDeviceHandle = device.address();
            vkMemoryHandle = imageMemoryHandle;
            allocatedSize = memReqs.size();

            VulkanRTMod.LOGGER.info("SharedTexture: Invoking importToOpenGL from createSharedTexture...");
            importToOpenGL(this.device);
        }
    }

    public void ensureInitialized() {
        if (isFallback && vkMemoryHandle != 0) {
            importToOpenGL(this.device);
        }
    }

    private int findMemoryType(MemoryStack stack, int typeFilter, int properties) {
        VkPhysicalDeviceMemoryProperties memProperties = VkPhysicalDeviceMemoryProperties.calloc(stack);
        vkGetPhysicalDeviceMemoryProperties(physicalDevice, memProperties);

        for (int i = 0; i < memProperties.memoryTypeCount(); i++) {
            if ((typeFilter & (1 << i)) != 0
                    && (memProperties.memoryTypes(i).propertyFlags() & properties) == properties) {
                return i;
            }
        }
        throw new RuntimeException("Failed to find suitable memory type!");
    }

    public long getVulkanImageView() {
        return imageViewHandle;
    }

    public long getVulkanImage() {
        return imageHandle;
    }

    public static void init(long device, int w, int h) {
        width = w;
        height = h;
        if (!isFallback && glTextureId != 0)
            return;
        importToOpenGL(null);
    }

    public static int getGlTextureId() {
        return glTextureId;
    }

    private static void importToOpenGL(VkDevice explicitDevice) {
        VulkanRTMod.LOGGER.info("SharedTexture: Starting Import. vkMemoryHandle=" + vkMemoryHandle);

        long win32Handle = 0;

        if (vkMemoryHandle != 0) {
            VkDevice deviceToUse = explicitDevice;
            if (deviceToUse == null) {
                if (VulkanRTMod.getInstance() != null && VulkanRTMod.getInstance().getTextureManager() != null) {
                    deviceToUse = VulkanRTMod.getInstance().getTextureManager().device;
                }
            }

            if (deviceToUse != null) {
                try {
                    VulkanRTMod.LOGGER.info("SharedTexture: Requesting Win32 Handle...");
                    win32Handle = getWin32Handle(deviceToUse, vkMemoryHandle);
                    VulkanRTMod.LOGGER.info("SharedTexture: Got Handle: " + win32Handle);
                } catch (Exception e) {
                    VulkanRTMod.LOGGER.error("Failed to get Win32 Handle", e);
                }
            } else {
                VulkanRTMod.LOGGER.warn("SharedTexture: Cannot import, Device is null.");
            }
        } else {
            VulkanRTMod.LOGGER.warn("SharedTexture: Cannot import, vkMemoryHandle is 0.");
        }

        if (win32Handle == 0) {
            if (glTextureId == 0 || !isFallback) {
                if (glTextureId > 0)
                    GL11.glDeleteTextures(glTextureId);
                if (glMemoryObject > 0)
                    glDeleteMemoryObjectsEXT(glMemoryObject);

                glTextureId = GL11.glGenTextures();
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, glTextureId);
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, width, height, 0, GL11.GL_RGBA,
                        GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                isFallback = true;
                VulkanRTMod.LOGGER.info("SharedTexture: Created FALLBACK Texture (Black).");
            } else {
                VulkanRTMod.LOGGER.info("SharedTexture: Keeping existing FALLBACK.");
            }
            return;
        }

        // Real Import
        if (glTextureId > 0)
            GL11.glDeleteTextures(glTextureId);
        if (glMemoryObject > 0)
            glDeleteMemoryObjectsEXT(glMemoryObject);

        int[] memObjs = new int[1];
        glCreateMemoryObjectsEXT(memObjs);
        glMemoryObject = memObjs[0];

        // --- CRITICAL FIX ---
        // 1. Set Dedicated Parameter BEFORE importing.
        // 2. Remove invalid Tiling Parameter.
        glMemoryObjectParameterivEXT(glMemoryObject, GL_DEDICATED_MEMORY_OBJECT_EXT, new int[] { 1 });

        VulkanRTMod.LOGGER
                .info("SharedTexture: Importing GL Memory Object " + glMemoryObject + " size=" + allocatedSize);
        glImportMemoryWin32HandleEXT(glMemoryObject, allocatedSize, GL_HANDLE_TYPE, win32Handle);

        // NT Handles must be closed after importing (ownership transferred/duplicated)
        // KMT Handles (0x4) do NOT require closing (global resource).

        glTextureId = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, glTextureId);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);

        VulkanRTMod.LOGGER.info("SharedTexture: TexStorageMem2D...");
        glTexStorageMem2DEXT(GL11.GL_TEXTURE_2D, 1, GL11.GL_RGBA8, width, height, glMemoryObject, 0);

        isFallback = false;
        VulkanRTMod.LOGGER.info("SharedTexture: SUCCESS. Linked Vulkan to OpenGL.");
    }

    private static long getWin32Handle(VkDevice device, long memory) {
        try (MemoryStack stack = stackPush()) {
            VkMemoryGetWin32HandleInfoKHR getHandleInfo = VkMemoryGetWin32HandleInfoKHR.calloc(stack);
            getHandleInfo.sType(VK_STRUCTURE_TYPE_MEMORY_GET_WIN32_HANDLE_INFO_KHR);
            getHandleInfo.memory(memory);
            // Switch to KMT handle type
            getHandleInfo.handleType(HANDLE_TYPE_BIT);

            PointerBuffer pHandle = stack.mallocPointer(1);
            int res = vkGetMemoryWin32HandleKHR(device, getHandleInfo, pHandle);

            if (res != VK_SUCCESS) {
                throw new RuntimeException("Failed to retrieve Win32 Handle. Code: " + res);
            }
            return pHandle.get(0);
        }
    }
}