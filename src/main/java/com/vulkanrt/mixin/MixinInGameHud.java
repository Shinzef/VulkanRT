package com.vulkanrt.mixin;

import com.vulkanrt.sys.RenderSystemBridge;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(InGameHud.class)
public class MixinInGameHud {

    @Inject(method = "render", at = @At("TAIL"))
    private void onRenderHud(DrawContext context, RenderTickCounter tickCounter, CallbackInfo ci) {
        // This runs AFTER the hotbar, crosshair, and chat have been drawn.
        // It is the safest place to draw a 2D debug overlay.
        RenderSystemBridge.renderOverlay(MinecraftClient.getInstance());
    }
}