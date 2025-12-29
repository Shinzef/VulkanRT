package com.vulkanrt.sys;

import com.vulkanrt.VulkanRTMod;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.JNI;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.HashMap;
import java.util.Map;

import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.VK11.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_FLAGS_INFO;
import static org.lwjgl.vulkan.VK11.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2;
import static org.lwjgl.vulkan.VK12.VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT; // Use Core 1.2 constant
import static org.lwjgl.vulkan.KHRBufferDeviceAddress.VK_STRUCTURE_TYPE_BUFFER_DEVICE_ADDRESS_INFO_KHR;
import static org.lwjgl.vulkan.KHRBufferDeviceAddress.*;
import static org.lwjgl.vulkan.KHRAccelerationStructure.*;
import static org.lwjgl.vulkan.KHRDeferredHostOperations.*;

public class AccelerationStructureManager {
    // ... existing fields ...
    private final long device;
    private final long physicalDevice;
    private final long instance;
    private final long commandPool;
    private final long queue; 
    private final int minScratchAlignment; 
    
    // Core Function Pointers
    private final long vkCreateBufferAddr;
    private final long vkGetBufferMemoryRequirementsAddr;
    private final long vkAllocateMemoryAddr;
    private final long vkBindBufferMemoryAddr;
    private final long vkDestroyBufferAddr;
    private final long vkFreeMemoryAddr;
    private final long vkQueueSubmitAddr;
    private final long vkQueueWaitIdleAddr;
    private final long vkAllocateCommandBuffersAddr;
    private final long vkFreeCommandBuffersAddr;
    private final long vkBeginCommandBufferAddr;
    private final long vkEndCommandBufferAddr;
    
    // Helper Function Pointers
    private final long vkMapMemoryAddr;
    private final long vkUnmapMemoryAddr;
    
    // Extension Function Pointers
    private final long vkCreateAccelerationStructureKHRAddr;
    private final long vkGetAccelerationStructureBuildSizesKHRAddr;
    private final long vkCmdBuildAccelerationStructuresKHRAddr;
    private final long vkGetBufferDeviceAddressKHRAddr;
    private final long vkDestroyAccelerationStructureKHRAddr;
    
    private final Map<Long, Long> activeBLAS = new HashMap<>(); 
    private final Map<Long, Long> blasBuffers = new HashMap<>(); 
    private final Map<Long, Long> blasMemory = new HashMap<>(); 
    
    // TLAS State
    private long tlasHandle = 0;
    private VulkanBuffer tlasBuffer = null;
    private VulkanBuffer instanceBuffer = null;

