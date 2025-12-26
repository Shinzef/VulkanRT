package com.vulkanrt;

import com.vulkanrt.sys.RayTracingPipeline;
import com.vulkanrt.sys.SharedTextureManager;
import net.fabricmc.api.ClientModInitializer;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.HashSet;
import java.util.Set;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.KHRExternalMemoryCapabilities.*;
import static org.lwjgl.vulkan.KHRExternalMemory.*;
import static org.lwjgl.vulkan.KHRExternalMemoryWin32.*;
import static org.lwjgl.vulkan.EXTDebugUtils.*;

public class VulkanRTMod implements ClientModInitializer {
    public static final String MOD_ID = "vulkanrt";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    
    private static VulkanRTMod instance;
    
    // Vulkan Handles
    private VkInstance vkInstance;
    private VkDevice vkDevice;
    private VkPhysicalDevice vkPhysicalDevice;
    private VkQueue computeQueue;
    private long commandPool;
    private VkCommandBuffer commandBuffer;
    
    // Managers
    private SharedTextureManager textureManager;
    private RayTracingPipeline rtPipeline;
    
    // State
    private int queueFamilyIndex = -1;
    private boolean initialized = false;

    @Override
    public void onInitializeClient() {
        instance = this;
        LOGGER.info("[VulkanRT] Initializing Backend...");
        
        try {
             initVulkan();
             initialized = true;
        } catch (Exception e) {
             LOGGER.error("[VulkanRT] FATAL: Failed to initialize Vulkan backend", e);
             initialized = false;
        }
    }
    
    public static VulkanRTMod getInstance() {
        return instance;
    }
    
    public SharedTextureManager getTextureManager() {
        return textureManager;
    }
    
    // --- Initialization Logic ---

    private void initVulkan() {
        try (MemoryStack stack = stackPush()) {
            // 1. Create Instance
            createInstance(stack);
            
            // 2. Pick Physical Device
            pickPhysicalDevice(stack);

            // 3. Find Queue Family
            findQueueFamily();

            // 4. Create Logical Device
            createLogicalDevice(stack);
            
            // 5. Get Queue
            PointerBuffer pQueue = stack.mallocPointer(1);
            vkGetDeviceQueue(vkDevice, queueFamilyIndex, 0, pQueue);
            computeQueue = new VkQueue(pQueue.get(0), vkDevice);
            
            // 6. Create Command Pool
            createCommandPool(stack);
            
            // 7. Create Command Buffer
            createCommandBuffer(stack);
            
            // 8. Initialize Sub-Systems
            LOGGER.info("[VulkanRT] Initializing Managers...");
            textureManager = new SharedTextureManager(vkDevice.address(), vkPhysicalDevice.address());
            rtPipeline = new RayTracingPipeline(vkDevice);
            
            // 9. Initial Resource Creation
            // Create a 1080p texture by default. This should match the window size eventually.
            textureManager.createSharedTexture(1920, 1080);
            
            // 10. Init Pipeline (Compiles Shader)
            rtPipeline.init();
            
            // 11. Bind Texture to Pipeline
            rtPipeline.updateDescriptorSets(textureManager);
            
            LOGGER.info("[VulkanRT] Backend Initialized Successfully.");
        }
    }
    
    private void createInstance(MemoryStack stack) {
        VkApplicationInfo appInfo = VkApplicationInfo.calloc(stack);
        appInfo.sType(VK_STRUCTURE_TYPE_APPLICATION_INFO);
        appInfo.pApplicationName(stack.UTF8("VulkanRT"));
        appInfo.apiVersion(VK_API_VERSION_1_2);

        VkInstanceCreateInfo createInfo = VkInstanceCreateInfo.calloc(stack);
        createInfo.sType(VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO);
        createInfo.pApplicationInfo(appInfo);
        
        // Required Extensions for Interop
        Set<String> requiredExtensions = new HashSet<>();
        requiredExtensions.add(VK_KHR_EXTERNAL_MEMORY_CAPABILITIES_EXTENSION_NAME);
        requiredExtensions.add(VK_KHR_GET_PHYSICAL_DEVICE_PROPERTIES_2_EXTENSION_NAME);
        // requiredExtensions.add(VK_EXT_DEBUG_UTILS_EXTENSION_NAME); // Optional: Enable for better logs

        PointerBuffer ppEnabledExtensionNames = stack.mallocPointer(requiredExtensions.size());
        for (String ext : requiredExtensions) ppEnabledExtensionNames.put(stack.UTF8(ext));
        ppEnabledExtensionNames.flip();
        createInfo.ppEnabledExtensionNames(ppEnabledExtensionNames);
        
        // Validation Layers (disable for release)
        // String[] layers = { "VK_LAYER_KHRONOS_validation" };
        // createInfo.ppEnabledLayerNames(asPointerBuffer(stack, layers));

        PointerBuffer pInstance = stack.mallocPointer(1);
        if (vkCreateInstance(createInfo, null, pInstance) != VK_SUCCESS) {
            throw new RuntimeException("Failed to create Vulkan instance");
        }
        vkInstance = new VkInstance(pInstance.get(0), createInfo);
    }
    
