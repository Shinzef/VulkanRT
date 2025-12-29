package com.vulkanrt.mixin;

import com.vulkanrt.VulkanRTMod;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public class MixinGameRenderer {

    // Cleaned up mixin - logic moved to WorldRendererMixin
    // This now only triggers the render tick as a fallback/driver
    
    @Inject(method = "render", at = @At("TAIL"))
    private void onRender(RenderTickCounter tickCounter, boolean tick, CallbackInfo ci) {
        if (VulkanRTMod.getInstance() != null) {
            VulkanRTMod.getInstance().renderTick();
        }
    }
}