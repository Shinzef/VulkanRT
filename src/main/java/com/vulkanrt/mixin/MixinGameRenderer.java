package com.vulkanrt.mixin;

import com.vulkanrt.VulkanRTMod;
import com.vulkanrt.sys.RenderSystemBridge;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public class MixinGameRenderer {

    private static int logThrottle = 0;

    @Inject(method = "render", at = @At("TAIL"))
    private void onRender(RenderTickCounter tickCounter, boolean tick, CallbackInfo ci) {
        // Debug: Confirm Mixin is running (Log once every 600 frames / 10 seconds)
        if (logThrottle++ > 600) {
            VulkanRTMod.LOGGER.info("[MixinGameRenderer] Frame Hook Active");
            logThrottle = 0;
        }

        // 1. Tick the Vulkan Engine (Dispatch Compute Shaders)
        if (VulkanRTMod.getInstance() != null) {
            VulkanRTMod.getInstance().renderTick();
        }

        // 2. Draw the Debug Overlay
        // DISABLED in favor of MixinInGameHud to avoid Iris conflicts
        // RenderSystemBridge.renderOverlay(MinecraftClient.getInstance());
    }
}