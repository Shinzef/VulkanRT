package com.vulkanrt.sys;

import com.vulkanrt.VulkanRTMod;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.JNI;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.HashMap;
import java.util.Map;

import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.VK11.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_FLAGS_INFO;

import static org.lwjgl.vulkan.KHRBufferDeviceAddress.VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT_KHR;
import static org.lwjgl.vulkan.KHRBufferDeviceAddress.VK_MEMORY_ALLOCATE_DEVICE_ADDRESS_BIT_KHR;
import static org.lwjgl.vulkan.KHRAccelerationStructure.VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_BUILD_INPUT_READ_ONLY_BIT_KHR;

public class GeometryManager {
    private final long device;
    private final long physicalDevice;

    private final long vkCreateBufferAddr;
    private final long vkGetBufferMemoryRequirementsAddr;
    private final long vkAllocateMemoryAddr;
    private final long vkBindBufferMemoryAddr;
    private final long vkMapMemoryAddr;
    private final long vkUnmapMemoryAddr;
    private final long vkDestroyBufferAddr;
    private final long vkFreeMemoryAddr;
    private final long vkGetPhysicalDeviceMemoryPropertiesAddr;

    private final Map<Long, ChunkBuffer> activeChunks = new HashMap<>();
    private VkPhysicalDeviceMemoryProperties memoryProperties;

    public GeometryManager(long device, long physicalDevice) {
        this.device = device;
        this.physicalDevice = physicalDevice;

        long getProcAddr = VK.getFunctionProvider().getFunctionAddress("vkGetDeviceProcAddr");

        this.vkCreateBufferAddr = getFunc(device, getProcAddr, "vkCreateBuffer");
        this.vkGetBufferMemoryRequirementsAddr = getFunc(device, getProcAddr, "vkGetBufferMemoryRequirements");
        this.vkAllocateMemoryAddr = getFunc(device, getProcAddr, "vkAllocateMemory");
        this.vkBindBufferMemoryAddr = getFunc(device, getProcAddr, "vkBindBufferMemory");
        this.vkMapMemoryAddr = getFunc(device, getProcAddr, "vkMapMemory");
        this.vkUnmapMemoryAddr = getFunc(device, getProcAddr, "vkUnmapMemory");
        this.vkDestroyBufferAddr = getFunc(device, getProcAddr, "vkDestroyBuffer");
        this.vkFreeMemoryAddr = getFunc(device, getProcAddr, "vkFreeMemory");

        this.vkGetPhysicalDeviceMemoryPropertiesAddr = VK.getFunctionProvider()
                .getFunctionAddress("vkGetPhysicalDeviceMemoryProperties");
        cacheMemoryProperties();
    }

    private void cacheMemoryProperties() {
        this.memoryProperties = VkPhysicalDeviceMemoryProperties.create();
        JNI.callPPV(physicalDevice, memoryProperties.address(), vkGetPhysicalDeviceMemoryPropertiesAddr);
    }

    private long getFunc(long device, long getProcAddr, String name) {
        ByteBuffer nameBuf = MemoryUtil.memUTF8(name);
        long addr = JNI.callPPP(device, MemoryUtil.memAddress(nameBuf), getProcAddr);
        MemoryUtil.memFree(nameBuf);
        if (addr == 0)
            throw new RuntimeException("Failed to load function: " + name);
        return addr;
    }

    public synchronized void uploadChunk(int chunkX, int chunkY, int chunkZ, long vertexDataPtr, int size) {
        if (vertexDataPtr == 0 || size <= 0)
            return;

        // FIXED: Include Y in the key!
        long chunkKey = getChunkKey(chunkX, chunkY, chunkZ);

        if (activeChunks.containsKey(chunkKey)) {
            destroyChunk(chunkKey);
        }

        int usage = VK_BUFFER_USAGE_STORAGE_BUFFER_BIT |
                VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_BUILD_INPUT_READ_ONLY_BIT_KHR |
                VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT_KHR;

        int properties = VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT;

        try {
            ChunkBuffer chunkBuf = createBuffer(size, usage, properties);

            long mapPtr = mapBuffer(chunkBuf.memory, size);
            MemoryUtil.memCopy(vertexDataPtr, mapPtr, size);
            unmapBuffer(chunkBuf.memory);

            activeChunks.put(chunkKey, chunkBuf);

            // Trigger AS build
            VulkanRTMod.getInstance().getAccelerationStructureManager().createBLAS(chunkKey, chunkBuf);

        } catch (Exception e) {
            VulkanRTMod.LOGGER.error("Failed to upload chunk " + chunkX + "," + chunkY + "," + chunkZ, e);
        }
    }

