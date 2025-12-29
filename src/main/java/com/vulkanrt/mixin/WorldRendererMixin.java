package com.vulkanrt.mixin;

import com.vulkanrt.VulkanRTMod;
import com.vulkanrt.sys.RenderSystemBridge;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.util.ObjectAllocator;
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

    // Inject at HEAD to ensure the texture is bound to Unit 10
    // before any shader (Iris or Vanilla) tries to use it.
    @Inject(method = "render", at = @At("HEAD"))
    private void onRenderHead(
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
            CallbackInfo ci) {
        try {
            RenderSystemBridge.bindToShader();
        } catch (Exception e) {
            // Log but don't crash - keeps the game alive if binding fails temporarily
            // VulkanRTMod.LOGGER.warn("Failed to bind Vulkan texture: " + e.getMessage());
        }
    }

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
            CallbackInfo ci) {
        // Sync Data for NEXT frame
        if (VulkanRTMod.getInstance() != null) {
            // 1. Sync Depth (Placeholder)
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

            // 2. Sync Camera Data
            if (VulkanRTMod.getInstance().getCameraManager() != null) {
                MinecraftClient client = MinecraftClient.getInstance();
                if (client.world != null) {
                    long time = client.world.getTimeOfDay();
                    double fractionalTime = (double) (time % 24000L) / 24000.0;

                    double d = fractionalTime - 0.25;
                    if (d < 0.0)
                        d += 1.0;
                    if (d > 1.0)
                        d -= 1.0;

                    float rad = (float) (d * 2.0 * Math.PI);

                    float sunX = (float) -Math.sin(rad);
                    float sunY = (float) Math.cos(rad);
                    float sunZ = 0.0f;

                    VulkanRTMod.getInstance().getCameraManager().update(viewMatrix, projectionMatrix, sunX, sunY, sunZ);
                }
            }
        }
    }
}