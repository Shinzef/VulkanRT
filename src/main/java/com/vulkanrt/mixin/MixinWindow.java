package com.vulkanrt.mixin;

import com.vulkanrt.VulkanRTMod;
import com.vulkanrt.sys.RenderSystemBridge;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.util.Window;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Window.class)
public class MixinWindow {
    
    private static int debugLogThrottle = 0;

    @Inject(method = "swapBuffers", at = @At("HEAD"))
    private void onSwapBuffers(CallbackInfo ci) {
        // Log once every ~5 seconds to prove we are here
        if (debugLogThrottle++ > 300) {
             VulkanRTMod.LOGGER.info("[MixinWindow] swapBuffers Hook is FIRING!");
             debugLogThrottle = 0;
        }

        // Draw the red box immediately before the buffer swap
        RenderSystemBridge.renderOverlay(MinecraftClient.getInstance());
    }
}