    public void uploadChunk(int chunkX, int chunkY, int chunkZ, ByteBuffer buffer) {
        if (buffer == null)
            return;
        long ptr = MemoryUtil.memAddress(buffer);
        uploadChunk(chunkX, chunkY, chunkZ, ptr, buffer.remaining());
    }

    private void destroyChunk(long key) {
        ChunkBuffer buf = activeChunks.remove(key);
        if (buf != null) {
            JNI.callPJPV(device, buf.buffer, 0L, vkDestroyBufferAddr);
            JNI.callPJPV(device, buf.memory, 0L, vkFreeMemoryAddr);
        }
    }

    private ChunkBuffer createBuffer(long size, int usage, int requiredProperties) {
        VkBufferCreateInfo bufInfo = VkBufferCreateInfo.calloc();
        bufInfo.sType(VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO);
        bufInfo.size(size);
        bufInfo.usage(usage);
        bufInfo.sharingMode(VK_SHARING_MODE_EXCLUSIVE);

        LongBuffer pBuffer = MemoryUtil.memAllocLong(1);
        JNI.callPPPPI(device, bufInfo.address(), 0L, MemoryUtil.memAddress(pBuffer), vkCreateBufferAddr);
        long buffer = pBuffer.get(0);
        MemoryUtil.memFree(pBuffer);
        bufInfo.free();

        VkMemoryRequirements memReqs = VkMemoryRequirements.calloc();
        JNI.callPPPV(device, buffer, memReqs.address(), vkGetBufferMemoryRequirementsAddr);

        int memoryTypeIndex = findMemoryType(memReqs.memoryTypeBits(), requiredProperties);

        VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc();
        allocInfo.sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO);
        allocInfo.allocationSize(memReqs.size());
        allocInfo.memoryTypeIndex(memoryTypeIndex);

        VkMemoryAllocateFlagsInfo flagsInfo = VkMemoryAllocateFlagsInfo.calloc();
        flagsInfo.sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_FLAGS_INFO);
        flagsInfo.flags(VK_MEMORY_ALLOCATE_DEVICE_ADDRESS_BIT_KHR);
        allocInfo.pNext(flagsInfo.address());

        LongBuffer pMemory = MemoryUtil.memAllocLong(1);
        int res = JNI.callPPPPI(device, allocInfo.address(), 0L, MemoryUtil.memAddress(pMemory), vkAllocateMemoryAddr);

        if (res != VK_SUCCESS) {
            throw new RuntimeException("Failed to allocate memory. Index: " + memoryTypeIndex + " Code: " + res);
        }
        long memory = pMemory.get(0);

        JNI.callPJJJI(device, buffer, memory, 0L, vkBindBufferMemoryAddr);

        MemoryUtil.memFree(pMemory);
        allocInfo.free();
        flagsInfo.free();
        memReqs.free();

        return new ChunkBuffer(buffer, memory, size);
    }

    public int findMemoryType(int typeFilter, int properties) {
        VkMemoryType.Buffer memoryTypes = memoryProperties.memoryTypes();

        for (int i = 0; i < memoryProperties.memoryTypeCount(); i++) {
            if ((typeFilter & (1 << i)) != 0) {
                if ((memoryTypes.get(i).propertyFlags() & properties) == properties) {
                    return i;
                }
            }
        }
        throw new RuntimeException("Failed to find suitable memory type!");
    }

    private long mapBuffer(long memory, long size) {
        PointerBuffer pData = MemoryUtil.memAllocPointer(1);
        JNI.callPJJJJPI(device, memory, 0L, size, 0L, MemoryUtil.memAddress(pData), vkMapMemoryAddr);
        long addr = pData.get(0);
        MemoryUtil.memFree(pData);
        return addr;
    }

    private void unmapBuffer(long memory) {
        JNI.callPJV(device, memory, vkUnmapMemoryAddr);
    }

    // FIXED: Minecraft Chunk Packing Strategy (Similar to ChunkSectionPos.asLong)
    // 22 bits X, 20 bits Y, 22 bits Z (Standard MC 1.14+ packing)
    public static long getChunkKey(int x, int y, int z) {
        return (((long) x & 0x3FFFFF) << 42) | (((long) y & 0xFFFFF)) | (((long) z & 0x3FFFFF) << 20);
    }

    // Decode Helpers
    public static int unpackX(long key) {
        return (int) (key >> 42);
    }

    public static int unpackY(long key) {
        return (int) (key << 44 >> 44);
    } // Sign extension trick

    public static int unpackZ(long key) {
        return (int) (key << 22 >> 42);
    }

    public ChunkBuffer getChunk(long key) {
        return activeChunks.get(key);
    }

    public static class ChunkBuffer {
        public long buffer;
        public long memory;
        public long size;

        public ChunkBuffer(long b, long m, long s) {
            buffer = b;
            memory = m;
            size = s;
        }
    }
}