    private void pickPhysicalDevice(MemoryStack stack) {
        IntBuffer pCount = stack.mallocInt(1);
        vkEnumeratePhysicalDevices(vkInstance, pCount, null);
        if (pCount.get(0) == 0) throw new RuntimeException("No GPU found with Vulkan support");
        
        PointerBuffer pPhysicalDevices = stack.mallocPointer(pCount.get(0));
        vkEnumeratePhysicalDevices(vkInstance, pCount, pPhysicalDevices);
        
        // Just pick the first discrete GPU or the first available one
        vkPhysicalDevice = new VkPhysicalDevice(pPhysicalDevices.get(0), vkInstance);
    }
    
    private void findQueueFamily() {
        try (MemoryStack stack = stackPush()) {
            IntBuffer pQueueFamilyPropertyCount = stack.mallocInt(1);
            vkGetPhysicalDeviceQueueFamilyProperties(vkPhysicalDevice, pQueueFamilyPropertyCount, null);
            
            VkQueueFamilyProperties.Buffer queueProps = VkQueueFamilyProperties.malloc(pQueueFamilyPropertyCount.get(0), stack);
            vkGetPhysicalDeviceQueueFamilyProperties(vkPhysicalDevice, pQueueFamilyPropertyCount, queueProps);
            
            for (int i = 0; i < queueProps.capacity(); i++) {
                if ((queueProps.get(i).queueFlags() & VK_QUEUE_COMPUTE_BIT) != 0) {
                    queueFamilyIndex = i;
                    return;
                }
            }
            throw new RuntimeException("No Compute Queue found");
        }
    }
    
    private void createLogicalDevice(MemoryStack stack) {
        VkDeviceQueueCreateInfo.Buffer queueCreateInfo = VkDeviceQueueCreateInfo.calloc(1, stack);
        queueCreateInfo.sType(VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO);
        queueCreateInfo.queueFamilyIndex(queueFamilyIndex);
        queueCreateInfo.pQueuePriorities(stack.floats(1.0f));

        VkDeviceCreateInfo deviceCreateInfo = VkDeviceCreateInfo.calloc(stack);
        deviceCreateInfo.sType(VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO);
        deviceCreateInfo.pQueueCreateInfos(queueCreateInfo);
        
        // Device Extensions for Interop
        Set<String> deviceExtensions = new HashSet<>();
        deviceExtensions.add(VK_KHR_EXTERNAL_MEMORY_EXTENSION_NAME);
        // Assuming Windows for now, should check OS
        deviceExtensions.add(VK_KHR_EXTERNAL_MEMORY_WIN32_EXTENSION_NAME); 
        
        PointerBuffer ppEnabledExtensionNames = stack.mallocPointer(deviceExtensions.size());
        for (String ext : deviceExtensions) ppEnabledExtensionNames.put(stack.UTF8(ext));
        ppEnabledExtensionNames.flip();
        deviceCreateInfo.ppEnabledExtensionNames(ppEnabledExtensionNames);
        
        PointerBuffer pDevice = stack.mallocPointer(1);
        if (vkCreateDevice(vkPhysicalDevice, deviceCreateInfo, null, pDevice) != VK_SUCCESS) {
            throw new RuntimeException("Failed to create logical device");
        }
        vkDevice = new VkDevice(pDevice.get(0), vkPhysicalDevice, deviceCreateInfo);
    }
    
    private void createCommandPool(MemoryStack stack) {
        VkCommandPoolCreateInfo poolInfo = VkCommandPoolCreateInfo.calloc(stack);
        poolInfo.sType(VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO);
        poolInfo.queueFamilyIndex(queueFamilyIndex);
        poolInfo.flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT);
        
