package com.vulkanrt.sys;

import com.vulkanrt.VulkanRTMod;
import org.lwjgl.opengl.EXTSemaphore;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

public class RenderSystemBridge {

    private static boolean initialized = false;

    private static void init() {
        if (initialized)
            return;

        // Ensure GL texture is ready (Fallback or Real)
        if (SharedTextureManager.getGlTextureId() == 0) {
            SharedTextureManager.init(0, 1920, 1080);
        }

        initialized = true;
    }

    /**
     * Waits for the Vulkan Semaphore and binds the Shared Texture to Texture Unit
     * 10.
     * This allows shaders to read it via: layout(binding = 10) uniform sampler2D
     * ...
     */
    public static void bindToShader() {
        init();

        int textureId = SharedTextureManager.getGlTextureId();
        if (textureId == 0)
            return;

        // --- WAIT FOR VULKAN SEMAPHORE ---
        if (VulkanRTMod.getInstance() != null) {
            VGSemaphore sem = VulkanRTMod.getInstance().getRenderCompleteSemaphore();

            // CRITICAL SAFETY:
            // 1. Check if semaphore object exists.
            // 2. Check if Vulkan has actually signaled it at least once
            // (isSemaphoreSignaled).
            // Waiting on an unsignaled semaphore crashes the driver instantly (0xc0000005).
            if (sem != null && VulkanRTMod.getInstance().isSemaphoreSignaled()) {
                // Wait for Vulkan to finish writing to the texture
                EXTSemaphore.nglWaitSemaphoreEXT(sem.getGlHandle(), 0, 0, 0, 0, 0);
            } else {
                // If not ready, bind the fallback (which is safe) but DO NOT wait.
                // This prevents the crash on the first few frames.
            }
        }

        // --- BIND TO TEXTURE UNIT 10 ---
        // We use Unit 10 to avoid conflicts with standard Minecraft textures (Units 0-3
        // usually)
        GL13.glActiveTexture(GL13.GL_TEXTURE10);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, textureId);

        // Reset active texture to default (Unit 0) to avoid breaking standard MC
        // rendering
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
    }

    // Legacy overlay method - disabled/safe no-op
    public static void renderOverlay(Object client) {
        // No-op to prevent conflicts.
    }
}