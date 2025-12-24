package com.vulkanrt.sys;

import com.vulkanrt.VulkanRTMod;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;

public class RenderSystemBridge {

    private static int quadVAO = 0;
    private static int quadVBO = 0;
    private static int shaderProgram = 0;
    private static boolean initialized = false;

    private static void init() {
        if (initialized) return;

        // DEBUG: Simple Red Shader to verify visibility first
        String vertexSource = "#version 330 core\n" +
                "layout (location = 0) in vec3 aPos;\n" +
                "void main() {\n" +
                "    gl_Position = vec4(aPos, 1.0);\n" +
                "}";

        String fragmentSource = "#version 330 core\n" +
                "out vec4 FragColor;\n" +
                "void main() {\n" +
                "    FragColor = vec4(1.0, 0.0, 0.0, 1.0); // Solid RED\n" +
                "}";

        int vertexShader = GL20.glCreateShader(GL20.GL_VERTEX_SHADER);
        GL20.glShaderSource(vertexShader, vertexSource);
        GL20.glCompileShader(vertexShader);
        checkCompileErrors(vertexShader, "VERTEX");

        int fragmentShader = GL20.glCreateShader(GL20.GL_FRAGMENT_SHADER);
        GL20.glShaderSource(fragmentShader, fragmentSource);
        GL20.glCompileShader(fragmentShader);
        checkCompileErrors(fragmentShader, "FRAGMENT");

        shaderProgram = GL20.glCreateProgram();
        GL20.glAttachShader(shaderProgram, vertexShader);
        GL20.glAttachShader(shaderProgram, fragmentShader);
        GL20.glLinkProgram(shaderProgram);
        checkCompileErrors(shaderProgram, "PROGRAM");

        GL20.glDeleteShader(vertexShader);
        GL20.glDeleteShader(fragmentShader);

        // --- Setup Quad ---
        quadVAO = GL30.glGenVertexArrays();
        GL30.glBindVertexArray(quadVAO);

        // Fullscreen Quad (-1 to 1)
        float[] vertices = {
            -1.0f,  1.0f, 0.0f, // Top Left
            -1.0f, -1.0f, 0.0f, // Bottom Left
             1.0f, -1.0f, 0.0f, // Bottom Right
             1.0f,  1.0f, 0.0f  // Top Right
        };

        FloatBuffer buffer = MemoryUtil.memAllocFloat(vertices.length);
        buffer.put(vertices).flip();

        quadVBO = GL15.glGenBuffers();
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, quadVBO);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, buffer, GL15.GL_STATIC_DRAW);
        MemoryUtil.memFree(buffer);

        // Position Attribute (Loc 0)
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 3 * Float.BYTES, 0);
        GL20.glEnableVertexAttribArray(0);

        GL30.glBindVertexArray(0);
        initialized = true;
    }

    private static void checkCompileErrors(int shader, String type) {
        if (!type.equals("PROGRAM")) {
            int success = GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS);
            if (success == 0) {
                VulkanRTMod.LOGGER.error("Shader Error (" + type + "): " + GL20.glGetShaderInfoLog(shader));
            }
        } else {
            int success = GL20.glGetProgrami(shader, GL20.GL_LINK_STATUS);
            if (success == 0) {
                VulkanRTMod.LOGGER.error("Shader Link Error: " + GL20.glGetProgramInfoLog(shader));
            }
        }
    }

    public static void renderOverlay() {
        init();

        // 1. Force Disable EVERYTHING that might hide the quad
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glDisable(GL11.GL_BLEND); // Disable blend to ensure full opacity
        GL11.glColorMask(true, true, true, true); // Ensure we can write to color buffer

        // 2. Use Debug Shader (Solid Red)
        GL20.glUseProgram(shaderProgram);

        // 3. Viewport PIP
        int[] viewport = new int[4];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
        GL11.glViewport(10, viewport[3] - 180 - 10, 320, 180);

        // 4. Draw
        GL30.glBindVertexArray(quadVAO);
        GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, 4);
        GL30.glBindVertexArray(0);

        // 5. Restore
        GL11.glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
        GL20.glUseProgram(0);
        
        // Re-enable defaults
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glEnable(GL11.GL_CULL_FACE);
    }
}