        LongBuffer pCommandPool = stack.mallocLong(1);
        if (vkCreateCommandPool(vkDevice, poolInfo, null, pCommandPool) != VK_SUCCESS) {
            throw new RuntimeException("Failed to create command pool");
        }
        commandPool = pCommandPool.get(0);
    }
    
    private void createCommandBuffer(MemoryStack stack) {
        VkCommandBufferAllocateInfo allocInfo = VkCommandBufferAllocateInfo.calloc(stack);
        allocInfo.sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO);
        allocInfo.commandPool(commandPool);
        allocInfo.level(VK_COMMAND_BUFFER_LEVEL_PRIMARY);
        allocInfo.commandBufferCount(1);
        
        PointerBuffer pCommandBuffer = stack.mallocPointer(1);
        if (vkAllocateCommandBuffers(vkDevice, allocInfo, pCommandBuffer) != VK_SUCCESS) {
            throw new RuntimeException("Failed to allocate command buffer");
        }
        commandBuffer = new VkCommandBuffer(pCommandBuffer.get(0), vkDevice);
    }

    // --- Render Loop ---

    public void renderTick() {
        if (!initialized || vkDevice == null || rtPipeline == null) return;

        try (MemoryStack stack = stackPush()) {
            // 1. Begin Recording
            VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack);
            beginInfo.sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO);
            beginInfo.flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT);
            
            vkBeginCommandBuffer(commandBuffer, beginInfo);
            
            long imageHandle = textureManager.getVulkanImage();
            
            // 2. Barrier: Prepare Image for Compute Write (General)
            // Transition from Undefined (or previous) to General
            VkImageMemoryBarrier.Buffer barrierToCompute = VkImageMemoryBarrier.calloc(1, stack);
            barrierToCompute.sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER);
            barrierToCompute.oldLayout(VK_IMAGE_LAYOUT_UNDEFINED); 
            barrierToCompute.newLayout(VK_IMAGE_LAYOUT_GENERAL);
            barrierToCompute.srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED);
            barrierToCompute.dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED);
            barrierToCompute.image(imageHandle);
            barrierToCompute.subresourceRange().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT);
            barrierToCompute.subresourceRange().baseMipLevel(0);
            barrierToCompute.subresourceRange().levelCount(1);
            barrierToCompute.subresourceRange().baseArrayLayer(0);
            barrierToCompute.subresourceRange().layerCount(1);
            barrierToCompute.srcAccessMask(0);
            barrierToCompute.dstAccessMask(VK_ACCESS_SHADER_WRITE_BIT);
            
            vkCmdPipelineBarrier(commandBuffer,
                VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,
                VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                0,
                null,
                null,
                barrierToCompute
            );
            
            // 3. Dispatch Compute Shader
            // Assumes 1920x1080 for now, should match window size
            rtPipeline.dispatch(commandBuffer, 1920, 1080);
            
            // 4. Barrier: Make writes visible
            // We keep it in GENERAL layout because OpenGL might need it that way for external import,
            // or we could transition to TRANSFER_SRC_OPTIMAL depending on the GL import method.
            // GENERAL is usually safest for interop if supported.
            VkImageMemoryBarrier.Buffer barrierFromCompute = VkImageMemoryBarrier.calloc(1, stack);
            barrierFromCompute.sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER);
            barrierFromCompute.oldLayout(VK_IMAGE_LAYOUT_GENERAL);
            barrierFromCompute.newLayout(VK_IMAGE_LAYOUT_GENERAL); 
            barrierFromCompute.srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED);
            barrierFromCompute.dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED);
            barrierFromCompute.image(imageHandle);
            barrierFromCompute.subresourceRange().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT);
            barrierFromCompute.subresourceRange().baseMipLevel(0);
            barrierFromCompute.subresourceRange().levelCount(1);
            barrierFromCompute.subresourceRange().baseArrayLayer(0);
            barrierFromCompute.subresourceRange().layerCount(1);
            barrierFromCompute.srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT);
            barrierFromCompute.dstAccessMask(VK_ACCESS_MEMORY_READ_BIT); // Make available to external memory read

            vkCmdPipelineBarrier(commandBuffer,
                VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT,
                0,
                null,
                null,
                barrierFromCompute
            );

            // 5. Submit Work
            vkEndCommandBuffer(commandBuffer);
            
            VkSubmitInfo.Buffer submitInfo = VkSubmitInfo.calloc(1, stack);
            submitInfo.sType(VK_STRUCTURE_TYPE_SUBMIT_INFO);
            submitInfo.pCommandBuffers(stack.pointers(commandBuffer));
            
            vkQueueSubmit(computeQueue, submitInfo, VK_NULL_HANDLE);
            
            // 6. Hard Sync (Wait for GPU to finish before letting Java continue)
            // This prevents the frame from advancing until the compute shader is done.
            // Essential for avoiding race conditions with the GL overlay.
            vkQueueWaitIdle(computeQueue);
        }
    }
}