package com.vulkanrt;

import com.vulkanrt.sys.AccelerationStructureManager;
import com.vulkanrt.sys.GeometryManager;
import com.vulkanrt.sys.RayTracingPipeline;
import com.vulkanrt.sys.SharedTextureManager;
import com.vulkanrt.sys.SyncManager;
import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.JNI;
import org.lwjgl.vulkan.*;

import java.nio.IntBuffer;
import java.nio.FloatBuffer;

import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.VK12.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES;
import static org.lwjgl.vulkan.KHRAccelerationStructure.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ACCELERATION_STRUCTURE_FEATURES_KHR;
import static org.lwjgl.vulkan.KHRRayQuery.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_RAY_QUERY_FEATURES_KHR;
import static org.lwjgl.vulkan.KHRExternalMemoryCapabilities.*;
import static org.lwjgl.vulkan.KHRExternalSemaphoreCapabilities.*;

public class VulkanRTMod implements ModInitializer {
    public static final String MOD_ID = "vulkanrt";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static VulkanRTMod instance;
    
    // RAW HANDLES
    private long vkInstanceHandle = 0L;
    private long vkPhysicalDeviceHandle = 0L;
    private long vkDeviceHandle = 0L;
    
    private SyncManager syncManager;
    private GeometryManager geometryManager;
    private AccelerationStructureManager asManager;
    private RayTracingPipeline rtPipeline;
    private SharedTextureManager textureManager;
    
    private boolean initialized = false;

    @Override
    public void onInitialize() {
        instance = this;
        LOGGER.info("[VulkanRT] Mod Loaded. Waiting for render...");
    }

    public static VulkanRTMod getInstance() { return instance; }
    
    public GeometryManager getGeometryManager() { return geometryManager; }
    public AccelerationStructureManager getAccelerationStructureManager() { return asManager; }
    public SharedTextureManager getTextureManager() { return textureManager; }
    public long getPhysicalDevice() { return vkPhysicalDeviceHandle; } 

    // Called from MixinGameRenderer every frame
    public void renderTick() {
        if (initialized && rtPipeline != null) {
            // Dispatch Ray Tracing
            // Hardcoded size for POC (should match window size)
            rtPipeline.dispatch(1920, 1080);
        }
    }

    public void updateDepthTexture(int glTextureId) {
        if (!initialized) {
            try {
                LOGGER.info("[VulkanRT] Initializing Backend...");
                initVulkan();
                initialized = true;
                
                if (syncManager != null) {
                    LOGGER.info("[VulkanRT] Backend Initialized. Handshake test skipped.");
                }
                
            } catch (Throwable t) {
                LOGGER.error("[VulkanRT] FATAL: Init failed!", t);
                return;
            }
        }
    }

