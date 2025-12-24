package com.vulkanrt.sys;

import org.lwjgl.system.JNI;
import org.lwjgl.vulkan.VK;

public class VSemaphore {
    protected final long device;
    protected final long handle;
    private final long destroyFuncAddr;

    public VSemaphore(long device, long handle) {
        this.device = device;
        this.handle = handle;
        // Resolve function pointer manually
        this.destroyFuncAddr = VK.getFunctionProvider().getFunctionAddress("vkDestroySemaphore");
    }

    public long getHandle() {
        return handle;
    }

    public void free() {
        if (destroyFuncAddr != 0) {
            // vkDestroySemaphore(device, semaphore, allocator)
            JNI.callPJPV(device, handle, 0L, destroyFuncAddr);
        }
    }
}