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
        Framebuffer fb = MinecraftClient.getInstance().getFramebuffer();
        if (fb != null) {
            // Get the abstract texture handle
            GpuTexture depthTex = fb.getDepthAttachment();
            
            // Check if it is actually an OpenGL texture (it should be on Java Edition)
            if (depthTex instanceof GlTexture) {
                // Cast it to get the raw OpenGL ID
                int depthTextureId = ((GlTexture) depthTex).getGlId();
                
                if (depthTextureId > 0) {
                    VulkanRTMod.getInstance().updateDepthTexture(depthTextureId);
                }
            }
        }
    }
}