    private void initVulkan() {
        // --- 1. INSTANCE & EXTENSIONS ---
        PointerBuffer instanceExtensions = MemoryUtil.memAllocPointer(2);
        instanceExtensions.put(MemoryUtil.memUTF8(VK_KHR_EXTERNAL_MEMORY_CAPABILITIES_EXTENSION_NAME));
        instanceExtensions.put(MemoryUtil.memUTF8(VK_KHR_EXTERNAL_SEMAPHORE_CAPABILITIES_EXTENSION_NAME));
        instanceExtensions.flip();

        VkInstanceCreateInfo instanceInfo = VkInstanceCreateInfo.calloc();
        instanceInfo.sType(VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO);
        instanceInfo.ppEnabledExtensionNames(instanceExtensions);
        
        VkApplicationInfo appInfo = VkApplicationInfo.calloc();
        appInfo.sType(VK_STRUCTURE_TYPE_APPLICATION_INFO);
        appInfo.apiVersion(VK_MAKE_VERSION(1, 2, 0));
        instanceInfo.pApplicationInfo(appInfo);

        PointerBuffer pInstance = MemoryUtil.memAllocPointer(1);
        if (vkCreateInstance(instanceInfo, null, pInstance) != VK_SUCCESS) {
            throw new RuntimeException("Instance creation failed");
        }
        this.vkInstanceHandle = pInstance.get(0);
        
        // --- 2. PHYSICAL DEVICE ---
        long getPhysDevAddr = VK.getFunctionProvider().getFunctionAddress("vkEnumeratePhysicalDevices");
        if (getPhysDevAddr == 0L) throw new RuntimeException("Could not find vkEnumeratePhysicalDevices");

        IntBuffer pCount = MemoryUtil.memAllocInt(1);
        JNI.callPPPI(vkInstanceHandle, MemoryUtil.memAddress(pCount), 0L, getPhysDevAddr);
        int count = pCount.get(0);
        
        if (count == 0) throw new RuntimeException("No GPUs found");
        
        PointerBuffer pDevices = MemoryUtil.memAllocPointer(count);
        JNI.callPPPI(vkInstanceHandle, MemoryUtil.memAddress(pCount), MemoryUtil.memAddress(pDevices), getPhysDevAddr);
        this.vkPhysicalDeviceHandle = pDevices.get(0);
        
        // --- 3. LOGICAL DEVICE ---
        PointerBuffer deviceExtensions = MemoryUtil.memAllocPointer(8);
        deviceExtensions.put(MemoryUtil.memUTF8("VK_KHR_external_memory"));
        deviceExtensions.put(MemoryUtil.memUTF8("VK_KHR_external_memory_win32"));
        deviceExtensions.put(MemoryUtil.memUTF8("VK_KHR_external_semaphore"));
        deviceExtensions.put(MemoryUtil.memUTF8("VK_KHR_external_semaphore_win32"));
        deviceExtensions.put(MemoryUtil.memUTF8("VK_KHR_acceleration_structure"));
        deviceExtensions.put(MemoryUtil.memUTF8("VK_KHR_deferred_host_operations"));
        deviceExtensions.put(MemoryUtil.memUTF8("VK_KHR_ray_query"));
        deviceExtensions.put(MemoryUtil.memUTF8("VK_KHR_buffer_device_address"));
        deviceExtensions.flip();
        
        VkDeviceQueueCreateInfo queueInfo = VkDeviceQueueCreateInfo.calloc();
        queueInfo.sType(VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO);
        queueInfo.queueFamilyIndex(0);
        FloatBuffer pPriorities = MemoryUtil.memAllocFloat(1).put(0, 1.0f);
        queueInfo.pQueuePriorities(pPriorities);
        
        VkPhysicalDeviceVulkan12Features vk12Features = VkPhysicalDeviceVulkan12Features.calloc();
        vk12Features.sType(VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES);
        vk12Features.bufferDeviceAddress(true);
        
        VkPhysicalDeviceAccelerationStructureFeaturesKHR asFeatures = VkPhysicalDeviceAccelerationStructureFeaturesKHR.calloc();
        asFeatures.sType(VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ACCELERATION_STRUCTURE_FEATURES_KHR);
        asFeatures.accelerationStructure(true);
        asFeatures.pNext(vk12Features.address());

        VkPhysicalDeviceRayQueryFeaturesKHR rayQueryFeatures = VkPhysicalDeviceRayQueryFeaturesKHR.calloc();
        rayQueryFeatures.sType(VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_RAY_QUERY_FEATURES_KHR);
        rayQueryFeatures.rayQuery(true);
        rayQueryFeatures.pNext(asFeatures.address());
        
        VkDeviceCreateInfo deviceInfo = VkDeviceCreateInfo.calloc();
        deviceInfo.sType(VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO);
        deviceInfo.pQueueCreateInfos(VkDeviceQueueCreateInfo.calloc(1).put(0, queueInfo));
        deviceInfo.ppEnabledExtensionNames(deviceExtensions);
        deviceInfo.pNext(rayQueryFeatures.address());
        
        PointerBuffer pDevice = MemoryUtil.memAllocPointer(1);
        long vkCreateDeviceAddr = VK.getFunctionProvider().getFunctionAddress("vkCreateDevice");

        int result = JNI.callPPPPI(vkPhysicalDeviceHandle, deviceInfo.address(), 0L, MemoryUtil.memAddress(pDevice), vkCreateDeviceAddr);
        
        if (result != VK_SUCCESS) throw new RuntimeException("Logical Device creation failed. Code: " + result);
        this.vkDeviceHandle = pDevice.get(0);

        LOGGER.info("[VulkanRT] Logical Device Created: " + vkDeviceHandle);
        
        // --- 4. INIT MANAGERS ---
        this.syncManager = new SyncManager(vkDeviceHandle);
        this.geometryManager = new GeometryManager(vkDeviceHandle, vkPhysicalDeviceHandle);
        this.asManager = new AccelerationStructureManager(vkInstanceHandle, vkDeviceHandle, vkPhysicalDeviceHandle);
        
        this.textureManager = new SharedTextureManager(vkDeviceHandle, vkPhysicalDeviceHandle);
        // Create initial texture (e.g. 1080p)
        this.textureManager.createSharedTexture(1920, 1080);
        
        // Initialize RT Pipeline
        try {
            this.rtPipeline = new RayTracingPipeline(vkDeviceHandle);
        } catch (Throwable t) {
            LOGGER.error("Failed to create Ray Tracing Pipeline (Shaderc missing?). RT disabled.", t);
        }
        
        MemoryUtil.memFree(instanceExtensions);
        MemoryUtil.memFree(deviceExtensions);
        MemoryUtil.memFree(pPriorities);
        rayQueryFeatures.free();
        asFeatures.free();
        vk12Features.free();
    }
}