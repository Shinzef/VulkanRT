package com.vulkanrt.mixin.sodium;

import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(RenderSection.class)
public interface MixinRenderSection {
    @Accessor("chunkX")
    int getChunkX();

    @Accessor("chunkY")
    int getChunkY();

    @Accessor("chunkZ")
    int getChunkZ();
}