    public AccelerationStructureManager(long instance, long device, long physicalDevice) {
        this.instance = instance;
        this.device = device;
        this.physicalDevice = physicalDevice;
        
        long getInstanceProcAddr = VK.getFunctionProvider().getFunctionAddress("vkGetInstanceProcAddr");
        long getDeviceProcAddr = VK.getFunctionProvider().getFunctionAddress("vkGetDeviceProcAddr");
        
        if (getDeviceProcAddr == 0) throw new RuntimeException("Could not find vkGetDeviceProcAddr");

        // Load Core Device Functions
        this.vkCreateBufferAddr = getFunc(device, getDeviceProcAddr, "vkCreateBuffer");
        this.vkGetBufferMemoryRequirementsAddr = getFunc(device, getDeviceProcAddr, "vkGetBufferMemoryRequirements");
        this.vkAllocateMemoryAddr = getFunc(device, getDeviceProcAddr, "vkAllocateMemory");
        this.vkBindBufferMemoryAddr = getFunc(device, getDeviceProcAddr, "vkBindBufferMemory");
        this.vkDestroyBufferAddr = getFunc(device, getDeviceProcAddr, "vkDestroyBuffer");
        this.vkFreeMemoryAddr = getFunc(device, getDeviceProcAddr, "vkFreeMemory");
        this.vkQueueSubmitAddr = getFunc(device, getDeviceProcAddr, "vkQueueSubmit");
        this.vkQueueWaitIdleAddr = getFunc(device, getDeviceProcAddr, "vkQueueWaitIdle");
        this.vkAllocateCommandBuffersAddr = getFunc(device, getDeviceProcAddr, "vkAllocateCommandBuffers");
        this.vkFreeCommandBuffersAddr = getFunc(device, getDeviceProcAddr, "vkFreeCommandBuffers");
        this.vkBeginCommandBufferAddr = getFunc(device, getDeviceProcAddr, "vkBeginCommandBuffer");
        this.vkEndCommandBufferAddr = getFunc(device, getDeviceProcAddr, "vkEndCommandBuffer");
        this.vkMapMemoryAddr = getFunc(device, getDeviceProcAddr, "vkMapMemory");
        this.vkUnmapMemoryAddr = getFunc(device, getDeviceProcAddr, "vkUnmapMemory");

        // Load RT Extensions
        this.vkCreateAccelerationStructureKHRAddr = getFunc(device, getDeviceProcAddr, "vkCreateAccelerationStructureKHR");
        this.vkGetAccelerationStructureBuildSizesKHRAddr = getFunc(device, getDeviceProcAddr, "vkGetAccelerationStructureBuildSizesKHR");
        this.vkCmdBuildAccelerationStructuresKHRAddr = getFunc(device, getDeviceProcAddr, "vkCmdBuildAccelerationStructuresKHR");
        this.vkGetBufferDeviceAddressKHRAddr = getFunc(device, getDeviceProcAddr, "vkGetBufferDeviceAddressKHR");
        this.vkDestroyAccelerationStructureKHRAddr = getFunc(device, getDeviceProcAddr, "vkDestroyAccelerationStructureKHR");
        
        // 1. Get Queue
        long vkGetDeviceQueueAddr = getFunc(device, getDeviceProcAddr, "vkGetDeviceQueue");
        PointerBuffer pQueue = MemoryUtil.memAllocPointer(1);
        JNI.callPPPPV(device, 0L, 0L, MemoryUtil.memAddress(pQueue), vkGetDeviceQueueAddr);
        this.queue = pQueue.get(0);
        MemoryUtil.memFree(pQueue);
        
        // 2. Create Command Pool
        long vkCreateCommandPoolAddr = getFunc(device, getDeviceProcAddr, "vkCreateCommandPool");
        VkCommandPoolCreateInfo poolInfo = VkCommandPoolCreateInfo.calloc();
        poolInfo.sType(VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO);
        poolInfo.queueFamilyIndex(0);
        poolInfo.flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT);
        
        LongBuffer pPool = MemoryUtil.memAllocLong(1);
        int res = JNI.callPPPPI(device, poolInfo.address(), 0L, MemoryUtil.memAddress(pPool), vkCreateCommandPoolAddr);
        if (res != VK_SUCCESS) throw new RuntimeException("Failed to create AS Command Pool");
        
        this.commandPool = pPool.get(0);
        MemoryUtil.memFree(pPool);
        poolInfo.free();
        
        // 3. Query AS Properties for Alignment
        long vkGetPhysicalDeviceProperties2Addr = getFunc(instance, getInstanceProcAddr, "vkGetPhysicalDeviceProperties2");
        if (vkGetPhysicalDeviceProperties2Addr == 0) throw new RuntimeException("Failed to load vkGetPhysicalDeviceProperties2");
        
        VkPhysicalDeviceAccelerationStructurePropertiesKHR asProps = VkPhysicalDeviceAccelerationStructurePropertiesKHR.calloc();
        asProps.sType(VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ACCELERATION_STRUCTURE_PROPERTIES_KHR);
        
        VkPhysicalDeviceProperties2 props2 = VkPhysicalDeviceProperties2.calloc();
        props2.sType(VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2);
        props2.pNext(asProps.address());
        
        JNI.callPPV(physicalDevice, props2.address(), vkGetPhysicalDeviceProperties2Addr);
        
        this.minScratchAlignment = asProps.minAccelerationStructureScratchOffsetAlignment();
        VulkanRTMod.LOGGER.info("AccelerationStructureManager: Min Scratch Alignment = " + minScratchAlignment);
        
