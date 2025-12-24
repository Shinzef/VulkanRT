package com.vulkanrt.sys;

import static org.lwjgl.opengl.EXTSemaphore.glDeleteSemaphoresEXT;

public class VGSemaphore extends VSemaphore {
    private final int glHandle;

    public VGSemaphore(long device, long vkHandle, int glHandle) {
        super(device, vkHandle);
        this.glHandle = glHandle;
    }

    public int getGlHandle() {
        return glHandle;
    }

    @Override
    public void free() {
        super.free(); // Destroy Vulkan handle
        glDeleteSemaphoresEXT(glHandle); // Destroy OpenGL handle
    }
}