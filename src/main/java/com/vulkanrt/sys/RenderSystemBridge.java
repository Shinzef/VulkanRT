package com.vulkanrt.sys;

import com.vulkanrt.VulkanRTMod;
import net.minecraft.client.MinecraftClient;
import org.lwjgl.opengl.EXTSemaphore;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;
// import java.nio.IntBuffer;

public class RenderSystemBridge {

    private static int quadVAO = 0;
    private static int quadVBO = 0;
    private static int shaderProgram = 0;
    private static boolean initialized = false;

    private static void init() {
        if (initialized)
            return;

        VulkanRTMod.LOGGER.info("[RenderSystemBridge] Initializing Texture Overlay...");

        if (SharedTextureManager.getGlTextureId() == 0) {
            SharedTextureManager.init(0, 1920, 1080);
        }

        // Textured Shader
        String vertexSource = "#version 330 core\n" +
                "layout (location = 0) in vec3 aPos;\n" +
                "out vec2 TexCoord;\n" +
                "void main() {\n" +
                "    gl_Position = vec4(aPos, 1.0);\n" +
                "    TexCoord = (aPos.xy + 1.0) / 2.0;\n" +
                "}";

        String fragmentSource = "#version 330 core\n" +
                "out vec4 FragColor;\n" +
                "in vec2 TexCoord;\n" +
                "uniform sampler2D screenTexture;\n" +
                "void main() {\n" +
                "    FragColor = texture(screenTexture, TexCoord);\n" +
                "    FragColor.a = 1.0;\n" +
                "}";

        int vertexShader = GL20.glCreateShader(GL20.GL_VERTEX_SHADER);
        GL20.glShaderSource(vertexShader, vertexSource);
        GL20.glCompileShader(vertexShader);

        int fragmentShader = GL20.glCreateShader(GL20.GL_FRAGMENT_SHADER);
        GL20.glShaderSource(fragmentShader, fragmentSource);
        GL20.glCompileShader(fragmentShader);

        shaderProgram = GL20.glCreateProgram();
        GL20.glAttachShader(shaderProgram, vertexShader);
        GL20.glAttachShader(shaderProgram, fragmentShader);
        GL20.glLinkProgram(shaderProgram);

        GL20.glDeleteShader(vertexShader);
        GL20.glDeleteShader(fragmentShader);

        // --- Setup Quad ---
        quadVAO = GL30.glGenVertexArrays();
        GL30.glBindVertexArray(quadVAO);

        float[] vertices = {
                -1.0f, 1.0f, 0.0f,
                -1.0f, -1.0f, 0.0f,
                1.0f, -1.0f, 0.0f,
                1.0f, 1.0f, 0.0f
        };

        FloatBuffer buffer = MemoryUtil.memAllocFloat(vertices.length);
        buffer.put(vertices).flip();

        quadVBO = GL15.glGenBuffers();
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, quadVBO);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, buffer, GL15.GL_STATIC_DRAW);
        MemoryUtil.memFree(buffer);

        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 3 * Float.BYTES, 0);
        GL20.glEnableVertexAttribArray(0);

        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        GL30.glBindVertexArray(0);

        initialized = true;
    }

    public static void renderOverlay(MinecraftClient client) {
        init();

        if (SharedTextureManager.getGlTextureId() == 0)
            return;

        // 1. Save State
        boolean depthTest = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean cullFace = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        boolean blend = GL11.glIsEnabled(GL11.GL_BLEND);

        // 2. Setup Overlay State
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glDisable(GL11.GL_BLEND);

        GL20.glUseProgram(shaderProgram);
        GL30.glBindVertexArray(quadVAO);

        // --- WAIT FOR VULKAN SEMAPHORE ---
        if (VulkanRTMod.getInstance() != null) {
            VGSemaphore sem = VulkanRTMod.getInstance().getRenderCompleteSemaphore();

            // SAFETY: Check if semaphore has been signaled at least once.
            // If we wait on an unsignaled semaphore, we may crash or freeze.
            if (sem != null && VulkanRTMod.getInstance().isSemaphoreSignaled()) {
                EXTSemaphore.nglWaitSemaphoreEXT(sem.getGlHandle(), 0, 0, 0, 0, 0);
            } else {
                // FALLBACK: Don't draw if not ready. Restoring state to prevent side effects.
                GL30.glBindVertexArray(0);
                GL20.glUseProgram(0);
                if (depthTest)
                    GL11.glEnable(GL11.GL_DEPTH_TEST);
                if (cullFace)
                    GL11.glEnable(GL11.GL_CULL_FACE);
                if (blend)
                    GL11.glEnable(GL11.GL_BLEND);
                return;
            }
        }

        // 3. Bind Texture
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, SharedTextureManager.getGlTextureId());
        GL20.glUniform1i(GL20.glGetUniformLocation(shaderProgram, "screenTexture"), 0);

        // 4. Draw Scissor Box
        if (client.getWindow() != null) {
            int winW = client.getWindow().getFramebufferWidth();
            int winH = client.getWindow().getFramebufferHeight();

            GL11.glViewport(0, 0, winW, winH);

            GL11.glEnable(GL11.GL_SCISSOR_TEST);
            GL11.glScissor(0, winH - 300, 300, 300); // 300x300 box

            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
        }

        // 5. Cleanup & Restore State
        GL30.glBindVertexArray(0);
        GL20.glUseProgram(0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);

        if (depthTest)
            GL11.glEnable(GL11.GL_DEPTH_TEST);
        if (cullFace)
            GL11.glEnable(GL11.GL_CULL_FACE);
        if (blend)
            GL11.glEnable(GL11.GL_BLEND);

        GL11.glDisable(GL11.GL_SCISSOR_TEST);
    }
}