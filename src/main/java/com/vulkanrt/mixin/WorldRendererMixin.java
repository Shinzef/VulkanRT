package com.vulkanrt.mixin;

import com.vulkanrt.VulkanRTMod;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.util.ObjectAllocator;
import net.minecraft.client.util.math.MatrixStack;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.textures.GpuTexture;
import net.minecraft.client.texture.GlTexture;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(WorldRenderer.class)
public class WorldRendererMixin {

    @Inject(method = "render", at = @At("RETURN"))
    private void onRenderWorld(
            ObjectAllocator allocator,
            RenderTickCounter tickCounter,
            boolean renderBlockOutline,
            Camera camera,
            Matrix4f projectionMatrix,
            Matrix4f positionMatrix,
            Matrix4f viewMatrix,
            GpuBufferSlice bufferSlice,
            Vector4f vector4f,
            boolean val,
            CallbackInfo ci
    ) {
        // 1. Sync Depth Texture (Phase 5 Prep)
        Framebuffer fb = MinecraftClient.getInstance().getFramebuffer();
        if (fb != null) {
            GpuTexture depthTex = fb.getDepthAttachment();
            if (depthTex instanceof GlTexture) {
                int depthTextureId = ((GlTexture) depthTex).getGlId();
                if (depthTextureId > 0) {
                    VulkanRTMod.getInstance().updateDepthTexture(depthTextureId);
                }
            }
        }

        // 2. Sync Camera Data for Shadows (Phase 4)
        if (VulkanRTMod.getInstance() != null && VulkanRTMod.getInstance().getCameraManager() != null) {
            MinecraftClient client = MinecraftClient.getInstance();
            if (client.world != null) {
                // MANUAL SUN CALCULATION
                // Bypassing getSkyAngle() to avoid mapping/version issues.
                // 24000 ticks per day. 6000 is Noon.
                long time = client.world.getTimeOfDay();
                
                double fractionalTime = (double)(time % 24000L) / 24000.0; // 0.0 to 1.0
                
                // Adjust so 0.0 is Noon (Top of sky)
                // Minecraft 0 ticks = Sunrise. 6000 ticks = Noon (0.25).
                double d = fractionalTime - 0.25; 
                if (d < 0.0) d += 1.0;
                if (d > 1.0) d -= 1.0;
                
                // Convert to Radians (0 to 2PI)
                float rad = (float) (d * 2.0 * Math.PI);
                
                // Calculate Sun Direction
                // At Noon (rad=0), Cos=1 (Up), Sin=0
                float sunX = (float) -Math.sin(rad); // East-West motion
                float sunY = (float) Math.cos(rad);  // Up-Down motion
                float sunZ = 0.0f; 

                // Use the matrices directly from arguments
                VulkanRTMod.getInstance().getCameraManager().update(viewMatrix, projectionMatrix, sunX, sunY, sunZ);
            }
        }
    }
}