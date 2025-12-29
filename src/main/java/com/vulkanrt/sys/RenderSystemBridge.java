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
     * Binds the Shared Texture to Texture Unit 10.
     * Synchronization is handled via vkQueueWaitIdle in the backend to prevent
     * driver crashes.
     */
    public static void bindToShader() {
        init();

        int textureId = SharedTextureManager.getGlTextureId();
        if (textureId == 0)
            return;

        // --- SEMAPHORE WAIT DISABLED ---
        // We use CPU-GPU sync (WaitIdle) in VulkanRTMod.renderTick() instead.
        // This avoids the 0xc0000005 crash in nvoglv64.dll caused by semaphore race
        // conditions.

        // --- BIND TO TEXTURE UNIT 10 ---
        // We use Unit 10 to avoid conflicts with standard Minecraft textures (Units 0-3
        // usually)
        GL13.glActiveTexture(GL13.GL_TEXTURE10);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, textureId);

        // Reset active texture to default (Unit 0) to avoid breaking standard MC
        // rendering
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
    }

    // Legacy overlay method - Disabled
    public static void renderOverlay(Object client) {
    }
}