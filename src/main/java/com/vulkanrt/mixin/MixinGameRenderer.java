package com.vulkanrt.mixin;

import com.vulkanrt.sys.RenderSystemBridge;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public class MixinGameRenderer {

    // Updated for 1.21+: Method signature uses RenderTickCounter
    @Inject(method = "render", at = @At("TAIL"))
    private void onRender(RenderTickCounter tickCounter, boolean tick, CallbackInfo ci) {
        RenderSystemBridge.renderOverlay();
    }
}