        asProps.free();
        props2.free();
    }
    
    private long getFunc(long handle, long getProcAddr, String name) {
        ByteBuffer nameBuf = MemoryUtil.memUTF8(name);
        long addr = JNI.callPPP(handle, MemoryUtil.memAddress(nameBuf), getProcAddr);
        MemoryUtil.memFree(nameBuf);
        if (addr == 0) throw new RuntimeException("Failed to load function: " + name);
        return addr;
    }
    
    public long getTLAS() {
        return tlasHandle;
    }

    public void createBLAS(long chunkKey, GeometryManager.ChunkBuffer chunkBuffer) {
        if (activeBLAS.containsKey(chunkKey)) return;

        long vertexBufferAddr = getBufferDeviceAddress(chunkBuffer.buffer);
        int stride = 12; 
        long vertexCount = chunkBuffer.size / stride; 

        VkAccelerationStructureGeometryKHR.Buffer geometries = VkAccelerationStructureGeometryKHR.calloc(1);
        geometries.sType(VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_GEOMETRY_KHR);
        geometries.geometryType(VK_GEOMETRY_TYPE_TRIANGLES_KHR);
        geometries.flags(VK_GEOMETRY_OPAQUE_BIT_KHR);
        
        VkAccelerationStructureGeometryTrianglesDataKHR triangles = geometries.geometry().triangles();
        triangles.sType(VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_GEOMETRY_TRIANGLES_DATA_KHR);
        triangles.vertexFormat(VK_FORMAT_R32G32B32_SFLOAT);
        triangles.vertexData().deviceAddress(vertexBufferAddr);
        triangles.vertexStride(stride);
        triangles.maxVertex((int)vertexCount);
        
        VkAccelerationStructureBuildGeometryInfoKHR.Buffer buildInfo = VkAccelerationStructureBuildGeometryInfoKHR.calloc(1);
        buildInfo.sType(VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_BUILD_GEOMETRY_INFO_KHR);
        buildInfo.type(VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR);
        buildInfo.flags(VK_BUILD_ACCELERATION_STRUCTURE_PREFER_FAST_TRACE_BIT_KHR);
        buildInfo.mode(VK_BUILD_ACCELERATION_STRUCTURE_MODE_BUILD_KHR);
        buildInfo.pGeometries(geometries);
        
        VkAccelerationStructureBuildSizesInfoKHR sizeInfo = VkAccelerationStructureBuildSizesInfoKHR.calloc();
        sizeInfo.sType(VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_BUILD_SIZES_INFO_KHR);
        
        IntBuffer maxPrimitives = MemoryUtil.memAllocInt(1);
        maxPrimitives.put(0, (int)(vertexCount / 3));
        maxPrimitives.flip();
        
        JNI.callPPPPP(device, VK_ACCELERATION_STRUCTURE_BUILD_TYPE_DEVICE_KHR, buildInfo.address(), MemoryUtil.memAddress(maxPrimitives), sizeInfo.address(), vkGetAccelerationStructureBuildSizesKHRAddr);
        
        long accelerationStructureSize = sizeInfo.accelerationStructureSize();
        long scratchSize = sizeInfo.buildScratchSize();
        
        if (scratchSize % minScratchAlignment != 0) {
            scratchSize = (scratchSize + minScratchAlignment - 1) & ~(minScratchAlignment - 1);
        }
        
        VulkanBuffer asBuffer = createBuffer(accelerationStructureSize, 
            VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_STORAGE_BIT_KHR | VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT_KHR,
            VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            
        VkAccelerationStructureCreateInfoKHR createInfo = VkAccelerationStructureCreateInfoKHR.calloc();
        createInfo.sType(VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_CREATE_INFO_KHR);
        createInfo.buffer(asBuffer.buffer);
        createInfo.size(accelerationStructureSize);
        createInfo.type(VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR);
        
        LongBuffer pAS = MemoryUtil.memAllocLong(1);
        if (JNI.callPPPPI(device, createInfo.address(), 0L, MemoryUtil.memAddress(pAS), vkCreateAccelerationStructureKHRAddr) != VK_SUCCESS) {
            throw new RuntimeException("Failed to create Acceleration Structure Handle");
        }
        long asHandle = pAS.get(0);
        MemoryUtil.memFree(pAS);
        createInfo.free();
        
        VulkanBuffer scratchBuffer = createBuffer(scratchSize, 
            VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT_KHR,
            VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
        long scratchAddr = getBufferDeviceAddress(scratchBuffer.buffer);
        
        if (scratchAddr % minScratchAlignment != 0) {
             VulkanRTMod.LOGGER.warn("Scratch buffer address not aligned! " + scratchAddr + " vs " + minScratchAlignment);
        }

        buildInfo.dstAccelerationStructure(asHandle);
        buildInfo.scratchData().deviceAddress(scratchAddr);
        
        long cmd = beginSingleTimeCommands();
        
        VkAccelerationStructureBuildRangeInfoKHR.Buffer ranges = VkAccelerationStructureBuildRangeInfoKHR.calloc(1);
        ranges.primitiveCount((int)(vertexCount / 3));
        ranges.primitiveOffset(0);
        ranges.firstVertex(0);
        ranges.transformOffset(0);
        
        PointerBuffer pRanges = MemoryUtil.memAllocPointer(1);
        pRanges.put(0, ranges);
        
        JNI.callPPPPV(cmd, 1, buildInfo.address(), MemoryUtil.memAddress(pRanges), vkCmdBuildAccelerationStructuresKHRAddr);
        
        endSingleTimeCommands(cmd);
        
        activeBLAS.put(chunkKey, asHandle);
        blasBuffers.put(chunkKey, asBuffer.buffer);
        blasMemory.put(chunkKey, asBuffer.memory);
        
        destroyBuffer(scratchBuffer);
        
        MemoryUtil.memFree(pRanges);
        MemoryUtil.memFree(maxPrimitives);
        ranges.free();
        sizeInfo.free();
        buildInfo.free();
        geometries.free();
        
        VulkanRTMod.LOGGER.info("Built BLAS for Chunk Key: " + chunkKey);
    }
    
    public void buildTLAS(boolean update) {
        if (activeBLAS.isEmpty()) return;

        int instanceCount = activeBLAS.size();
        
        if (instanceBuffer != null) {
            destroyBuffer(instanceBuffer);
            instanceBuffer = null;
        }

        long instanceBufferSize = instanceCount * 64L; 
        instanceBuffer = createBuffer(instanceBufferSize, 
            VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT | VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_BUILD_INPUT_READ_ONLY_BIT_KHR,
            VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT
        );

        long instanceAddr = getBufferDeviceAddress(instanceBuffer.buffer);

        long ptr = mapBuffer(instanceBuffer.memory, instanceBufferSize);
        VkAccelerationStructureInstanceKHR.Buffer instances = VkAccelerationStructureInstanceKHR.create(ptr, instanceCount);
        
        int i = 0;
        for (Map.Entry<Long, Long> entry : activeBLAS.entrySet()) {
            long chunkKey = entry.getKey();
            long blasHandle = entry.getValue();
            
            int cx = (int)(chunkKey & 0xFFFFFFFFL);
            int cz = (int)(chunkKey >>> 32);
            float worldX = cx * 16.0f;
            float worldZ = cz * 16.0f;
            float worldY = 0.0f; 

            VkAccelerationStructureInstanceKHR instance = instances.get(i);
            
            // FIXED: Use .matrix().put(float[]) or put(index, val)
            // VkTransformMatrixKHR has a flat buffer or struct fields
            // Standard LWJGL way is accessing the transform struct
            
            // 3x4 Row Major: [ 1 0 0 tx ]
            //                [ 0 1 0 ty ]
            //                [ 0 0 1 tz ]
            
            VkTransformMatrixKHR transform = instance.transform();
            
            // Row 0
            transform.matrix(0, 1.0f); // 0,0
            transform.matrix(1, 0.0f); // 0,1
            transform.matrix(2, 0.0f); // 0,2
            transform.matrix(3, worldX); // 0,3
            
            // Row 1
            transform.matrix(4, 0.0f); // 1,0
            transform.matrix(5, 1.0f); // 1,1
            transform.matrix(6, 0.0f); // 1,2
            transform.matrix(7, worldY); // 1,3
            
            // Row 2
            transform.matrix(8, 0.0f); // 2,0
            transform.matrix(9, 0.0f); // 2,1
            transform.matrix(10, 1.0f); // 2,2
            transform.matrix(11, worldZ); // 2,3
            
            instance.instanceCustomIndex(i); 
            instance.mask(0xFF);
            instance.instanceShaderBindingTableRecordOffset(0);
            instance.flags(VK_GEOMETRY_INSTANCE_TRIANGLE_FACING_CULL_DISABLE_BIT_KHR);
            instance.accelerationStructureReference(blasHandle); 
            
            i++;
        }
        
        unmapBuffer(instanceBuffer.memory);

        VkAccelerationStructureGeometryKHR.Buffer geometry = VkAccelerationStructureGeometryKHR.calloc(1);
        geometry.sType(VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_GEOMETRY_KHR);
        geometry.geometryType(VK_GEOMETRY_TYPE_INSTANCES_KHR);
        geometry.geometry().instances().sType(VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_GEOMETRY_INSTANCES_DATA_KHR);
        geometry.geometry().instances().arrayOfPointers(false);
        geometry.geometry().instances().data().deviceAddress(instanceAddr);
        
        VkAccelerationStructureBuildGeometryInfoKHR buildInfo = VkAccelerationStructureBuildGeometryInfoKHR.calloc();
        buildInfo.sType(VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_BUILD_GEOMETRY_INFO_KHR);
        buildInfo.type(VK_ACCELERATION_STRUCTURE_TYPE_TOP_LEVEL_KHR);
        buildInfo.flags(VK_BUILD_ACCELERATION_STRUCTURE_PREFER_FAST_TRACE_BIT_KHR);
        buildInfo.mode(VK_BUILD_ACCELERATION_STRUCTURE_MODE_BUILD_KHR);
        buildInfo.pGeometries(geometry);
        
        VkAccelerationStructureBuildSizesInfoKHR sizeInfo = VkAccelerationStructureBuildSizesInfoKHR.calloc();
        sizeInfo.sType(VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_BUILD_SIZES_INFO_KHR);
        
        IntBuffer countBuf = MemoryUtil.memAllocInt(1);
        countBuf.put(0, instanceCount);
        countBuf.flip();
        
        JNI.callPPPPP(device, VK_ACCELERATION_STRUCTURE_BUILD_TYPE_DEVICE_KHR, buildInfo.address(), MemoryUtil.memAddress(countBuf), sizeInfo.address(), vkGetAccelerationStructureBuildSizesKHRAddr);
        
        long tlasSize = sizeInfo.accelerationStructureSize();
        long scratchSize = sizeInfo.buildScratchSize();
        
        if (tlasHandle != 0) {
             JNI.callPJPV(device, tlasHandle, 0L, vkDestroyAccelerationStructureKHRAddr);
             destroyBuffer(tlasBuffer);
        }
        
        tlasBuffer = createBuffer(tlasSize, 
            VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_STORAGE_BIT_KHR | VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT_KHR,
            VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            
        VkAccelerationStructureCreateInfoKHR createInfo = VkAccelerationStructureCreateInfoKHR.calloc();
        createInfo.sType(VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_CREATE_INFO_KHR);
        createInfo.buffer(tlasBuffer.buffer);
        createInfo.size(tlasSize);
        createInfo.type(VK_ACCELERATION_STRUCTURE_TYPE_TOP_LEVEL_KHR);
        
        LongBuffer pTLAS = MemoryUtil.memAllocLong(1);
        JNI.callPPPPI(device, createInfo.address(), 0L, MemoryUtil.memAddress(pTLAS), vkCreateAccelerationStructureKHRAddr);
        tlasHandle = pTLAS.get(0);
        MemoryUtil.memFree(pTLAS);
        
        VulkanBuffer scratchBuffer = createBuffer(scratchSize, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT_KHR, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
        long scratchAddr = getBufferDeviceAddress(scratchBuffer.buffer);
        
        buildInfo.dstAccelerationStructure(tlasHandle);
        buildInfo.scratchData().deviceAddress(scratchAddr);
        
        VkAccelerationStructureBuildRangeInfoKHR.Buffer ranges = VkAccelerationStructureBuildRangeInfoKHR.calloc(1);
        ranges.primitiveCount(instanceCount);
        
        long cmd = beginSingleTimeCommands();
        
        PointerBuffer pRanges = MemoryUtil.memAllocPointer(1);
        pRanges.put(0, ranges);
        
        JNI.callPPPPV(cmd, 1, buildInfo.address(), MemoryUtil.memAddress(pRanges), vkCmdBuildAccelerationStructuresKHRAddr);
        
        endSingleTimeCommands(cmd);
        
        destroyBuffer(scratchBuffer);
        
        MemoryUtil.memFree(pRanges);
        MemoryUtil.memFree(countBuf);
        ranges.free();
        createInfo.free();
        sizeInfo.free();
        buildInfo.free();
        geometry.free();
    }
    
    private long getBufferDeviceAddress(long buffer) {
        VkBufferDeviceAddressInfo info = VkBufferDeviceAddressInfo.calloc();
        info.sType(VK_STRUCTURE_TYPE_BUFFER_DEVICE_ADDRESS_INFO_KHR);
        info.buffer(buffer);
        long addr = JNI.callPPJ(device, info.address(), vkGetBufferDeviceAddressKHRAddr);
        info.free();
        return addr;
    }

    private VulkanBuffer createBuffer(long size, int usage, int properties) {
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
        
        int memIndex = VulkanRTMod.getInstance().getGeometryManager().findMemoryType(memReqs.memoryTypeBits(), properties);
        
        VkMemoryAllocateInfo allocInfo = VkMemoryAllocateInfo.calloc();
        allocInfo.sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO);
        allocInfo.allocationSize(memReqs.size());
        allocInfo.memoryTypeIndex(memIndex);
        
        VkMemoryAllocateFlagsInfo flagsInfo = VkMemoryAllocateFlagsInfo.calloc();
        flagsInfo.sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_FLAGS_INFO);
        flagsInfo.flags(VK_MEMORY_ALLOCATE_DEVICE_ADDRESS_BIT_KHR);
        allocInfo.pNext(flagsInfo.address());
        
        LongBuffer pMemory = MemoryUtil.memAllocLong(1);
        int res = JNI.callPPPPI(device, allocInfo.address(), 0L, MemoryUtil.memAddress(pMemory), vkAllocateMemoryAddr);
        if (res != VK_SUCCESS) throw new RuntimeException("Failed to allocate AS memory: " + res);
        long memory = pMemory.get(0);
        MemoryUtil.memFree(pMemory);
        
        JNI.callPJJJI(device, buffer, memory, 0L, vkBindBufferMemoryAddr);
        
        allocInfo.free();
        flagsInfo.free();
        memReqs.free();
        
        return new VulkanBuffer(buffer, memory);
    }
    
    private void destroyBuffer(VulkanBuffer buf) {
        JNI.callPJPV(device, buf.buffer, 0L, vkDestroyBufferAddr);
        JNI.callPJPV(device, buf.memory, 0L, vkFreeMemoryAddr);
    }

    private long beginSingleTimeCommands() {
        VkCommandBufferAllocateInfo allocInfo = VkCommandBufferAllocateInfo.calloc();
        allocInfo.sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO);
        allocInfo.level(VK_COMMAND_BUFFER_LEVEL_PRIMARY);
        allocInfo.commandPool(commandPool);
        allocInfo.commandBufferCount(1);
        
        PointerBuffer pCmd = MemoryUtil.memAllocPointer(1);
        JNI.callPPPI(device, allocInfo.address(), MemoryUtil.memAddress(pCmd), vkAllocateCommandBuffersAddr);
        
        long cmd = pCmd.get(0);
        MemoryUtil.memFree(pCmd);
        allocInfo.free();
        
        VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc();
        beginInfo.sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO);
        beginInfo.flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT);
        
        JNI.callPPI(cmd, beginInfo.address(), vkBeginCommandBufferAddr);
        beginInfo.free();
        return cmd;
    }
    
    private void endSingleTimeCommands(long cmd) {
        JNI.callPI(cmd, vkEndCommandBufferAddr);
        
        VkSubmitInfo submitInfo = VkSubmitInfo.calloc();
        submitInfo.sType(VK_STRUCTURE_TYPE_SUBMIT_INFO);
        PointerBuffer pCmds = MemoryUtil.memAllocPointer(1);
        pCmds.put(cmd);
        pCmds.flip();
        submitInfo.pCommandBuffers(pCmds);
        
        JNI.callPJPI(queue, submitInfo.address(), VK_NULL_HANDLE, vkQueueSubmitAddr);
        JNI.callPI(queue, vkQueueWaitIdleAddr);
        
        MemoryUtil.memFree(pCmds);
        submitInfo.free();
        
        PointerBuffer pFreeCmd = MemoryUtil.memAllocPointer(1);
        pFreeCmd.put(0, cmd);
        JNI.callPPPV(device, commandPool, 1, MemoryUtil.memAddress(pFreeCmd), vkFreeCommandBuffersAddr);
        MemoryUtil.memFree(pFreeCmd);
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

    private static class VulkanBuffer {
        long buffer;
        long memory;
        VulkanBuffer(long b, long m) { buffer = b; memory = m; }
    }
}