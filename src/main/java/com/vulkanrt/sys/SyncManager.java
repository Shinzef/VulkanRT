package com.vulkanrt.sys;

import com.vulkanrt.VulkanRTMod;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.JNI;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

import static org.lwjgl.opengl.EXTSemaphore.glGenSemaphoresEXT;
import static org.lwjgl.opengl.EXTSemaphoreWin32.glImportSemaphoreWin32HandleEXT;
import static org.lwjgl.vulkan.VK10.VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO;
import static org.lwjgl.vulkan.VK10.VK_SUCCESS;
import static org.lwjgl.vulkan.VK11.VK_STRUCTURE_TYPE_EXPORT_SEMAPHORE_CREATE_INFO;
import static org.lwjgl.vulkan.KHRExternalSemaphoreWin32.VK_STRUCTURE_TYPE_SEMAPHORE_GET_WIN32_HANDLE_INFO_KHR;

public class SyncManager {
    private final long device;
    private final long vkCreateSemaphoreAddr;
    private final long vkGetSemaphoreWin32HandleKHRAddr;

    // OpenGL KMT Constant (0x9588)
    private static final int GL_HANDLE_TYPE_KMT = 0x9588;

    // Vulkan KMT Constant (Defined locally to fix compilation error)
    // Value = 0x00000004
    private static final int VK_EXTERNAL_SEMAPHORE_HANDLE_TYPE_OPAQUE_WIN32_KMT_BIT_KHR = 0x00000004;

    public SyncManager(long device) {
        this.device = device;

        long vkGetDeviceProcAddr = VK.getFunctionProvider().getFunctionAddress("vkGetDeviceProcAddr");
        if (vkGetDeviceProcAddr == 0)
            throw new RuntimeException("Could not find vkGetDeviceProcAddr");

        this.vkCreateSemaphoreAddr = getDeviceProcAddr(device, vkGetDeviceProcAddr, "vkCreateSemaphore");
        this.vkGetSemaphoreWin32HandleKHRAddr = getDeviceProcAddr(device, vkGetDeviceProcAddr,
                "vkGetSemaphoreWin32HandleKHR");

        if (vkCreateSemaphoreAddr == 0)
            throw new RuntimeException("Failed to load vkCreateSemaphore");
        if (vkGetSemaphoreWin32HandleKHRAddr == 0)
            throw new RuntimeException("Failed to load vkGetSemaphoreWin32HandleKHR");
    }

    private long getDeviceProcAddr(long device, long getProcAddrFunc, String funcName) {
        ByteBuffer nameBuf = MemoryUtil.memUTF8(funcName);
        long namePtr = MemoryUtil.memAddress(nameBuf);
        long addr = JNI.callPPP(device, namePtr, getProcAddrFunc);
        MemoryUtil.memFree(nameBuf);
        return addr;
    }

    public VGSemaphore createSharedSemaphore() {
        LongBuffer pHandle = MemoryUtil.memAllocLong(1);

        VkExportSemaphoreCreateInfo exportInfo = VkExportSemaphoreCreateInfo.calloc();
        exportInfo.sType(VK_STRUCTURE_TYPE_EXPORT_SEMAPHORE_CREATE_INFO);
        // Use local constant
        exportInfo.handleTypes(VK_EXTERNAL_SEMAPHORE_HANDLE_TYPE_OPAQUE_WIN32_KMT_BIT_KHR);

        VkSemaphoreCreateInfo createInfo = VkSemaphoreCreateInfo.calloc();
        createInfo.sType(VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO);
        createInfo.pNext(exportInfo.address());

        int result = JNI.callPPPPI(device, createInfo.address(), 0L, MemoryUtil.memAddress(pHandle),
                vkCreateSemaphoreAddr);

        if (result != VK_SUCCESS) {
            throw new RuntimeException("Failed to create exportable Vulkan semaphore. Code: " + result);
        }
        long vkHandle = pHandle.get(0);

        exportInfo.free();
        createInfo.free();
        MemoryUtil.memFree(pHandle);

        VkSemaphoreGetWin32HandleInfoKHR getHandleInfo = VkSemaphoreGetWin32HandleInfoKHR.calloc();
        getHandleInfo.sType(VK_STRUCTURE_TYPE_SEMAPHORE_GET_WIN32_HANDLE_INFO_KHR);
        getHandleInfo.semaphore(vkHandle);
        // Use local constant
        getHandleInfo.handleType(VK_EXTERNAL_SEMAPHORE_HANDLE_TYPE_OPAQUE_WIN32_KMT_BIT_KHR);

        PointerBuffer pWinHandle = MemoryUtil.memAllocPointer(1);
        result = JNI.callPPPI(device, getHandleInfo.address(), MemoryUtil.memAddress(pWinHandle),
                vkGetSemaphoreWin32HandleKHRAddr);

        if (result != VK_SUCCESS) {
            throw new RuntimeException("Failed to retrieve Win32 handle. Code: " + result);
        }
        long winHandle = pWinHandle.get(0);

        getHandleInfo.free();
        MemoryUtil.memFree(pWinHandle);

        // VulkanRTMod.LOGGER.info("SyncManager: Importing Semaphore. winHandle=" +
        // winHandle);
        int glHandle = glGenSemaphoresEXT();
        // Import using the correct OpenGL KMT constant
        glImportSemaphoreWin32HandleEXT(glHandle, GL_HANDLE_TYPE_KMT, winHandle);

        VulkanRTMod.LOGGER.info("Created Shared Semaphore (VK: " + vkHandle + " -> GL: " + glHandle + ") [Type: KMT]");
        return new VGSemaphore(device, vkHandle, glHandle);
    }
}