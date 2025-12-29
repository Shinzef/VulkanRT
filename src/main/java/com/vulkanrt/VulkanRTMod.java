package com.vulkanrt;

import com.vulkanrt.sys.RayTracingPipeline;
import com.vulkanrt.sys.SharedTextureManager;
import com.vulkanrt.sys.GeometryManager;
import com.vulkanrt.sys.AccelerationStructureManager;
import com.vulkanrt.sys.CameraManager;
import com.vulkanrt.sys.SyncManager;
import com.vulkanrt.sys.VGSemaphore;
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
import static org.lwjgl.vulkan.VK12.VK_API_VERSION_1_2;
import static org.lwjgl.vulkan.KHRExternalMemoryCapabilities.*;
import static org.lwjgl.vulkan.KHRExternalMemory.*;
import static org.lwjgl.vulkan.KHRExternalMemoryWin32.*;
import static org.lwjgl.vulkan.KHRExternalSemaphoreCapabilities.*;
import static org.lwjgl.vulkan.KHRExternalSemaphore.*;
import static org.lwjgl.vulkan.KHRExternalSemaphoreWin32.*;
import static org.lwjgl.vulkan.EXTDebugUtils.*;
import static org.lwjgl.vulkan.KHRGetPhysicalDeviceProperties2.VK_KHR_GET_PHYSICAL_DEVICE_PROPERTIES_2_EXTENSION_NAME;
import static org.lwjgl.vulkan.KHRAccelerationStructure.*;
import static org.lwjgl.vulkan.KHRBufferDeviceAddress.*;
import static org.lwjgl.vulkan.KHRDeferredHostOperations.VK_KHR_DEFERRED_HOST_OPERATIONS_EXTENSION_NAME;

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
    private GeometryManager geometryManager;
    private AccelerationStructureManager accelerationStructureManager;
    private CameraManager cameraManager;
    private SyncManager syncManager;
    private VGSemaphore renderCompleteSemaphore;

    // State
    private int queueFamilyIndex = -1;
    private boolean initialized = false;
    private boolean semaphoreSignaled = false; // Guard for Frame 0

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

    public GeometryManager getGeometryManager() {
        return geometryManager;
    }

    public AccelerationStructureManager getAccelerationStructureManager() {
        return accelerationStructureManager;
    }

    public CameraManager getCameraManager() {
        return cameraManager;
    }

    public VGSemaphore getRenderCompleteSemaphore() {
        return renderCompleteSemaphore;
    }

    // Safety check for RenderSystemBridge
    public boolean isSemaphoreSignaled() {
        return semaphoreSignaled;
    }

    public void updateDepthTexture(int textureId) {
        // Stub for Phase 5 (Option B) - Hybrid Rendering
    }

    private void initVulkan() {
        try (MemoryStack stack = stackPush()) {
            createInstance(stack);
            pickPhysicalDevice(stack);
            findQueueFamily();
            createLogicalDevice(stack);

            PointerBuffer pQueue = stack.mallocPointer(1);
            vkGetDeviceQueue(vkDevice, queueFamilyIndex, 0, pQueue);
            computeQueue = new VkQueue(pQueue.get(0), vkDevice);

            createCommandPool(stack);
            createCommandBuffer(stack);

            LOGGER.info("[VulkanRT] Initializing Managers...");

            long deviceAddr = vkDevice.address();
            long physicalDeviceAddr = vkPhysicalDevice.address();
            long instanceAddr = vkInstance.address();

            textureManager = new SharedTextureManager(vkDevice, vkPhysicalDevice);
            rtPipeline = new RayTracingPipeline(vkDevice);
            geometryManager = new GeometryManager(deviceAddr, physicalDeviceAddr);

            accelerationStructureManager = new AccelerationStructureManager(instanceAddr, deviceAddr,
                    physicalDeviceAddr);
            cameraManager = new CameraManager(vkDevice, vkPhysicalDevice);

            syncManager = new SyncManager(vkDevice.address());
            // Deferred semaphore creation to renderTick to ensure GL Context

            rtPipeline.init();

            LOGGER.info("[VulkanRT] Backend Initialized Successfully.");
        }
    }

    // ... (Helpers createInstance, pickPhysicalDevice, etc. remain unchanged) ...
    private void createInstance(MemoryStack stack) {
        VkApplicationInfo appInfo = VkApplicationInfo.calloc(stack);
        appInfo.sType(VK_STRUCTURE_TYPE_APPLICATION_INFO);
        appInfo.pApplicationName(stack.UTF8("VulkanRT"));
        appInfo.apiVersion(VK_API_VERSION_1_2);
        VkInstanceCreateInfo createInfo = VkInstanceCreateInfo.calloc(stack);
        createInfo.sType(VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO);
        createInfo.pApplicationInfo(appInfo);
        Set<String> requiredExtensions = new HashSet<>();
        requiredExtensions.add(VK_KHR_EXTERNAL_MEMORY_CAPABILITIES_EXTENSION_NAME);
        requiredExtensions.add(VK_KHR_GET_PHYSICAL_DEVICE_PROPERTIES_2_EXTENSION_NAME);
        requiredExtensions.add(VK_KHR_EXTERNAL_SEMAPHORE_CAPABILITIES_EXTENSION_NAME);
        PointerBuffer ppEnabledExtensionNames = stack.mallocPointer(requiredExtensions.size());
        for (String ext : requiredExtensions)
            ppEnabledExtensionNames.put(stack.UTF8(ext));
        ppEnabledExtensionNames.flip();
        createInfo.ppEnabledExtensionNames(ppEnabledExtensionNames);
        PointerBuffer pInstance = stack.mallocPointer(1);
        if (vkCreateInstance(createInfo, null, pInstance) != VK_SUCCESS)
            throw new RuntimeException("Failed to create Vulkan instance");
        vkInstance = new VkInstance(pInstance.get(0), createInfo);
    }

    private void pickPhysicalDevice(MemoryStack stack) {
        IntBuffer pCount = stack.mallocInt(1);
        vkEnumeratePhysicalDevices(vkInstance, pCount, null);
        if (pCount.get(0) == 0)
            throw new RuntimeException("No GPU found");
        PointerBuffer pPhysicalDevices = stack.mallocPointer(pCount.get(0));
        vkEnumeratePhysicalDevices(vkInstance, pCount, pPhysicalDevices);
        vkPhysicalDevice = new VkPhysicalDevice(pPhysicalDevices.get(0), vkInstance);
    }

    private void findQueueFamily() {
        try (MemoryStack stack = stackPush()) {
            IntBuffer pQueueFamilyPropertyCount = stack.mallocInt(1);
            vkGetPhysicalDeviceQueueFamilyProperties(vkPhysicalDevice, pQueueFamilyPropertyCount, null);
            VkQueueFamilyProperties.Buffer queueProps = VkQueueFamilyProperties.malloc(pQueueFamilyPropertyCount.get(0),
                    stack);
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
        Set<String> deviceExtensions = new HashSet<>();
        deviceExtensions.add(VK_KHR_EXTERNAL_MEMORY_EXTENSION_NAME);
        deviceExtensions.add(VK_KHR_EXTERNAL_MEMORY_WIN32_EXTENSION_NAME);
        deviceExtensions.add(VK_KHR_EXTERNAL_SEMAPHORE_EXTENSION_NAME);
        deviceExtensions.add(VK_KHR_EXTERNAL_SEMAPHORE_WIN32_EXTENSION_NAME);
        deviceExtensions.add(VK_KHR_ACCELERATION_STRUCTURE_EXTENSION_NAME);
        deviceExtensions.add(VK_KHR_BUFFER_DEVICE_ADDRESS_EXTENSION_NAME);
        deviceExtensions.add(VK_KHR_DEFERRED_HOST_OPERATIONS_EXTENSION_NAME);
        PointerBuffer ppEnabledExtensionNames = stack.mallocPointer(deviceExtensions.size());
        for (String ext : deviceExtensions)
            ppEnabledExtensionNames.put(stack.UTF8(ext));
        ppEnabledExtensionNames.flip();
        deviceCreateInfo.ppEnabledExtensionNames(ppEnabledExtensionNames);
        VkPhysicalDeviceBufferDeviceAddressFeaturesKHR deviceAddressFeatures = VkPhysicalDeviceBufferDeviceAddressFeaturesKHR
                .calloc(stack);
        deviceAddressFeatures.sType(VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_BUFFER_DEVICE_ADDRESS_FEATURES_KHR);
        deviceAddressFeatures.bufferDeviceAddress(true);
        VkPhysicalDeviceAccelerationStructureFeaturesKHR asFeatures = VkPhysicalDeviceAccelerationStructureFeaturesKHR
                .calloc(stack);
        asFeatures.sType(VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ACCELERATION_STRUCTURE_FEATURES_KHR);
        asFeatures.accelerationStructure(true);
        asFeatures.pNext(deviceAddressFeatures.address());
        deviceCreateInfo.pNext(asFeatures.address());
        PointerBuffer pDevice = stack.mallocPointer(1);
        if (vkCreateDevice(vkPhysicalDevice, deviceCreateInfo, null, pDevice) != VK_SUCCESS)
            throw new RuntimeException("Failed to create logical device");
        vkDevice = new VkDevice(pDevice.get(0), vkPhysicalDevice, deviceCreateInfo);
    }

    private void createCommandPool(MemoryStack stack) {
        VkCommandPoolCreateInfo poolInfo = VkCommandPoolCreateInfo.calloc(stack);
        poolInfo.sType(VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO);
        poolInfo.queueFamilyIndex(queueFamilyIndex);
        poolInfo.flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT);
        LongBuffer pCommandPool = stack.mallocLong(1);
        if (vkCreateCommandPool(vkDevice, poolInfo, null, pCommandPool) != VK_SUCCESS)
            throw new RuntimeException("Failed to create command pool");
        commandPool = pCommandPool.get(0);
    }

    private void createCommandBuffer(MemoryStack stack) {
        VkCommandBufferAllocateInfo allocInfo = VkCommandBufferAllocateInfo.calloc(stack);
        allocInfo.sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO);
        allocInfo.commandPool(commandPool);
        allocInfo.level(VK_COMMAND_BUFFER_LEVEL_PRIMARY);
        allocInfo.commandBufferCount(1);
        PointerBuffer pCommandBuffer = stack.mallocPointer(1);
        if (vkAllocateCommandBuffers(vkDevice, allocInfo, pCommandBuffer) != VK_SUCCESS)
            throw new RuntimeException("Failed to allocate command buffer");
        commandBuffer = new VkCommandBuffer(pCommandBuffer.get(0), vkDevice);
    }

    public void renderTick() {
        if (!initialized || vkDevice == null || rtPipeline == null)
            return;

        if (textureManager.getVulkanImage() == 0) {
            textureManager.createSharedTexture(1920, 1080);
            rtPipeline.updateDescriptorSets(textureManager);
            LOGGER.info("[VulkanRT] Deferred Texture Creation Completed.");
        } else {
            // textureManager.ensureInitialized();
        }

        // Lazy Init Semaphore (inside render thread context)
        if (renderCompleteSemaphore == null && syncManager != null) {
            try {
                renderCompleteSemaphore = syncManager.createSharedSemaphore();
                LOGGER.info("[VulkanRT] Shared Semaphore Created Successfully.");
            } catch (Exception e) {
                LOGGER.error("Failed to create semaphore", e);
            }
        }

        if (accelerationStructureManager != null) {
            accelerationStructureManager.buildTLAS(true);
        }

        rtPipeline.updateDescriptorSets(textureManager);

        try (MemoryStack stack = stackPush()) {
            VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack);
            beginInfo.sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO);
            beginInfo.flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT);
            vkBeginCommandBuffer(commandBuffer, beginInfo);

            long imageHandle = textureManager.getVulkanImage();

            // 1. Transition UNDEFINED -> GENERAL (Compute Write)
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
                    0, null, null, barrierToCompute);

            rtPipeline.dispatch(commandBuffer, 1920, 1080);

            // 2. Transition GENERAL -> GENERAL (Memory Read/Write Barrier)
            VkImageMemoryBarrier.Buffer barrierFromCompute = VkImageMemoryBarrier.calloc(1, stack);
            barrierFromCompute.sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER);
            barrierFromCompute.oldLayout(VK_IMAGE_LAYOUT_GENERAL);
            barrierFromCompute.newLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
            barrierFromCompute.srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED);
            barrierFromCompute.dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED);
            barrierFromCompute.image(imageHandle);
            barrierFromCompute.subresourceRange().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT);
            barrierFromCompute.subresourceRange().baseMipLevel(0);
            barrierFromCompute.subresourceRange().levelCount(1);
            barrierFromCompute.subresourceRange().baseArrayLayer(0);
            barrierFromCompute.subresourceRange().layerCount(1);
            barrierFromCompute.srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT);
            barrierFromCompute.dstAccessMask(VK_ACCESS_MEMORY_READ_BIT);

            vkCmdPipelineBarrier(commandBuffer,
                    VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT,
                    0, null, null, barrierFromCompute);

            vkEndCommandBuffer(commandBuffer);

            VkSubmitInfo.Buffer submitInfo = VkSubmitInfo.calloc(1, stack);
            submitInfo.sType(VK_STRUCTURE_TYPE_SUBMIT_INFO);
            submitInfo.pCommandBuffers(stack.pointers(commandBuffer));

            if (renderCompleteSemaphore != null) {
                submitInfo.pSignalSemaphores(stack.longs(renderCompleteSemaphore.getHandle()));
            }

            vkQueueSubmit(computeQueue, submitInfo, VK_NULL_HANDLE);

            // Set flag to allow OpenGL to draw in next frame
            semaphoreSignaled = true;
        }
    }
}