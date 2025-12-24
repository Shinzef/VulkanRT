package com.vulkanrt.mixin.sodium;

import com.vulkanrt.VulkanRTMod;
import com.vulkanrt.sys.GeometryManager;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.ChunkBuildContext;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.ChunkBuildOutput;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.tasks.ChunkBuilderMeshingTask;
import net.caffeinemc.mods.sodium.client.render.chunk.data.BuiltSectionMeshParts;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import net.caffeinemc.mods.sodium.client.util.task.CancellationToken;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.Map;
import java.lang.reflect.Method;

@Mixin(ChunkBuilderMeshingTask.class)
public abstract class MixinChunkBuilderMeshingTask {

    @Inject(method = "execute", at = @At("RETURN"), remap = false)
    private void onExecute(
            ChunkBuildContext context, 
            CancellationToken cancellationToken, 
            CallbackInfoReturnable<ChunkBuildOutput> cir
    ) {
        ChunkBuildOutput result = cir.getReturnValue();
        
        if (result != null && VulkanRTMod.getInstance() != null) {
            GeometryManager geo = VulkanRTMod.getInstance().getGeometryManager();
            if (geo != null) {
                RenderSection section = result.render;
                
                if (section instanceof MixinRenderSection) {
                    MixinRenderSection accessor = (MixinRenderSection) section;
                    int x = accessor.getChunkX();
                    int y = accessor.getChunkY();
                    int z = accessor.getChunkZ();
                    
                    for (Map.Entry<TerrainRenderPass, BuiltSectionMeshParts> entry : result.meshes.entrySet()) {
                        BuiltSectionMeshParts mesh = entry.getValue();
                        if (mesh != null) {
                            Object vertexDataObj = mesh.getVertexData();
                            
                            if (vertexDataObj != null) {
                                ByteBuffer buffer = extractBuffer(vertexDataObj);
                                
                                if (buffer != null) {
                                    // Use explicit long logic to be safe
                                    long ptr = MemoryUtil.memAddress(buffer);
                                    int len = buffer.remaining();
                                    geo.uploadChunk(x, y, z, ptr, len);
                                } else {
                                    VulkanRTMod.LOGGER.warn("Could not extract buffer from VertexData for chunk " + x + "," + z);
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    
    private ByteBuffer extractBuffer(Object vertexData) {
        try {
            // FIX: Sodium uses 'getDirectBuffer', not 'getBuffer'
            Method m = vertexData.getClass().getMethod("getDirectBuffer");
            return (ByteBuffer) m.invoke(vertexData);
        } catch (Exception e) {
            return null;
        }
    }
}